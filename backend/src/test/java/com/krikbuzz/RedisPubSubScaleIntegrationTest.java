package com.krikbuzz;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.match.MatchSimulator;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Multi-instance integration test proving Redis Pub/Sub fan-out and summary caching:
 * boots TWO independent Spring Boot contexts on distinct random ports backed by the
 * SAME Docker PostgreSQL 16 and Redis 7 instances.
 */
@Tag("integration")
class RedisPubSubScaleIntegrationTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void crossInstanceWebSocketFanOutAndSummaryCacheWorkEndToEnd() throws Exception {
        ConfigurableApplicationContext ctxA = null;
        ConfigurableApplicationContext ctxB = null;
        WebSocket wsB = null;
        try {
            ctxA = startInstance("scale-a");
            ctxB = startInstance("scale-b");

            int portA = portOf(ctxA);
            int portB = portOf(ctxB);
            assertThat(portA).isNotEqualTo(portB);

            String baseA = "http://localhost:" + portA;
            String baseB = "http://localhost:" + portB;

            // Authenticate admin and fan exclusively on Instance A
            String adminToken = login(baseA, "admin@krikbuzz.live", "admin123");
            String fanToken = login(baseA, "fan@krikbuzz.live", "fan123");

            // Read current lastSeq on Instance A
            JsonNode matchBefore = mapper.readTree(get(baseA + "/api/matches/demo").body());
            long startSeq = matchBefore.get("lastSeq").asLong();

            // Connect raw WebSocket client strictly to Instance B
            AtomicLong ballReceivedAtMs = new AtomicLong();
            AtomicLong commentaryReceivedAtMs = new AtomicLong();
            AtomicLong chatReceivedAtMs = new AtomicLong();
            List<Long> ballSeqs = new CopyOnWriteArrayList<>();
            List<JsonNode> commentaryFrames = new CopyOnWriteArrayList<>();
            List<JsonNode> chatFrames = new CopyOnWriteArrayList<>();
            List<JsonNode> reactionFrames = new CopyOnWriteArrayList<>();
            CountDownLatch ballLatch = new CountDownLatch(1);
            CountDownLatch commentaryLatch = new CountDownLatch(1);
            CountDownLatch chatLatch = new CountDownLatch(1);
            CountDownLatch reactionLatch = new CountDownLatch(1);
            AtomicLong reactionReceivedAtMs = new AtomicLong();

            String chatText = "Redis Pub/Sub fan-out " + UUID.randomUUID().toString().substring(0, 8);
            long expectedSeq = startSeq + 1;

            wsB = http.newWebSocketBuilder()
                    .buildAsync(URI.create("ws://localhost:" + portB + "/ws?matchId=demo&since=" + startSeq), new WebSocket.Listener() {
                        private final StringBuilder buf = new StringBuilder();

                        @Override
                        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
                            buf.append(data);
                            if (last) {
                                String raw = buf.toString();
                                buf.setLength(0);
                                try {
                                    JsonNode node = mapper.readTree(raw);
                                    String type = node.path("type").asText();
                                    if ("ball".equals(type)) {
                                        long seq = node.path("seq").asLong();
                                        ballSeqs.add(seq);
                                        if (seq == expectedSeq && ballReceivedAtMs.get() == 0) {
                                            ballReceivedAtMs.set(System.currentTimeMillis());
                                            ballLatch.countDown();
                                        }
                                    } else if ("commentary".equals(type) && node.path("seq").asLong() == expectedSeq) {
                                        commentaryFrames.add(node);
                                        commentaryReceivedAtMs.set(System.currentTimeMillis());
                                        commentaryLatch.countDown();
                                    } else if ("chat".equals(type) && chatText.equals(node.path("message").path("text").asText())) {
                                        chatFrames.add(node);
                                        chatReceivedAtMs.set(System.currentTimeMillis());
                                        chatLatch.countDown();
                                    } else if ("reaction".equals(type) && "fire".equals(node.path("emoji").asText())) {
                                        reactionFrames.add(node);
                                        if (reactionReceivedAtMs.get() == 0) {
                                            reactionReceivedAtMs.set(System.currentTimeMillis());
                                        }
                                        reactionLatch.countDown();
                                    }
                                } catch (Exception ex) {
                                    throw new RuntimeException("Malformed WS frame from Instance B: " + raw, ex);
                                }
                            }
                            webSocket.request(1);
                            return CompletableFuture.completedFuture(null);
                        }
                    })
                    .get(5, TimeUnit.SECONDS);

            // Allow initial REPLAYING -> LIVE transition on Instance B
            Thread.sleep(250);

            // Trigger simulate & chat exclusively on Instance A
            long simSentAt = System.currentTimeMillis();
            HttpResponse<String> simResp = postJson(baseA + "/api/matches/demo/simulate", "{}", adminToken);
            assertThat(simResp.statusCode()).isEqualTo(200);
            JsonNode simBall = mapper.readTree(simResp.body());
            assertThat(simBall.get("seq").asLong()).isEqualTo(expectedSeq);

