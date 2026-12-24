package com.krikbuzz;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.chat.ChatMessageRepository;
import com.krikbuzz.match.ExtraType;
import com.krikbuzz.match.MatchService;
import com.krikbuzz.match.dto.RecordBallRequest;
import com.krikbuzz.match.dto.ScorecardDto;
import org.junit.jupiter.api.BeforeEach;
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
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("integration")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class ContractIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private MatchService matchService;

    @Autowired
    private ChatMessageRepository chatMessageRepository;

    private HttpClient http;

    @BeforeEach
    void setUp() {
        http = HttpClient.newHttpClient();
    }

    private String baseUrl() {
        return "http://localhost:" + port;
    }

    @Test
    void healthEndpointReturnsOk() throws Exception {
        HttpResponse<String> res = get("/api/health", null);
        assertThat(res.statusCode()).isEqualTo(200);
        JsonNode json = objectMapper.readTree(res.body());
        assertThat(json.get("status").asText()).isEqualTo("ok");
    }

    @Test
    void signupForcesFanRoleRejectsDuplicateAndLoginReturnsJwt() throws Exception {
        String email = "fan-" + UUID.randomUUID() + "@test.live";

        // Attempt to spoof role="admin" during signup -> must be ignored and forced to "fan"
        HttpResponse<String> signupRes = post("/api/auth/signup", Map.of(
                "email", email,
                "password", "secret123",
                "name", "Test Fan",
                "role", "admin"
        ), null);
        assertThat(signupRes.statusCode()).isEqualTo(201);
        JsonNode signupJson = objectMapper.readTree(signupRes.body());
        assertThat(signupJson.get("token").asText()).isNotBlank();
        assertThat(signupJson.get("user").get("role").asText()).isEqualTo("fan");
        assertThat(signupJson.get("user").get("email").asText()).isEqualTo(email);

        // Duplicate email -> 409 Conflict
        HttpResponse<String> dupRes = post("/api/auth/signup", Map.of(
                "email", email,
                "password", "secret123",
                "name", "Dup Fan"
        ), null);
        assertThat(dupRes.statusCode()).isEqualTo(409);

        // Invalid login -> 401
        HttpResponse<String> badLogin = post("/api/auth/login", Map.of(
                "email", email,
                "password", "wrongpass"
        ), null);
        assertThat(badLogin.statusCode()).isEqualTo(401);

        // Valid login -> 200 with JWT
        HttpResponse<String> loginRes = post("/api/auth/login", Map.of(
                "email", email,
                "password", "secret123"
        ), null);
        assertThat(loginRes.statusCode()).isEqualTo(200);
        JsonNode loginJson = objectMapper.readTree(loginRes.body());
        assertThat(loginJson.get("token").asText()).isNotBlank();
        assertThat(loginJson.get("user").get("role").asText()).isEqualTo("fan");
    }

    @Test
    void rbacOnSimulateEndpoint() throws Exception {
        // Unauthenticated -> 401
        assertThat(post("/api/matches/demo/simulate", Map.of(), null).statusCode()).isEqualTo(401);

        // Fan -> 403
        String fanToken = login("fan@krikbuzz.live", "fan123");
        assertThat(post("/api/matches/demo/simulate", Map.of(), fanToken).statusCode()).isEqualTo(403);

        // Admin -> 200 and strictly increments seq
        String adminToken = login("admin@krikbuzz.live", "admin123");
        long beforeSeq = matchService.findMatch("demo").getLastSeq();
        HttpResponse<String> simRes = post("/api/matches/demo/simulate", Map.of(), adminToken);
        assertThat(simRes.statusCode()).isEqualTo(200);
        JsonNode ballJson = objectMapper.readTree(simRes.body());
        assertThat(ballJson.get("seq").asLong()).isGreaterThan(beforeSeq);
        assertThat(ballJson.get("matchId").asText()).isEqualTo("demo");
    }

    @Test
    void matchesIncludesDemoAndBallsSinceFiltersStrictly() throws Exception {
        HttpResponse<String> matchesRes = get("/api/matches", null);
        assertThat(matchesRes.statusCode()).isEqualTo(200);
        JsonNode matches = objectMapper.readTree(matchesRes.body());
        assertThat(matches.isArray()).isTrue();
        boolean hasDemo = false;
        for (JsonNode m : matches) {
            if ("demo".equals(m.get("id").asText())) {
                hasDemo = true;
                assertThat(m.has("scorecard")).isTrue();
                assertThat(m.get("scorecard").has("runs")).isTrue();
                assertThat(m.get("scorecard").has("wickets")).isTrue();
                assertThat(m.get("scorecard").has("overs")).isTrue();
                assertThat(m.get("scorecard").has("runRate")).isTrue();
            }
        }
        assertThat(hasDemo).isTrue();

        long lastSeq = matchService.findMatch("demo").getLastSeq();
        long since = Math.max(0L, lastSeq - 2);
        HttpResponse<String> ballsRes = get("/api/matches/demo/balls?since=" + since, null);
        assertThat(ballsRes.statusCode()).isEqualTo(200);
        JsonNode ballsRoot = objectMapper.readTree(ballsRes.body());
        assertThat(ballsRoot.has("balls")).isTrue();
        assertThat(ballsRoot.has("content")).isFalse();
        JsonNode ballArr = ballsRoot.get("balls");
        assertThat(ballArr.size()).isEqualTo((int) (lastSeq - since));
        for (int i = 0; i < ballArr.size(); i++) {
            JsonNode b = ballArr.get(i);
            assertThat(b.get("seq").asLong()).isEqualTo(since + 1 + i);
            assertThat(b.has("innings")).isTrue();
            assertThat(b.has("over")).isTrue();
            assertThat(b.has("ballInOver")).isTrue();
            assertThat(b.has("isLegal")).isTrue();
            assertThat(b.has("isWicket")).isTrue();
        }
    }

    @Test
    void predictionsLockValidateDeduplicateAndScoreAccurately() throws Exception {
        String emailExact = "pred-exact-" + UUID.randomUUID() + "@test.live";
        String emailAdj = "pred-adj-" + UUID.randomUUID() + "@test.live";
        String emailMiss = "pred-miss-" + UUID.randomUUID() + "@test.live";
        JsonNode exactAuth = signupAndGetAuth(emailExact, "Exact Fan");
        JsonNode adjAuth = signupAndGetAuth(emailAdj, "Adj Fan");
        JsonNode missAuth = signupAndGetAuth(emailMiss, "Miss Fan");
        String tokExact = exactAuth.get("token").asText();
        String tokAdj = adjAuth.get("token").asText();
        String tokMiss = missAuth.get("token").asText();
        String idExact = exactAuth.get("user").get("id").asText();
        String idAdj = adjAuth.get("user").get("id").asText();
        String idMiss = missAuth.get("user").get("id").asText();

        ScorecardDto card = matchService.getScorecard("demo");
        int innings = card.currentInnings();
        int gameNumber = matchService.findMatch("demo").getGameNumber();
        int legalBalls = card.innings().get(card.innings().size() - 1).legalBalls();
        int currentOver = (legalBalls / 6) + 1;
        int nextOpenOver = currentOver;
        while (matchService.hasBallInOver("demo", gameNumber, innings, nextOpenOver)) {
            nextOpenOver++;
        }

        // Invalid bucket -> 400
        HttpResponse<String> invalidBucket = post("/api/matches/demo/predictions", Map.of(
                "innings", innings, "over", nextOpenOver, "bucket", "99+"
        ), tokExact);
        assertThat(invalidBucket.statusCode()).isEqualTo(400);

        // Already started over (over 1 is seeded) -> 409
        HttpResponse<String> startedOver = post("/api/matches/demo/predictions", Map.of(
                "innings", 1, "over", 1, "bucket", "0-5"
        ), tokExact);
        assertThat(startedOver.statusCode()).isEqualTo(409);

        // Valid predictions on nextOpenOver
        assertThat(post("/api/matches/demo/predictions", Map.of(
                "innings", innings, "over", nextOpenOver, "bucket", "0-5"
        ), tokExact).statusCode()).isEqualTo(201);

        // Duplicate same over -> 409
        assertThat(post("/api/matches/demo/predictions", Map.of(
                "innings", innings, "over", nextOpenOver, "bucket", "6-10"
        ), tokExact).statusCode()).isEqualTo(409);

        assertThat(post("/api/matches/demo/predictions", Map.of(
                "innings", innings, "over", nextOpenOver, "bucket", "6-10"
        ), tokAdj).statusCode()).isEqualTo(201);

        assertThat(post("/api/matches/demo/predictions", Map.of(
                "innings", innings, "over", nextOpenOver, "bucket", "11+"
        ), tokMiss).statusCode()).isEqualTo(201);

        // Complete any preceding overs until nextOpenOver is reached (using distinct un-dismissed test names & rotating bowlers)
        int targetLegalBefore = (nextOpenOver - 1) * 6;
        int fillIdx = 0;
        while (legalBalls < targetLegalBefore) {
            String bowlerName = "T. FillBowler" + (legalBalls / 6);
            matchService.recordBall("demo", new RecordBallRequest(
                    "T. FillA" + fillIdx, "T. FillB" + fillIdx, bowlerName, 0, 0, ExtraType.NONE, false, null, null, null
            ));
            legalBalls++;
        }

        // Bowl 6 legal balls in nextOpenOver summing to 3 runs: 1+0+1+0+1+0 = 3 -> bucket "0-5"
        int[] runsPattern = {1, 0, 1, 0, 1, 0};
        String targetBowler = "T. TargetBowler" + nextOpenOver;
        for (int r : runsPattern) {
            matchService.recordBall("demo", new RecordBallRequest(
                    "T. TargetA" + nextOpenOver, "T. TargetB" + nextOpenOver, targetBowler, r, 0, ExtraType.NONE, false, null, null, null
            ));
        }

        HttpResponse<String> lbRes = get("/api/matches/demo/leaderboard", null);
        assertThat(lbRes.statusCode()).isEqualTo(200);
        JsonNode lb = objectMapper.readTree(lbRes.body());
        assertThat(lb.size()).isGreaterThanOrEqualTo(3);

        assertThat(findPointsByUserId(lb, idExact)).isEqualTo(10);
        assertThat(findPointsByUserId(lb, idAdj)).isEqualTo(3);
        assertThat(findPointsByUserId(lb, idMiss)).isEqualTo(0);
    }

    @Test
    void chatRateLimitReturns429AndModerationReturns422WithoutSaving() throws Exception {
        String email = "chat-" + UUID.randomUUID() + "@test.live";
        String token = signupAndGetToken(email, "Chat Fan");

        long countBefore = chatMessageRepository.countByMatchId("demo");
        CopyOnWriteArrayList<String> wsChatFrames = new CopyOnWriteArrayList<>();
        StringBuilder partial = new StringBuilder();
        WebSocket wsListener = http.newWebSocketBuilder()
                .buildAsync(URI.create("ws://localhost:" + port + "/ws?matchId=demo&since=999999"), new WebSocket.Listener() {
                    @Override public void onOpen(WebSocket ws) { ws.request(1); }
                    @Override public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
                        partial.append(data);
                        if (last) {
                            String msg = partial.toString();
                            partial.setLength(0);
                            if (msg.contains("\"type\":\"chat\"")) {
                                wsChatFrames.add(msg);
                            }
                        }
                        ws.request(1);
                        return null;
                    }
                }).get(5, TimeUnit.SECONDS);

        // Abusive message -> 422, NOT stored in DB, and NOT broadcast over WebSocket
        HttpResponse<String> abusive = post("/api/matches/demo/chat", Map.of(
                "text", "You are such an idiot moron"
        ), token);
        assertThat(abusive.statusCode()).isEqualTo(422);
        Thread.sleep(200);
        assertThat(chatMessageRepository.countByMatchId("demo")).isEqualTo(countBefore);
        assertThat(wsChatFrames).isEmpty();
        wsListener.sendClose(WebSocket.NORMAL_CLOSURE, "done");

        // 5 clean messages rapidly -> all 201 Created; 6th within 10s -> 429 Too Many Requests
        for (int i = 0; i < 5; i++) {
            HttpResponse<String> ok = post("/api/matches/demo/chat", Map.of(
                    "text", "Nice shot number " + i + "!"
            ), token);
            assertThat(ok.statusCode()).isEqualTo(201);
        }
        HttpResponse<String> limited = post("/api/matches/demo/chat", Map.of(
                "text", "One message too many!"
        ), token);
        assertThat(limited.statusCode()).isEqualTo(429);
    }

    @Test
    void askAnswersExactTopScorerAndRefusesWeatherQuestion() throws Exception {
        HttpResponse<String> scorerRes = post("/api/matches/demo/ask", Map.of(
                "question", "Who is the top scorer?"
        ), null);
        assertThat(scorerRes.statusCode()).isEqualTo(200);
        String scorerAns = objectMapper.readTree(scorerRes.body()).get("answer").asText();
        assertThat(scorerAns).isNotBlank();

        var snap = matchService.getStatsSnapshot("demo");
        var active = snap.innings().get(snap.innings().size() - 1);
        var topBatter = active.batters().stream()
                .max(java.util.Comparator.comparingInt(b -> b.runs()))
                .orElseThrow();
        assertThat(scorerAns).contains(topBatter.name()).contains(String.valueOf(topBatter.runs()));

        HttpResponse<String> weatherRes = post("/api/matches/demo/ask", Map.of(
                "question", "What is the weather in Mumbai?"
        ), null);
        assertThat(weatherRes.statusCode()).isEqualTo(200);
        String weatherAns = objectMapper.readTree(weatherRes.body()).get("answer").asText();
        assertThat(weatherAns).containsIgnoringCase("do not have information");
    }

    private long findPointsByUserId(JsonNode lb, String userId) {
        for (JsonNode entry : lb) {
            if (userId.equals(entry.get("userId").asText())) {
                return entry.get("totalPoints").asLong();
            }
        }
        throw new AssertionError("User not found in leaderboard: " + userId);
    }

    private String login(String email, String password) throws Exception {
        HttpResponse<String> res = post("/api/auth/login", Map.of("email", email, "password", password), null);
        assertThat(res.statusCode()).isEqualTo(200);
        return objectMapper.readTree(res.body()).get("token").asText();
    }

    private String signupAndGetToken(String email, String name) throws Exception {
        return signupAndGetAuth(email, name).get("token").asText();
    }

    private JsonNode signupAndGetAuth(String email, String name) throws Exception {
        HttpResponse<String> res = post("/api/auth/signup", Map.of(
                "email", email, "password", "secret123", "name", name
        ), null);
        assertThat(res.statusCode()).isIn(200, 201);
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
}
