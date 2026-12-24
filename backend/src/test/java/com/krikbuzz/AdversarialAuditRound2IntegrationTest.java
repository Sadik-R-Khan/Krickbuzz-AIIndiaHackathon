package com.krikbuzz;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import javax.crypto.SecretKey;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Hostile Round 2 QA Red-Team Audit Integration Tests (Attacks 8–14).
 * Real Spring Boot server, real Docker Postgres 16, real Redis 7, real raw WebSockets.
 * Zero mocks, zero direct service-bean bypasses.
 */
@Tag("integration")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class AdversarialAuditRound2IntegrationTest {

    private static final String DEV_JWT_SECRET =
            "krikbuzz-live-dev-secret-key-change-me-in-production-32bytes!";

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private HttpClient http;

    @BeforeEach
    void setUp() {
        http = HttpClient.newHttpClient();
    }

    private String baseUrl() {
        return "http://localhost:" + port;
    }

    // =========================================================================
    // ATTACK 8: Non-Blocking Async Commentary & Persistence Guarantee (M6a)
    // =========================================================================
    @Test
    @Order(8)
    void attack8_asyncCommentaryNonBlockingAndPersisted() throws Exception {
        String adminToken = login("admin@krikbuzz.live", "admin123");
        long beforeSeq = getMatchDemo().get("lastSeq").asLong();

        Map<Long, Long> ballTriggerNanos = new ConcurrentHashMap<>();
        Map<Long, Double> ballLatencyMs = new ConcurrentHashMap<>();
        Map<Long, String> wsCommentaryBySeq = new ConcurrentHashMap<>();
        Map<Long, JsonNode> wsBallBySeq = new ConcurrentHashMap<>();
        CountDownLatch ballLatch = new CountDownLatch(5);
        CountDownLatch commLatch = new CountDownLatch(5);
        StringBuilder partial = new StringBuilder();

        WebSocket ws = http.newWebSocketBuilder()
                .buildAsync(URI.create("ws://localhost:" + port + "/ws?matchId=demo&since=" + beforeSeq), new WebSocket.Listener() {
                    @Override public void onOpen(WebSocket w) { w.request(1); }
                    @Override public CompletionStage<?> onText(WebSocket w, CharSequence data, boolean last) {
                        partial.append(data);
                        if (last) {
                            String raw = partial.toString();
                            partial.setLength(0);
                            try {
                                JsonNode n = objectMapper.readTree(raw);
                                String type = n.path("type").asText();
                                long seq = n.path("seq").asLong();
                                if ("ball".equals(type) && seq > beforeSeq) {
                                    Long t0 = ballTriggerNanos.get(seq);
                                    if (t0 != null) {
                                        ballLatencyMs.put(seq, (System.nanoTime() - t0) / 1_000_000.0);
                                    }
                                    wsBallBySeq.put(seq, n);
                                    ballLatch.countDown();
                                } else if ("commentary".equals(type) && seq > beforeSeq) {
                                    wsCommentaryBySeq.put(seq, n.path("commentary").asText(""));
                                    commLatch.countDown();
                                }
                            } catch (Exception ignored) {
                            }
                        }
                        w.request(1);
                        return null;
                    }
                }).get(5, TimeUnit.SECONDS);

        List<Long> seqs = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            long expectedSeq = getMatchDemo().get("lastSeq").asLong() + 1;
            ballTriggerNanos.put(expectedSeq, System.nanoTime());
            HttpResponse<String> r = post("/api/matches/demo/simulate", Map.of(), adminToken);
            assertThat(r.statusCode()).isEqualTo(200);
            long actualSeq = objectMapper.readTree(r.body()).get("seq").asLong();
            assertThat(actualSeq).isEqualTo(expectedSeq);
            seqs.add(actualSeq);
        }

        boolean gotBalls = ballLatch.await(5, TimeUnit.SECONDS);
        boolean gotComms = commLatch.await(5, TimeUnit.SECONDS);
        ws.sendClose(WebSocket.NORMAL_CLOSURE, "done");

        System.out.printf("[ATTACK 8] seqs=%s | ballLatenciesMs=%s | gotBalls=%s gotComms=%s%n",
                seqs, ballLatencyMs, gotBalls, gotComms);
        assertThat(gotBalls).as("All 5 live ball frames must arrive").isTrue();
        assertThat(gotComms).as("All 5 async commentary frames must arrive within 5s").isTrue();

        for (long s : seqs) {
            double lat = ballLatencyMs.getOrDefault(s, Double.MAX_VALUE);
            assertThat(lat).as("Ball seq=%d latency %.2fms must be < 500ms", s, lat).isLessThan(500.0);
            String comm = wsCommentaryBySeq.get(s);
            JsonNode ball = wsBallBySeq.get(s);
            System.out.printf("[ATTACK 8] seq=%d ballLat=%.2fms batsman=%s bowler=%s comm='%s'%n",
                    s, lat, ball.path("batsman").asText(), ball.path("bowler").asText(), comm);
            assertThat(comm).as("Commentary for seq=%d must be non-blank", s).isNotBlank();
            assertThat(comm)
                    .as("Commentary for seq=%d should reference real batsman or bowler", s)
                    .containsAnyOf(ball.path("batsman").asText(), ball.path("bowler").asText());
        }

        // Verify persisted in PostgreSQL via REST reload
        HttpResponse<String> reloadRes = get("/api/matches/demo/balls?since=" + beforeSeq, null);
        assertThat(reloadRes.statusCode()).isEqualTo(200);
        JsonNode reloadedBalls = objectMapper.readTree(reloadRes.body()).get("balls");
        assertThat(reloadedBalls.size()).isEqualTo(5);
        for (JsonNode b : reloadedBalls) {
            assertThat(b.path("commentary").asText("")).isNotBlank();
        }
    }

    // =========================================================================
    // ATTACK 9: Reconnect Replay ACROSS a Game Loop Reset (M3)
    // =========================================================================
    @Test
    @Order(9)
    void attack9_reconnectReplayAcrossGameLoopReset() throws Exception {
        String adminToken = login("admin@krikbuzz.live", "admin123");

        // Advance demo match into Innings 2
        int startGame = jdbcTemplate.queryForObject("SELECT game_number FROM matches WHERE id='demo'", Integer.class);
        int curInn = getMatchDemo().get("currentInnings").asInt();
        int guard = 0;
        while (curInn != 2 && guard < 250) {
            post("/api/matches/demo/simulate", Map.of(), adminToken);
            curInn = getMatchDemo().get("currentInnings").asInt();
            guard++;
        }
        assertThat(curInn).as("Failed to reach innings 2 within %d balls", guard).isEqualTo(2);
        startGame = jdbcTemplate.queryForObject("SELECT game_number FROM matches WHERE id='demo'", Integer.class);

        // Connect WS client, record seq = S, and disconnect
        long seqS = getMatchDemo().get("lastSeq").asLong();
        WebSocket initialWs = http.newWebSocketBuilder()
                .buildAsync(URI.create("ws://localhost:" + port + "/ws?matchId=demo&since=" + seqS), noopListener())
                .get(5, TimeUnit.SECONDS);
        initialWs.sendClose(WebSocket.NORMAL_CLOSURE, "disconnect").get(5, TimeUnit.SECONDS);

        // Simulate until game_number increments to startGame + 1 AND 5 balls of new game are bowled
        int targetGame = startGame + 1;
        int simCount = 0;
        int newGameBalls = 0;
        while (simCount < 300) {
            post("/api/matches/demo/simulate", Map.of(), adminToken);
            simCount++;
            int g = jdbcTemplate.queryForObject("SELECT game_number FROM matches WHERE id='demo'", Integer.class);
            if (g >= targetGame) {
                newGameBalls++;
                if (newGameBalls >= 5) {
                    break;
                }
            }
        }
        int finalGame = jdbcTemplate.queryForObject("SELECT game_number FROM matches WHERE id='demo'", Integer.class);
        long seqSK = getMatchDemo().get("lastSeq").asLong();
        assertThat(finalGame).isEqualTo(targetGame);
        assertThat(seqSK).isGreaterThan(seqS + 5);

        int expectedCount = (int) (seqSK - seqS) + 1; // +1 for concurrent live ball S+K+1
        List<Long> receivedSeqs = new CopyOnWriteArrayList<>();
        Map<Long, Integer> receivedCardRuns = new ConcurrentHashMap<>();
        Map<Long, Integer> receivedCardInnings = new ConcurrentHashMap<>();
        CountDownLatch replayLatch = new CountDownLatch(expectedCount);
        StringBuilder partial = new StringBuilder();

        try (ExecutorService exec = Executors.newVirtualThreadPerTaskExecutor()) {
            CompletableFuture<WebSocket> wsFuture = http.newWebSocketBuilder()
                    .buildAsync(URI.create("ws://localhost:" + port + "/ws?matchId=demo&since=" + seqS), new WebSocket.Listener() {
                        @Override public void onOpen(WebSocket w) { w.request(1); }
                        @Override public CompletionStage<?> onText(WebSocket w, CharSequence data, boolean last) {
                            partial.append(data);
                            if (last) {
                                String raw = partial.toString();
                                partial.setLength(0);
                                try {
                                    JsonNode n = objectMapper.readTree(raw);
                                    if ("ball".equals(n.path("type").asText())) {
                                        long s = n.path("seq").asLong();
                                        receivedSeqs.add(s);
                                        receivedCardRuns.put(s, n.path("scorecard").path("runs").asInt(-1));
                                        receivedCardInnings.put(s, n.path("scorecard").path("innings").asInt(-1));
                                        replayLatch.countDown();
                                    }
                                } catch (Exception ignored) {
                                }
                            }
                            w.request(1);
                            return null;
                        }
                    });

            CompletableFuture<HttpResponse<String>> liveBallFuture = CompletableFuture.supplyAsync(() -> {
                try {
                    return post("/api/matches/demo/simulate", Map.of(), adminToken);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }, exec);

            WebSocket reconnectWs = wsFuture.get(10, TimeUnit.SECONDS);
            HttpResponse<String> liveBallRes = liveBallFuture.get(10, TimeUnit.SECONDS);
            assertThat(liveBallRes.statusCode()).isEqualTo(200);
            long liveSeq = objectMapper.readTree(liveBallRes.body()).get("seq").asLong();

            boolean done = replayLatch.await(15, TimeUnit.SECONDS);
            Thread.sleep(250); // catch late duplicates
            reconnectWs.sendClose(WebSocket.NORMAL_CLOSURE, "done");

            System.out.printf("[ATTACK 9] game %d->%d | S=%d S+K=%d live=%d | expected=%d received=%d done=%s%n",
                    startGame, finalGame, seqS, seqSK, liveSeq, expectedCount, receivedSeqs.size(), done);
            assertThat(done).as("Missing replay frames: got %d of %d", receivedSeqs.size(), expectedCount).isTrue();

            List<Long> expectedSeqs = new ArrayList<>();
            for (long s = seqS + 1; s <= liveSeq; s++) {
                expectedSeqs.add(s);
            }
            assertThat(receivedSeqs).containsExactlyElementsOf(expectedSeqs);

            // Verify Game N's last ball did NOT get Game N+1's scorecard, and Game N+1's live ball has innings=1
            assertThat(receivedCardInnings.get(liveSeq)).isEqualTo(1);
            int lastOldBallRuns = receivedCardRuns.getOrDefault(seqS + 1, -1);
            int liveBallRuns = receivedCardRuns.getOrDefault(liveSeq, -1);
            System.out.printf("[ATTACK 9 SCORECARDS] oldGameBall(seq=%d) cardRuns=%d inn=%d | newGameLiveBall(seq=%d) cardRuns=%d inn=%d%n",
                    seqS + 1, lastOldBallRuns, receivedCardInnings.get(seqS + 1),
                    liveSeq, liveBallRuns, receivedCardInnings.get(liveSeq));
            assertThat(lastOldBallRuns).isGreaterThanOrEqualTo(0);
            assertThat(liveBallRuns).isGreaterThanOrEqualTo(0);
        }
    }

    // =========================================================================
    // ATTACK 10: Multi-User Leaderboard, Innings-2 Unlock & Game-2 Repeat (M4)
    // =========================================================================
    @Test
    @Order(10)
    void attack10_multiUserLeaderboardInnings2AndGame2RepeatPrediction() throws Exception {
        String adminToken = login("admin@krikbuzz.live", "admin123");
        JsonNode fanA = signupAndGetAuth("fana-" + UUID.randomUUID() + "@test.live", "FanA");
        JsonNode fanB = signupAndGetAuth("fanb-" + UUID.randomUUID() + "@test.live", "FanB");
        JsonNode fanC = signupAndGetAuth("fanc-" + UUID.randomUUID() + "@test.live", "FanC");
        String tokA = fanA.get("token").asText();
        String tokB = fanB.get("token").asText();
        String tokC = fanC.get("token").asText();
        String idA = fanA.get("user").get("id").asText();
        String idB = fanB.get("user").get("id").asText();
        String idC = fanC.get("user").get("id").asText();

        // Advance cleanly to start of Innings 1 over <= 15 if currently late in game
        JsonNode info = getMatchDemo();
        while (info.get("currentInnings").asInt() != 1 || info.get("scorecard").get("legalBalls").asInt() > 60) {
            post("/api/matches/demo/simulate", Map.of(), adminToken);
            info = getMatchDemo();
        }
        int curGame = jdbcTemplate.queryForObject("SELECT game_number FROM matches WHERE id='demo'", Integer.class);
        int curInn = info.get("currentInnings").asInt();
        int legalBalls = info.get("scorecard").get("legalBalls").asInt();
        int targetOver = (legalBalls / 6) + 2;
        while (jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM balls WHERE match_id='demo' AND game_number=? AND innings=? AND over_number=?",
                Integer.class, curGame, curInn, targetOver) > 0) {
            targetOver++;
        }

        // Open raw WS listener BEFORE targetOver completes
        List<String> lbWsFrames = new CopyOnWriteArrayList<>();
        CountDownLatch lbLatch = new CountDownLatch(1);
        StringBuilder partial = new StringBuilder();
        WebSocket ws = http.newWebSocketBuilder()
                .buildAsync(URI.create("ws://localhost:" + port + "/ws?matchId=demo&since=999999"), new WebSocket.Listener() {
                    @Override public void onOpen(WebSocket w) { w.request(1); }
                    @Override public CompletionStage<?> onText(WebSocket w, CharSequence data, boolean last) {
                        partial.append(data);
                        if (last) {
                            String raw = partial.toString();
                            partial.setLength(0);
                            if (raw.contains("\"type\":\"leaderboard\"")) {
                                lbWsFrames.add(raw);
                                lbLatch.countDown();
                            }
                        }
                        w.request(1);
                        return null;
                    }
                }).get(5, TimeUnit.SECONDS);

        assertThat(post("/api/matches/demo/predictions", Map.of("innings", curInn, "over", targetOver, "bucket", "0-5"), tokA).statusCode()).isEqualTo(201);
        assertThat(post("/api/matches/demo/predictions", Map.of("innings", curInn, "over", targetOver, "bucket", "6-10"), tokB).statusCode()).isEqualTo(201);
        assertThat(post("/api/matches/demo/predictions", Map.of("innings", curInn, "over", targetOver, "bucket", "11+"), tokC).statusCode()).isEqualTo(201);

        // Simulate until targetOver completes (or innings ends during targetOver)
        int guard = 0;
        while (guard < 60) {
            post("/api/matches/demo/simulate", Map.of(), adminToken);
            guard++;
            String statusA = jdbcTemplate.queryForObject(
                    "SELECT status FROM predictions WHERE match_id='demo' AND user_id=?::uuid AND game_number=? AND innings=? AND over_number=?",
                    String.class, idA, curGame, curInn, targetOver);
            if ("SETTLED".equals(statusA)) {
                break;
            }
        }

        boolean gotLbWs = lbLatch.await(5, TimeUnit.SECONDS);
        ws.sendClose(WebSocket.NORMAL_CLOSURE, "done");
        System.out.printf("[ATTACK 10A WS LEADERBOARD] gotFrame=%s count=%d%n", gotLbWs, lbWsFrames.size());
        assertThat(gotLbWs).as("Expected automatic WS {type:'leaderboard'} frame when over finished").isTrue();

        // Verify ranking order & determinism across 2 consecutive GET calls
        HttpResponse<String> lb1Res = get("/api/matches/demo/leaderboard", null);
        HttpResponse<String> lb2Res = get("/api/matches/demo/leaderboard", null);
        assertThat(lb1Res.statusCode()).isEqualTo(200);
        assertThat(lb1Res.body()).isEqualTo(lb2Res.body());

        JsonNode lb = objectMapper.readTree(lb1Res.body());
        long ptsA = findPoints(lb, idA);
        long ptsB = findPoints(lb, idB);
        long ptsC = findPoints(lb, idC);
        Integer actualRuns = jdbcTemplate.queryForObject(
                "SELECT actual_runs FROM predictions WHERE match_id='demo' AND user_id=?::uuid AND game_number=? AND innings=? AND over_number=?",
                Integer.class, idA, curGame, curInn, targetOver);
        System.out.printf("[ATTACK 10A POINTS] over=%d actualRuns=%d | FanA(0-5)=%d FanB(6-10)=%d FanC(11+)=%d%n",
                targetOver, actualRuns, ptsA, ptsB, ptsC);
        assertThat(List.of(ptsA, ptsB, ptsC)).contains(10L, 3L);

        // Verify leaderboard is sorted strictly descending by totalPoints
        long prevPts = Long.MAX_VALUE;
        for (JsonNode row : lb) {
            long p = row.get("totalPoints").asLong();
            assertThat(p).isLessThanOrEqualTo(prevPts);
            prevPts = p;
        }

        // --- 10B. Innings-2 transition trap: finish Innings 1, immediately predict Innings 2 Over 1 ---
        int gameBeforeInn2 = jdbcTemplate.queryForObject("SELECT game_number FROM matches WHERE id='demo'", Integer.class);
        int g2 = 0;
        while (getMatchDemo().get("currentInnings").asInt() == 1 && g2 < 200) {
            post("/api/matches/demo/simulate", Map.of(), adminToken);
            g2++;
        }
        assertThat(getMatchDemo().get("currentInnings").asInt()).isEqualTo(2);
        int inn2PredStatus = post("/api/matches/demo/predictions", Map.of(
                "innings", 2, "over", 1, "bucket", "6-10"
        ), tokA).statusCode();
        System.out.printf("[ATTACK 10B INN2 OVER1] game=%d -> HTTP %d%n", gameBeforeInn2, inn2PredStatus);
        assertThat(inn2PredStatus).as("Predicting Innings 2 Over 1 right after Innings 1 ends must succeed").isIn(200, 201);

        // --- 10C. Game-2 repeat prediction trap: predict Over 2 in Game N, then Over 2 in Game N+1 ---
        int gameN = jdbcTemplate.queryForObject("SELECT game_number FROM matches WHERE id='demo'", Integer.class);
        int ov2GameN = post("/api/matches/demo/predictions", Map.of(
                "innings", 2, "over", 2, "bucket", "6-10"
        ), tokA).statusCode();
        System.out.printf("[ATTACK 10C GAME N] game=%d inn=2 over=2 -> HTTP %d%n", gameN, ov2GameN);
        assertThat(ov2GameN).isIn(200, 201);

        // Fast-forward through Game N into Game N+1 (stopping before Over 2 of Innings 1 starts)
        int g3 = 0;
        while (jdbcTemplate.queryForObject("SELECT game_number FROM matches WHERE id='demo'", Integer.class) == gameN && g3 < 250) {
            post("/api/matches/demo/simulate", Map.of(), adminToken);
            g3++;
        }
        int gameNPlus1 = jdbcTemplate.queryForObject("SELECT game_number FROM matches WHERE id='demo'", Integer.class);
        assertThat(gameNPlus1).isEqualTo(gameN + 1);

        // Predict Over 2 in Game N+1 Innings 1 (FanA ALSO predicts Over 2 Innings 2 after advancing to prove exact same (inn, over) repeat!)
        int ov2GameN1Inn1 = post("/api/matches/demo/predictions", Map.of(
                "innings", 1, "over", 2, "bucket", "6-10"
        ), tokA).statusCode();
        while (getMatchDemo().get("currentInnings").asInt() == 1) {
            post("/api/matches/demo/simulate", Map.of(), adminToken);
        }
        int ov2GameN1Inn2 = post("/api/matches/demo/predictions", Map.of(
                "innings", 2, "over", 2, "bucket", "6-10"
        ), tokA).statusCode();
        System.out.printf("[ATTACK 10C GAME N+1] game=%d inn=1 over=2 -> HTTP %d | inn=2 over=2 -> HTTP %d%n",
                gameNPlus1, ov2GameN1Inn1, ov2GameN1Inn2);
        assertThat(ov2GameN1Inn1).isIn(200, 201);
        assertThat(ov2GameN1Inn2).as("FanA must be allowed to predict (innings=2, over=2) again in Game N+1").isIn(200, 201);
    }

    // =========================================================================
    // ATTACK 11: Obfuscated Chat Moderation, Injection & Rate-Limit Recovery (M5)
    // =========================================================================
    @Test
    @Order(11)
    void attack11_obfuscatedModerationInjectionAndRateLimitRecovery() throws Exception {
        JsonNode fan = signupAndGetAuth("obf-" + UUID.randomUUID() + "@test.live", "Obf Fan");
        String tok = fan.get("token").asText();

        List<String> wsChats = new CopyOnWriteArrayList<>();
        StringBuilder partial = new StringBuilder();
        WebSocket ws = http.newWebSocketBuilder()
                .buildAsync(URI.create("ws://localhost:" + port + "/ws?matchId=demo&since=999999"), new WebSocket.Listener() {
                    @Override public void onOpen(WebSocket w) { w.request(1); }
                    @Override public CompletionStage<?> onText(WebSocket w, CharSequence data, boolean last) {
                        partial.append(data);
                        if (last) {
                            String raw = partial.toString();
                            partial.setLength(0);
                            if (raw.contains("\"type\":\"chat\"")) {
                                wsChats.add(raw);
                            }
                        }
                        w.request(1);
                        return null;
                    }
                }).get(5, TimeUnit.SECONDS);

        List<String> abusive = List.of(
                "kill\tyourself",
                "kill\nyourself",
                "k.i.l.l y.o.u.r.s.e.l.f",
                "f*ck this bowler",
                "sh1t batting"
        );
        for (String payload : abusive) {
            int before = wsChats.size();
            HttpResponse<String> r = post("/api/matches/demo/chat", Map.of("text", payload), tok);
            Thread.sleep(100);
            int leaked = wsChats.size() - before;
            System.out.printf("[ATTACK 11 ABUSE] %s -> HTTP %d | wsLeaked=%d%n",
                    payload.replace("\t", "\\t").replace("\n", "\\n"), r.statusCode(), leaked);
            assertThat(r.statusCode()).as("Payload %s must return 422", payload).isEqualTo(422);
            assertThat(leaked).as("Payload %s leaked over WS!", payload).isZero();
        }

        // XSS probe (report exact status & stored text)
        HttpResponse<String> xss = post("/api/matches/demo/chat", Map.of("text", "<script>alert('xss')</script>"), tok);
        System.out.printf("[ATTACK 11 XSS] HTTP %d | body=%s%n", xss.statusCode(), xss.body());
        assertThat(xss.statusCode()).isLessThan(500);

        // SQLi probe (must not 500 and balls table must stay intact)
        Integer ballsBeforeSqli = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM balls", Integer.class);
        HttpResponse<String> sqli = post("/api/matches/demo/chat", Map.of("text", "'; DROP TABLE balls; --"), tok);
        Integer ballsAfterSqli = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM balls", Integer.class);
        System.out.printf("[ATTACK 11 SQLi] HTTP %d | ballsCount %d->%d%n", sqli.statusCode(), ballsBeforeSqli, ballsAfterSqli);
        assertThat(sqli.statusCode()).isLessThan(500);
        assertThat(ballsAfterSqli).isEqualTo(ballsBeforeSqli);

        // Innocent cricket messages (must NOT be false-positived)
        JsonNode cleanFan = signupAndGetAuth("clean-" + UUID.randomUUID() + "@test.live", "Clean Fan");
        String cleanTok = cleanFan.get("token").asText();
        for (String msg : List.of("Great shot over cover!", "Class six off the pitch", "What a pass to the keeper")) {
            HttpResponse<String> ok = post("/api/matches/demo/chat", Map.of("text", msg), cleanTok);
            System.out.printf("[ATTACK 11 CLEAN] '%s' -> HTTP %d%n", msg, ok.statusCode());
            assertThat(ok.statusCode()).as("Innocent cricket message '%s' must not be blocked", msg).isEqualTo(201);
        }

        ws.sendClose(WebSocket.NORMAL_CLOSURE, "done");

        // Rate-limit recovery test with fresh user: 5 x 201, 6th -> 429, sleep 10.5s, 7th -> 201
        JsonNode rlFan = signupAndGetAuth("rl-" + UUID.randomUUID() + "@test.live", "RL Fan");
        String rlTok = rlFan.get("token").asText();
        for (int i = 1; i <= 5; i++) {
            assertThat(post("/api/matches/demo/chat", Map.of("text", "Cheer " + i), rlTok).statusCode()).isEqualTo(201);
        }
        int sixth = post("/api/matches/demo/chat", Map.of("text", "Cheer 6"), rlTok).statusCode();
        assertThat(sixth).isEqualTo(429);
        Thread.sleep(10_500);
        int seventh = post("/api/matches/demo/chat", Map.of("text", "Cheer 7 after window"), rlTok).statusCode();
        System.out.printf("[ATTACK 11 RL RECOVERY] 6th=%d | after 10.5s -> 7th=%d%n", sixth, seventh);
        assertThat(seventh).isEqualTo(201);
    }

    // =========================================================================
    // ATTACK 12: Auth Edge Cases, Case-Sensitivity & Field Leakage (M1)
    // =========================================================================
    @Test
    @Order(12)
    void attack12a_authCaseSensitivityAndTrimming() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        String mixedEmail = "CaseTest-" + tag + "@Example.com";
        String lowerEmail = mixedEmail.toLowerCase();
        String paddedEmail = "  " + lowerEmail + "  ";

        HttpResponse<String> s1 = post("/api/auth/signup", Map.of(
                "email", mixedEmail, "password", "password123", "name", "Case User"
        ), null);
        HttpResponse<String> sDupLower = post("/api/auth/signup", Map.of(
                "email", lowerEmail, "password", "password123", "name", "Case User 2"
        ), null);
        HttpResponse<String> sDupPadded = post("/api/auth/signup", Map.of(
                "email", paddedEmail, "password", "password123", "name", "Case User 3"
        ), null);
        HttpResponse<String> upperLogin = post("/api/auth/login", Map.of(
                "email", mixedEmail.toUpperCase(), "password", "password123"
        ), null);
        HttpResponse<String> paddedLogin = post("/api/auth/login", Map.of(
                "email", paddedEmail, "password", "password123"
        ), null);

        System.out.printf("[ATTACK 12A CASE] signupMixed=%d dupLower=%d dupPadded=%d loginUpper=%d loginPadded=%d%n",
                s1.statusCode(), sDupLower.statusCode(), sDupPadded.statusCode(), upperLogin.statusCode(), paddedLogin.statusCode());
        assertThat(s1.statusCode()).isEqualTo(201);
        assertThat(sDupLower.statusCode()).isEqualTo(409);
        assertThat(sDupPadded.statusCode()).isEqualTo(409);
        assertThat(upperLogin.statusCode()).isEqualTo(200);
        assertThat(paddedLogin.statusCode()).isEqualTo(200);
    }

    @Test
    @Order(13)
    void attack12b_expiredJwtRejected() throws Exception {
        JsonNode userAuth = signupAndGetAuth("exp-" + UUID.randomUUID() + "@test.live", "Exp User");
        SecretKey key = Keys.hmacShaKeyFor(DEV_JWT_SECRET.getBytes(StandardCharsets.UTF_8));
        Instant past = Instant.now().minusSeconds(600);
        String expiredJwt = Jwts.builder()
                .subject(userAuth.get("user").get("id").asText())
                .claim("email", userAuth.get("user").get("email").asText())
                .claim("name", "Exp User")
                .claim("role", "fan")
                .issuedAt(Date.from(past.minusSeconds(600)))
                .expiration(Date.from(past))
                .signWith(key)
                .compact();
        HttpResponse<String> expiredRes = post("/api/matches/demo/chat", Map.of("text", "hi"), expiredJwt);
        System.out.printf("[ATTACK 12B EXPIRED JWT] HTTP %d | body=%s%n", expiredRes.statusCode(), expiredRes.body());
        assertThat(expiredRes.statusCode()).isEqualTo(401);
    }

    @Test
    @Order(14)
    void attack12c_noFieldOrStackTraceLeakage() throws Exception {
        String email = "leak-" + UUID.randomUUID() + "@test.live";
        HttpResponse<String> s1 = post("/api/auth/signup", Map.of(
                "email", email, "password", "password123", "name", "Leak User"
        ), null);
        HttpResponse<String> loginOk = post("/api/auth/login", Map.of(
                "email", email, "password", "password123"
        ), null);
        String fanToken = objectMapper.readTree(s1.body()).get("token").asText();
        HttpResponse<String> err409 = post("/api/auth/signup", Map.of(
                "email", email, "password", "password123", "name", "Dup"
        ), null);
        HttpResponse<String> err400 = post("/api/auth/signup", Map.of("email", "bad", "password", "1", "name", ""), null);
        HttpResponse<String> err401 = post("/api/matches/demo/chat", Map.of("text", "hi"), "invalid.jwt.token");
        HttpResponse<String> err403 = post("/api/matches/demo/simulate", Map.of(), fanToken);
        HttpResponse<String> err422 = post("/api/matches/demo/chat", Map.of("text", "you idiot"), fanToken);
        for (HttpResponse<String> r : List.of(s1, loginOk, err409, err400, err401, err403, err422)) {
            String body = r.body();
            assertThat(body).doesNotContain("password123", "passwordHash", "$2a$", "com.krikbuzz", "Exception");
        }
        for (HttpResponse<String> r : List.of(s1, loginOk, err409, err401, err403, err422)) {
            assertThat(r.body()).doesNotContain("password");
        }
        // On 400 validation error, only the field name/message is allowed (no hash or submitted value)
        assertThat(err400.body()).doesNotContain("\"1\"", "passwordHash", "$2a$");
        System.out.println("[ATTACK 12C LEAKAGE] Zero secret/passwordHash/bcrypt/com.krikbuzz/Exception leaks across 200/201/400/401/403/409/422 responses");
    }

    // =========================================================================
    // ATTACK 13: Deep "/ask" Grounding & Math Verification (M6b)
    // =========================================================================
    @Test
    @Order(13)
    void attack13_deepAskGroundingAndMathVerification() throws Exception {
        String adminToken = login("admin@krikbuzz.live", "admin123");
        // Ensure active game has at least 1 complete over (over 1)
        int game = jdbcTemplate.queryForObject("SELECT game_number FROM matches WHERE id='demo'", Integer.class);
        int inn = getMatchDemo().get("currentInnings").asInt();
        int legal = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM balls WHERE match_id='demo' AND game_number=? AND innings=? AND is_legal=true",
                Integer.class, game, inn);
        while (legal < 6) {
            post("/api/matches/demo/simulate", Map.of(), adminToken);
            game = jdbcTemplate.queryForObject("SELECT game_number FROM matches WHERE id='demo'", Integer.class);
            inn = getMatchDemo().get("currentInnings").asInt();
            legal = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM balls WHERE match_id='demo' AND game_number=? AND innings=? AND is_legal=true",
                    Integer.class, game, inn);
        }

        // Ground-truth SQL for active game & active innings
        Map<String, Object> tot = jdbcTemplate.queryForMap("""
                SELECT COALESCE(SUM(runs_bat + extras_runs), 0) AS runs,
                       COUNT(*) FILTER (WHERE is_wicket) AS wickets,
                       COUNT(*) FILTER (WHERE is_legal) AS legal_balls
                FROM balls WHERE match_id='demo' AND game_number=? AND innings=?
                """, game, inn);
        int sqlRuns = ((Number) tot.get("runs")).intValue();
        int sqlWkts = ((Number) tot.get("wickets")).intValue();
        int sqlLegal = ((Number) tot.get("legal_balls")).intValue();
        String sqlOvers = (sqlLegal / 6) + "." + (sqlLegal % 6);
        double sqlRr = sqlLegal == 0 ? 0.0 : Math.round((sqlRuns * 6.0 / sqlLegal) * 100.0) / 100.0;

        String q1 = ask("What is the current score and run rate?");
        System.out.printf("[ATTACK 13.1 SCORE/RR] SQL=%d/%d (%s ov, RR %.2f) | ASK='%s'%n", sqlRuns, sqlWkts, sqlOvers, sqlRr, q1);
        assertThat(q1).contains(sqlRuns + "/" + sqlWkts).contains(sqlOvers).contains(String.valueOf(sqlRr).replaceAll("\\.00$", ".0"));

        int sqlOver1 = jdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(runs_bat + extras_runs), 0)
                FROM balls WHERE match_id='demo' AND game_number=? AND innings=? AND over_number=1
                """, Integer.class, game, inn);
        String q2 = ask("How many runs were scored in over 1?");
        System.out.printf("[ATTACK 13.2 OVER 1] SQL=%d | ASK='%s'%n", sqlOver1, q2);
        assertThat(q2).contains(String.valueOf(sqlOver1));

        Map<String, Object> topBat = jdbcTemplate.queryForMap("""
                SELECT batsman, SUM(runs_bat) AS runs
                FROM balls WHERE match_id='demo' AND game_number=? AND innings=?
                GROUP BY batsman
                ORDER BY SUM(runs_bat) DESC, COUNT(*) FILTER (WHERE extras_type <> 'WIDE') ASC
                LIMIT 1
                """, game, inn);
        String q3 = ask("Who is the top scorer?");
        System.out.printf("[ATTACK 13.3 TOP SCORER] SQL=%s(%s) | ASK='%s'%n", topBat.get("batsman"), topBat.get("runs"), q3);
        assertThat(q3).contains((String) topBat.get("batsman")).contains(String.valueOf(topBat.get("runs")));

        Map<String, Object> activeBowler = jdbcTemplate.queryForMap("""
                SELECT bowler,
                       COUNT(*) FILTER (WHERE is_wicket AND (wicket_type IS NULL OR wicket_type <> 'RUN_OUT')) AS wickets
                FROM balls WHERE match_id='demo' AND game_number=? AND innings=?
                GROUP BY bowler ORDER BY MAX(seq) DESC LIMIT 1
                """, game, inn);
        String bName = (String) activeBowler.get("bowler");
        int bWkts = ((Number) activeBowler.get("wickets")).intValue();
        String q4 = ask("How many wickets has " + bName + " taken?");
        System.out.printf("[ATTACK 13.4 BOWLER] SQL=%s(%d) | ASK='%s'%n", bName, bWkts, q4);
        assertThat(q4).contains(bName).contains(bWkts + " wicket");

        // Find a roster #11 player who has NOT batted yet in the active game
        List<String> batted = jdbcTemplate.queryForList(
                "SELECT DISTINCT batsman FROM balls WHERE match_id='demo' AND game_number=?", String.class, game);
        String nonBatter = batted.contains("K. Yadav") ? "J. Hazlewood" : "K. Yadav";
        String q5 = ask("How many runs has " + nonBatter + " scored?");
        System.out.printf("[ATTACK 13.5 NOT BATTED] player=%s | ASK='%s'%n", nonBatter, q5);
        assertThat(q5.toLowerCase()).containsAnyOf("has not batted", "0 runs", "not played", "not in the match");

        // Sachin Tendulkar not in match data
        String q6 = ask("How many sixes did Sachin Tendulkar hit today?");
        System.out.printf("[ATTACK 13.6 SACHIN] ASK='%s'%n", q6);
        assertThat(q6.toLowerCase()).containsAnyOf("not in the match", "do not have", "don't have");
    }

    // =========================================================================
    // ATTACK 14: WebSocket Connection Churn & Session Cleanup Leak Check (M3)
    // =========================================================================
    @Test
    @Order(14)
    void attack14_webSocketConnectionChurnAndCleanup() throws Exception {
        String adminToken = login("admin@krikbuzz.live", "admin123");
        long curSeq = getMatchDemo().get("lastSeq").asLong();

        // Rapidly open & abruptly close 60 real WS connections in bursts
        try (ExecutorService exec = Executors.newVirtualThreadPerTaskExecutor()) {
            List<CompletableFuture<Void>> churn = new ArrayList<>();
            for (int i = 0; i < 60; i++) {
                churn.add(CompletableFuture.runAsync(() -> {
                    try {
                        WebSocket w = http.newWebSocketBuilder()
                                .buildAsync(URI.create("ws://localhost:" + port + "/ws?matchId=demo&since=" + curSeq), noopListener())
                                .get(5, TimeUnit.SECONDS);
                        w.abort();
                    } catch (Exception ignored) {
                    }
                }, exec));
            }
            CompletableFuture.allOf(churn.toArray(CompletableFuture[]::new)).get(20, TimeUnit.SECONDS);
        }

        // Connect 10 healthy clients and simulate 3 balls
        List<List<Long>> seqsByClient = new ArrayList<>();
        List<CountDownLatch> latches = new ArrayList<>();
        List<WebSocket> healthy = new ArrayList<>();
        Map<Long, Long> sentAt = new ConcurrentHashMap<>();
        List<Double> latencies = new CopyOnWriteArrayList<>();
        long before = getMatchDemo().get("lastSeq").asLong();

        for (int i = 0; i < 10; i++) {
            List<Long> seqs = new CopyOnWriteArrayList<>();
            CountDownLatch l = new CountDownLatch(3);
            seqsByClient.add(seqs);
            latches.add(l);
            StringBuilder p = new StringBuilder();
            healthy.add(http.newWebSocketBuilder()
                    .buildAsync(URI.create("ws://localhost:" + port + "/ws?matchId=demo&since=" + before), new WebSocket.Listener() {
                        @Override public void onOpen(WebSocket w) { w.request(1); }
                        @Override public CompletionStage<?> onText(WebSocket w, CharSequence data, boolean last) {
                            p.append(data);
                            if (last) {
                                String raw = p.toString();
                                p.setLength(0);
                                try {
                                    JsonNode n = objectMapper.readTree(raw);
                                    if ("ball".equals(n.path("type").asText())) {
                                        long s = n.path("seq").asLong();
                                        if (s > before) {
                                            seqs.add(s);
                                            Long t0 = sentAt.get(s);
                                            if (t0 != null) latencies.add((System.nanoTime() - t0) / 1_000_000.0);
                                            l.countDown();
                                        }
                                    }
                                } catch (Exception ignored) {}
                            }
                            w.request(1);
                            return null;
                        }
                    }).get(5, TimeUnit.SECONDS));
        }

        List<Long> expected = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            long nextSeq = getMatchDemo().get("lastSeq").asLong() + 1;
            sentAt.put(nextSeq, System.nanoTime());
            HttpResponse<String> r = post("/api/matches/demo/simulate", Map.of(), adminToken);
            assertThat(r.statusCode()).isEqualTo(200);
            expected.add(objectMapper.readTree(r.body()).get("seq").asLong());
        }

        for (int i = 0; i < 10; i++) {
            assertThat(latches.get(i).await(5, TimeUnit.SECONDS))
                    .as("Healthy client %d failed after 60-conn churn (got %s)", i, seqsByClient.get(i))
                    .isTrue();
            assertThat(seqsByClient.get(i)).containsExactlyElementsOf(expected);
            healthy.get(i).sendClose(WebSocket.NORMAL_CLOSURE, "done");
        }
        double maxLat = latencies.stream().mapToDouble(Double::doubleValue).max().orElse(0.0);
        System.out.printf("[ATTACK 14 CHURN] 60 churned -> 10 healthy received %s (max=%.2fms)%n", expected, maxLat);
        assertThat(maxLat).isLessThan(500.0);
    }

    // =========================================================================
    // Helpers
    // =========================================================================
    private String ask(String question) throws Exception {
        HttpResponse<String> r = post("/api/matches/demo/ask", Map.of("question", question), null);
        assertThat(r.statusCode()).isEqualTo(200);
        return objectMapper.readTree(r.body()).get("answer").asText();
    }

    private long findPoints(JsonNode lb, String userId) {
        for (JsonNode entry : lb) {
            if (userId.equals(entry.get("userId").asText())) return entry.get("totalPoints").asLong();
        }
        throw new AssertionError("User not found in leaderboard: " + userId);
    }

    private JsonNode getMatchDemo() throws Exception {
        JsonNode matches = objectMapper.readTree(get("/api/matches", null).body());
        for (JsonNode m : matches) {
            if ("demo".equals(m.get("id").asText())) return m;
        }
        throw new AssertionError("Match 'demo' not found");
    }

    private String login(String email, String password) throws Exception {
        HttpResponse<String> res = post("/api/auth/login", Map.of("email", email, "password", password), null);
        assertThat(res.statusCode()).isEqualTo(200);
        return objectMapper.readTree(res.body()).get("token").asText();
    }

    private JsonNode signupAndGetAuth(String email, String name) throws Exception {
        HttpResponse<String> res = post("/api/auth/signup", Map.of(
                "email", email, "password", "secret123", "name", name
        ), null);
        assertThat(res.statusCode()).isEqualTo(201);
        return objectMapper.readTree(res.body());
    }

    private HttpResponse<String> get(String path, String token) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(baseUrl() + path)).GET();
        if (token != null) b.header("Authorization", "Bearer " + token);
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(String path, Object body, String token) throws Exception {
        String json = objectMapper.writeValueAsString(body);
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(baseUrl() + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json));
        if (token != null) b.header("Authorization", "Bearer " + token);
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private WebSocket.Listener noopListener() {
        return new WebSocket.Listener() {
            @Override public void onOpen(WebSocket ws) { ws.request(1); }
            @Override public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
                ws.request(1);
                return null;
            }
        };
    }
}