            long chatSentAt = System.currentTimeMillis();
            String chatBody = mapper.writeValueAsString(java.util.Map.of("text", chatText));
            HttpResponse<String> chatResp = postJson(baseA + "/api/matches/demo/chat", chatBody, fanToken);
            assertThat(chatResp.statusCode()).isEqualTo(201);

            // Verify Instance B WS receives ball (<1000ms), commentary (<5000ms), and chat (<1000ms)
            assertThat(ballLatch.await(1500, TimeUnit.MILLISECONDS))
                    .as("Instance B must receive ball seq %d via Redis Pub/Sub", expectedSeq)
                    .isTrue();
            long ballLatency = ballReceivedAtMs.get() - simSentAt;
            assertThat(ballLatency).isLessThan(1000L);
            assertThat(ballSeqs).containsExactly(expectedSeq); // zero duplicates

            assertThat(chatLatch.await(1500, TimeUnit.MILLISECONDS))
                    .as("Instance B must receive chat frame via Redis Pub/Sub")
                    .isTrue();
            long chatLatency = chatReceivedAtMs.get() - chatSentAt;
            assertThat(chatLatency).isLessThan(1000L);
            assertThat(chatFrames).hasSize(1);

            assertThat(commentaryLatch.await(5000, TimeUnit.MILLISECONDS))
                    .as("Instance B must receive async commentary for seq %d via Redis Pub/Sub", expectedSeq)
                    .isTrue();
            JsonNode commentaryNode = commentaryFrames.get(0);
            String commentary = commentaryNode.path("commentary").asText();
            String commentaryHinglish = commentaryNode.path("commentaryHinglish").asText();
            assertThat(commentary).isNotBlank();
            assertThat(commentaryHinglish).isNotBlank();
            // Verify Part 3 over-prefix fix: BOTH EN and Hinglish prefixes use 0-indexed display over
            int displayOver = Math.max(0, simBall.get("over").asInt() - 1);
            String expectedPrefix = displayOver + "." + simBall.get("ballInOver").asInt() + " ";
            assertThat(commentary).startsWith(expectedPrefix);
            assertThat(commentaryHinglish).startsWith(expectedPrefix);

            // Verify TTS returns 204 cleanly when GEMINI_API_KEY is unset
            HttpResponse<String> audioResp = get(baseB + "/api/matches/demo/balls/" + expectedSeq + "/audio?lang=hinglish");
            assertThat(audioResp.statusCode()).isEqualTo(204);

            // Verify G2 GET /api/matches/demo/summary?lang=en and ?lang=hinglish cache separately in Redis
            HttpResponse<String> summaryResp = get(baseB + "/api/matches/demo/summary?lang=en");
            assertThat(summaryResp.statusCode()).isEqualTo(200);
            JsonNode summaryJson = mapper.readTree(summaryResp.body());
            assertThat(summaryJson.get("matchId").asText()).isEqualTo("demo");
            assertThat(summaryJson.get("bullets")).hasSize(3);
            for (JsonNode b : summaryJson.get("bullets")) {
                assertThat(b.asText()).isNotBlank();
            }
            HttpResponse<String> hiSummaryResp = get(baseB + "/api/matches/demo/summary?lang=hinglish");
            assertThat(hiSummaryResp.statusCode()).isEqualTo(200);
            JsonNode hiSummaryJson = mapper.readTree(hiSummaryResp.body());
            assertThat(hiSummaryJson.get("bullets")).hasSize(3);
            String enCacheKey = "krikbuzz:summary:demo:"
                    + summaryJson.get("gameNumber").asInt() + ":"
                    + summaryJson.get("innings").asInt() + ":"
                    + summaryJson.get("completedOvers").asInt() + ":en";
            String hiCacheKey = enCacheKey.replace(":en", ":hinglish");
            StringRedisTemplate redis = ctxA.getBean(StringRedisTemplate.class);
            assertThat(redis.opsForValue().get(enCacheKey)).isNotBlank();
            assertThat(redis.opsForValue().get(hiCacheKey)).isNotBlank();

            // Verify Ephemeral Crowd Reaction Wave across Instance A -> Instance B
            long seqBeforeReaction = mapper.readTree(get(baseA + "/api/matches/demo").body()).get("lastSeq").asLong();
            long ballsBeforeReaction = mapper.readTree(get(baseA + "/api/matches/demo/balls?since=0").body()).get("balls").size();
            long reactionSentAt = System.currentTimeMillis();
            HttpResponse<String> reactionResp = postJson(baseA + "/api/matches/demo/reactions", "{\"emoji\":\"fire\"}", fanToken);
            assertThat(reactionResp.statusCode()).isEqualTo(202);
            assertThat(reactionLatch.await(1500, TimeUnit.MILLISECONDS))
                    .as("Instance B must receive ephemeral reaction frame via Redis Pub/Sub")
                    .isTrue();
            assertThat(reactionReceivedAtMs.get() - reactionSentAt).isLessThan(1000L);
            assertThat(reactionFrames).isNotEmpty();

