package com.krikbuzz;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.match.MatchService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("integration")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class WebSocketStressIntegrationTest {

    private static final int CLIENT_COUNT = 50;
    private static final int SIMULATED_BALLS = 5;

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private MatchService matchService;

    @Test
    void fiftyConcurrentClientsReceiveAllBallsUnderOneSecondAndReconnectReplaysWithoutDuplicates() throws Exception {
        HttpClient http = HttpClient.newHttpClient();
        String adminToken = loginAdmin(http);
        long startSeq = matchService.findMatch("demo").getLastSeq();

        List<RecordingClient> clients = new ArrayList<>();
        List<CompletableFuture<WebSocket>> connects = new ArrayList<>();
        Map<Long, Long> sentAtNanos = new ConcurrentHashMap<>();
        List<Double> allLatenciesMs = new CopyOnWriteArrayList<>();

        for (int i = 0; i < CLIENT_COUNT; i++) {
            RecordingClient rc = new RecordingClient(objectMapper, startSeq, SIMULATED_BALLS, sentAtNanos, allLatenciesMs);
            clients.add(rc);
            URI uri = URI.create("ws://localhost:" + port + "/ws?matchId=demo&since=" + startSeq);
            connects.add(http.newWebSocketBuilder().buildAsync(uri, rc));
        }
        CompletableFuture.allOf(connects.toArray(CompletableFuture[]::new)).get(15, TimeUnit.SECONDS);

        // Simulate 5 live balls via admin endpoint
        List<Long> expectedSeqs = new ArrayList<>();
        for (int i = 0; i < SIMULATED_BALLS; i++) {
            long t0 = System.nanoTime();
            long nextExpected = matchService.findMatch("demo").getLastSeq() + 1L;
            sentAtNanos.put(nextExpected, t0);

            HttpResponse<String> res = simulate(http, adminToken);
            assertThat(res.statusCode()).isEqualTo(200);
            long actualSeq = objectMapper.readTree(res.body()).get("seq").asLong();
            assertThat(actualSeq).isEqualTo(nextExpected);
            expectedSeqs.add(actualSeq);
        }

        // Assert ALL 50 clients received ALL 5 balls strictly in order within < 1000ms
        for (int i = 0; i < CLIENT_COUNT; i++) {
            RecordingClient rc = clients.get(i);
            assertThat(rc.doneLatch.await(10, TimeUnit.SECONDS))
                    .as("Client %d timed out waiting for %d balls (got %s)", i, SIMULATED_BALLS, rc.receivedSeqs)
                    .isTrue();
            assertThat(rc.parseErrors).as("Client %d encountered parse/schema errors", i).isEmpty();
            assertThat(rc.receivedSeqs)
                    .as("Client %d received wrong seqs", i)
                    .containsExactlyElementsOf(expectedSeqs);
        }

        Collections.sort(allLatenciesMs);
        double p50 = percentile(allLatenciesMs, 50);
        double p95 = percentile(allLatenciesMs, 95);
        double max = allLatenciesMs.get(allLatenciesMs.size() - 1);
        System.out.printf("50-client WS broadcast latency (%d deliveries): p50=%.2fms p95=%.2fms max=%.2fms%n",
                allLatenciesMs.size(), p50, p95, max);
        assertThat(max).isLessThan(1000.0);

        // Close all 50 clients cleanly
        for (CompletableFuture<WebSocket> cf : connects) {
            cf.join().sendClose(WebSocket.NORMAL_CLOSURE, "done");
        }

        // --- Reconnect Replay Test ---
        // Disconnect at seq = S, simulate 5 balls (S+1..S+5),
        // reconnect with ?since=S while simultaneously simulating ball S+6.
        long seqS = matchService.findMatch("demo").getLastSeq();
        for (int i = 0; i < 5; i++) {
            assertThat(simulate(http, adminToken).statusCode()).isEqualTo(200);
        }

        RecordingClient reconnector = new RecordingClient(
                objectMapper, seqS, 6, new ConcurrentHashMap<>(), new CopyOnWriteArrayList<>()
        );
        try (ExecutorService exec = Executors.newVirtualThreadPerTaskExecutor()) {
            CompletableFuture<WebSocket> wsFuture = http.newWebSocketBuilder()
                    .buildAsync(URI.create("ws://localhost:" + port + "/ws?matchId=demo&since=" + seqS), reconnector);
            CompletableFuture<HttpResponse<String>> sim6Future = CompletableFuture.supplyAsync(() -> {
                try {
                    return simulate(http, adminToken);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }, exec);

            WebSocket reconnectWs = wsFuture.get(10, TimeUnit.SECONDS);
            HttpResponse<String> sim6Res = sim6Future.get(10, TimeUnit.SECONDS);
            assertThat(sim6Res.statusCode()).isEqualTo(200);

            assertThat(reconnector.doneLatch.await(10, TimeUnit.SECONDS))
                    .as("Reconnecting client only received: %s", reconnector.receivedSeqs)
                    .isTrue();

            List<Long> expectedReplay = List.of(
                    seqS + 1, seqS + 2, seqS + 3, seqS + 4, seqS + 5, seqS + 6
            );
            // Brief settle window to catch any late duplicate frames arriving after latch hits 0
            Thread.sleep(250);
            assertThat(reconnector.parseErrors).isEmpty();
            assertThat(reconnector.receivedSeqs).containsExactlyElementsOf(expectedReplay);
            reconnectWs.sendClose(WebSocket.NORMAL_CLOSURE, "done");
        }
    }

    private String loginAdmin(HttpClient http) throws Exception {
        String body = objectMapper.writeValueAsString(Map.of("email", "admin@krikbuzz.live", "password", "admin123"));
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/auth/login"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
        assertThat(res.statusCode()).isEqualTo(200);
        return objectMapper.readTree(res.body()).get("token").asText();
    }

    private HttpResponse<String> simulate(HttpClient http, String adminToken) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/matches/demo/simulate"))
                .header("Authorization", "Bearer " + adminToken)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{}"))
                .build();
        return http.send(req, HttpResponse.BodyHandlers.ofString());
    }

    private static double percentile(List<Double> sorted, int pct) {
        int idx = Math.min(sorted.size() - 1, (int) Math.ceil((pct / 100.0) * sorted.size()) - 1);
        return sorted.get(Math.max(0, idx));
    }

    private static final class RecordingClient implements WebSocket.Listener {
        private final ObjectMapper mapper;
        private final long sinceSeq;
        private final int targetCount;
        private final Map<Long, Long> sentAtNanos;
        private final List<Double> latenciesMs;
        private final StringBuilder partial = new StringBuilder();
        final List<Long> receivedSeqs = new CopyOnWriteArrayList<>();
        final List<String> parseErrors = new CopyOnWriteArrayList<>();
        final CountDownLatch doneLatch;

        RecordingClient(ObjectMapper mapper, long sinceSeq, int targetCount,
                        Map<Long, Long> sentAtNanos, List<Double> latenciesMs) {
            this.mapper = mapper;
            this.sinceSeq = sinceSeq;
            this.targetCount = targetCount;
            this.sentAtNanos = sentAtNanos;
            this.latenciesMs = latenciesMs;
            this.doneLatch = new CountDownLatch(targetCount);
        }

        @Override
        public void onOpen(WebSocket webSocket) {
            webSocket.request(1);
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            partial.append(data);
            if (last) {
                String payload = partial.toString();
                partial.setLength(0);
                try {
                    JsonNode node = mapper.readTree(payload);
                    if ("ball".equals(node.path("type").asText())) {
                        for (String field : List.of("type", "seq", "innings", "over", "ballInOver", "isLegal", "isWicket", "scorecard")) {
                            if (!node.has(field)) {
                                parseErrors.add("Missing required flat ball field '" + field + "' in: " + payload);
                            }
                        }
                        long seq = node.path("seq").asLong();
                        if (seq > sinceSeq) {
                            receivedSeqs.add(seq);
                            Long t0 = sentAtNanos.get(seq);
                            if (t0 != null) {
                                latenciesMs.add((System.nanoTime() - t0) / 1_000_000.0);
                            }
                            doneLatch.countDown();
                        }
                    }
                } catch (Exception ex) {
                    parseErrors.add("JSON parse failure: " + ex.getMessage() + " payload=" + payload);
                }
            }
            webSocket.request(1);
            return null;
        }
    }
}