            // Zero DB writes & zero next_seq bump from reaction
            long seqAfterReaction = mapper.readTree(get(baseA + "/api/matches/demo").body()).get("lastSeq").asLong();
            long ballsAfterReaction = mapper.readTree(get(baseA + "/api/matches/demo/balls?since=0").body()).get("balls").size();
            assertThat(seqAfterReaction).isEqualTo(seqBeforeReaction);
            assertThat(ballsAfterReaction).isEqualTo(ballsBeforeReaction);

            // Invalid emoji -> 400
            HttpResponse<String> badEmoji = postJson(baseA + "/api/matches/demo/reactions", "{\"emoji\":\"invalid\"}", fanToken);
            assertThat(badEmoji.statusCode()).isEqualTo(400);

            // Spam rate limit (>6 in 5s) -> 429
            int lastStatus = 0;
            for (int i = 0; i < 7; i++) {
                lastStatus = postJson(baseA + "/api/matches/demo/reactions", "{\"emoji\":\"clap\"}", fanToken).statusCode();
                if (lastStatus == 429) {
                    break;
                }
            }
            assertThat(lastStatus).isEqualTo(429);

            System.out.printf("PUBSUB_SCALE_METRICS ballLatency=%dms chatLatency=%dms commentaryLatency=%dms reactionLatency=%dms seq=%d%n",
                    ballLatency, chatLatency, commentaryReceivedAtMs.get() - simSentAt,
                    reactionReceivedAtMs.get() - reactionSentAt, expectedSeq);
        } finally {
            if (wsB != null) {
                try { wsB.sendClose(WebSocket.NORMAL_CLOSURE, "done").get(2, TimeUnit.SECONDS); } catch (Exception ignored) {}
            }
            if (ctxB != null) {
                ctxB.close();
            }
            if (ctxA != null) {
                ctxA.close();
            }
        }
    }

    @Test
    void simulatorLeaderLockAllowsExactlyOneConcurrentInstance() throws Exception {
        ConfigurableApplicationContext ctx = null;
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            ctx = startInstance("lock-test");
            StringRedisTemplate redis = ctx.getBean(StringRedisTemplate.class);
            redis.delete(MatchSimulator.DEMO_LOCK_KEY);

            CyclicBarrier barrier = new CyclicBarrier(2);
            AtomicInteger wins = new AtomicInteger();
            AtomicInteger losses = new AtomicInteger();

            CompletableFuture<Void> f1 = CompletableFuture.runAsync(() -> {
                awaitQuietly(barrier);
                if (MatchSimulator.tryAcquireLeaderLock(redis, MatchSimulator.DEMO_LOCK_KEY, "instance-A")) {
                    wins.incrementAndGet();
                } else {
                    losses.incrementAndGet();
                }
            }, pool);

            CompletableFuture<Void> f2 = CompletableFuture.runAsync(() -> {
                awaitQuietly(barrier);
                if (MatchSimulator.tryAcquireLeaderLock(redis, MatchSimulator.DEMO_LOCK_KEY, "instance-B")) {
                    wins.incrementAndGet();
                } else {
                    losses.incrementAndGet();
                }
            }, pool);

            CompletableFuture.allOf(f1, f2).get(5, TimeUnit.SECONDS);
            assertThat(wins.get()).isEqualTo(1);
            assertThat(losses.get()).isEqualTo(1);

            redis.delete(MatchSimulator.DEMO_LOCK_KEY);
        } finally {
            pool.shutdownNow();
            if (ctx != null) {
                ctx.close();
            }
        }
    }

    private ConfigurableApplicationContext startInstance(String name) {
        return new SpringApplicationBuilder(KrikbuzzApplication.class)
                .profiles("test")
                .run(
                        "--server.port=0",
                        "--spring.application.name=krikbuzz-" + name,
                        "--app.simulator.enabled=false",
                        "--krikbuzz.simulator.enabled=false",
                        "--app.seed.enabled=true",
                        "--spring.jmx.enabled=false"
                );
    }

    private static int portOf(ConfigurableApplicationContext ctx) {
        Environment env = ctx.getEnvironment();
        String port = env.getProperty("local.server.port");
        assertThat(port).isNotBlank();
        return Integer.parseInt(port);
    }

    private String login(String baseUrl, String email, String password) throws Exception {
        String body = mapper.writeValueAsString(java.util.Map.of("email", email, "password", password));
        HttpResponse<String> resp = postJson(baseUrl + "/api/auth/login", body, null);
        assertThat(resp.statusCode()).isEqualTo(200);
        return mapper.readTree(resp.body()).get("token").asText();
    }

    private HttpResponse<String> get(String url) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url)).GET().build();
        return http.send(req, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> postJson(String url, String json, String bearer) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json));
        if (bearer != null) {
            builder.header("Authorization", "Bearer " + bearer);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static void awaitQuietly(CyclicBarrier barrier) {
        try {
            barrier.await(3, TimeUnit.SECONDS);
        } catch (Exception ex) {
            throw new RuntimeException(ex);
        }
    }
}
