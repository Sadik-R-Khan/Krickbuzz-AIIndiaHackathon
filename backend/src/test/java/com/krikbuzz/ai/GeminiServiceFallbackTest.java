package com.krikbuzz.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.ai.dto.AskResponse;
import com.krikbuzz.ai.dto.ModerationResult;
import com.krikbuzz.config.AppProperties;
import com.krikbuzz.match.Ball;
import com.krikbuzz.match.BallRepository;
import com.krikbuzz.match.ExtraType;
import com.krikbuzz.match.Match;
import com.krikbuzz.match.MatchRepository;
import com.krikbuzz.match.MatchService;
import com.krikbuzz.match.MatchStatus;
import com.krikbuzz.match.dto.MatchSummaryResponse;
import com.krikbuzz.ws.MatchHub;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.io.OutputStream;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pure unit tests verifying the Gemini -> Gemma 4 -> local fallback cascade
 * for Ask AI, Innings Highlights, and Chat Moderation (Mockito-free for JDK 25).
 */
class GeminiServiceFallbackTest {

    private static final String PRIMARY_MODEL = "gemini-3.5-flash-lite";
    private static final String FALLBACK_MODEL = "gemma-4-26b-a4b-it";

    @Test
    void askFallsBackToGemma4On429SkipsCooldownPrimaryAndFallsToTier3WhenBothFail() throws Exception {
        AtomicInteger primaryCalls = new AtomicInteger();
        AtomicInteger gemmaCalls = new AtomicInteger();
        AtomicInteger primaryStatus = new AtomicInteger(429);
        AtomicInteger gemmaStatus = new AtomicInteger(200);
        StringBuilder lastGemmaBody = new StringBuilder();

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1beta/models/", ex -> {
            String path = ex.getRequestURI().getPath();
            String reqBody = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if (path.contains(PRIMARY_MODEL)) {
                primaryCalls.incrementAndGet();
                ex.sendResponseHeaders(primaryStatus.get(), -1);
                ex.close();
                return;
            }
            if (path.contains(FALLBACK_MODEL)) {
                gemmaCalls.incrementAndGet();
                lastGemmaBody.setLength(0);
                lastGemmaBody.append(reqBody);
                if (gemmaStatus.get() == 200) {
                    writeJson(ex, """
                            {"candidates":[{"content":{"parts":[{"text":"R. Sharma is the top scorer with 10 runs off 2 balls."}]}}]}
                            """);
                } else {
                    ex.sendResponseHeaders(gemmaStatus.get(), -1);
                    ex.close();
                }
                return;
            }
            ex.sendResponseHeaders(404, -1);
            ex.close();
        });
        server.start();

        try {
            GeminiService service = buildService(server, "fake-key");

            // 1. Primary returns 429 -> opens cooldown -> Tier 2 Gemma 4 serves grounded answer
            AskResponse first = service.askQuestion("demo", "Who is the top scorer right now?");
            assertThat(first.answer()).isEqualTo("R. Sharma is the top scorer with 10 runs off 2 balls.");
            assertThat(primaryCalls.get()).isEqualTo(1);
            assertThat(gemmaCalls.get()).isEqualTo(1);
            assertThat(lastGemmaBody.toString())
                    .contains("\"temperature\":0.0")
                    .contains("\"maxOutputTokens\":300")
                    .contains("\"thinkingConfig\":{\"thinkingLevel\":\"MINIMAL\"}")
                    .contains("MATCH_STATS_SNAPSHOT_JSON:")
                    .contains("I do not have that information in the current match data.")
                    .contains("future winners, external trivia")
                    .doesNotContain("systemInstruction")
                    .doesNotContain("responseMimeType");

            // 2. While primary is in 60s cooldown, ask skips primary completely and goes straight to Gemma 4
            AskResponse second = service.askQuestion("demo", "How many runs has R. Sharma scored?");
            assertThat(second.answer()).isEqualTo("R. Sharma is the top scorer with 10 runs off 2 balls.");
            assertThat(primaryCalls.get()).isEqualTo(1);
            assertThat(gemmaCalls.get()).isEqualTo(2);

            // 3. When Gemma 4 also fails (503), Tier 3 deterministic AskGrounding answers accurately
            gemmaStatus.set(503);
            AskResponse tier3Top = service.askQuestion("demo", "Who is the top scorer?");
            assertThat(tier3Top.answer()).contains("R. Sharma").contains("10");

            AskResponse tier3Weather = service.askQuestion("demo", "What is the weather in Mumbai tomorrow?");
            assertThat(tier3Weather.answer()).containsIgnoringCase("do not have information");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void summaryFallsBackToGemma4WhenPrimaryReturnsUnparseableJsonAndStripsCodeFences() throws Exception {
        AtomicInteger primaryCalls = new AtomicInteger();
        AtomicInteger gemmaCalls = new AtomicInteger();
        AtomicInteger gemmaStatus = new AtomicInteger(200);

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1beta/models/", ex -> {
            String path = ex.getRequestURI().getPath();
            ex.getRequestBody().readAllBytes();
            if (path.contains(PRIMARY_MODEL)) {
                primaryCalls.incrementAndGet();
                writeJson(ex, """
                        {"candidates":[{"content":{"parts":[{"text":"Not a JSON array at all"}]}}]}
                        """);
                return;
            }
            if (path.contains(FALLBACK_MODEL)) {
                gemmaCalls.incrementAndGet();
                if (gemmaStatus.get() == 200) {
                    writeJson(ex, """
                            {"candidates":[{"content":{"parts":[{"text":"```json\\n[\\"IND 10/0 after 0.2 overs.\\",\\"R. Sharma on 10 runs off 2 balls.\\",\\"Strong start with a four and six.\\"]\\n```"}]}}]}
                            """);
                } else {
                    ex.sendResponseHeaders(gemmaStatus.get(), -1);
                    ex.close();
                }
                return;
            }
            ex.sendResponseHeaders(404, -1);
            ex.close();
        });
        server.start();

        try {
            GeminiService service = buildService(server, "fake-key");

            MatchSummaryResponse res = service.getInningsSummary("demo", "en");
            assertThat(primaryCalls.get()).isEqualTo(1);
            assertThat(gemmaCalls.get()).isEqualTo(1);
            assertThat(res.bullets()).containsExactly(
                    "IND 10/0 after 0.2 overs.",
                    "R. Sharma on 10 runs off 2 balls.",
                    "Strong start with a four and six."
            );

            // Both fail (Hinglish misses EN cache) -> Tier 3 deterministic Hinglish highlights
            gemmaStatus.set(503);
            MatchSummaryResponse tier3 = service.getInningsSummary("demo", "hinglish");
            assertThat(tier3.bullets()).hasSize(3);
            assertThat(tier3.bullets().get(0)).contains("IND").contains("10/0");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void moderationFallsBackToGemma4StripsFencesAndAllowsWhenBothFail() throws Exception {
        AtomicInteger gemmaCalls = new AtomicInteger();
        AtomicInteger gemmaStatus = new AtomicInteger(200);

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1beta/models/", ex -> {
            String path = ex.getRequestURI().getPath();
            ex.getRequestBody().readAllBytes();
            if (path.contains(PRIMARY_MODEL)) {
                ex.sendResponseHeaders(503, -1);
                ex.close();
                return;
            }
            if (path.contains(FALLBACK_MODEL)) {
                gemmaCalls.incrementAndGet();
                if (gemmaStatus.get() == 200) {
                    writeJson(ex, """
                            {"candidates":[{"content":{"parts":[{"text":"```text\\nREJECT: abusive language\\n```"}]}}]}
                            """);
                } else {
                    ex.sendResponseHeaders(gemmaStatus.get(), -1);
                    ex.close();
                }
                return;
            }
            ex.sendResponseHeaders(404, -1);
            ex.close();
        });
        server.start();

        try {
            GeminiService service = buildService(server, "fake-key");

            ModerationResult rejected = service.moderateMessage("hostile message");
            assertThat(gemmaCalls.get()).isEqualTo(1);
            assertThat(rejected.allowed()).isFalse();
            assertThat(rejected.reason()).isEqualTo("abusive language");

            // Both fail -> Tier 3 local allow
            gemmaStatus.set(500);
            ModerationResult allowed = service.moderateMessage("clean message");
            assertThat(allowed.allowed()).isTrue();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void sanitizesAskHistoryAndPassesFollowUpContextToBothModels() throws Exception {
        String longText = "x".repeat(400);
        List<com.krikbuzz.ai.dto.AskHistoryTurn> raw = new java.util.ArrayList<>();
        raw.add(null);
        raw.add(new com.krikbuzz.ai.dto.AskHistoryTurn("user", "   "));
        for (int i = 0; i < 8; i++) {
            raw.add(new com.krikbuzz.ai.dto.AskHistoryTurn(i % 2 == 0 ? "USER" : "assistant", "turn-" + i + " " + longText));
        }

        List<com.krikbuzz.ai.dto.AskHistoryTurn> sanitized = GeminiService.sanitizeHistory(raw);
        assertThat(sanitized).hasSize(6);
        assertThat(sanitized.get(0).text()).startsWith("turn-2").hasSize(280);
        assertThat(sanitized.get(5).text()).startsWith("turn-7").hasSize(280);
        assertThat(sanitized.get(0).role()).isEqualTo("user");
        assertThat(sanitized.get(1).role()).isEqualTo("assistant");

        StringBuilder capturedPrompt = new StringBuilder();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1beta/models/", ex -> {
            capturedPrompt.setLength(0);
            capturedPrompt.append(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            if (ex.getRequestURI().getPath().contains(PRIMARY_MODEL)) {
                ex.sendResponseHeaders(429, -1);
                ex.close();
                return;
            }
            writeJson(ex, """
                    {"candidates":[{"content":{"parts":[{"text":"Yes, R. Sharma's strike rate of 500.0 is well above team scoring pace."}]}}]}
                    """);
        });
        server.start();
        try {
            GeminiService service = buildService(server, "fake-key");
            List<com.krikbuzz.ai.dto.AskHistoryTurn> history = List.of(
                    new com.krikbuzz.ai.dto.AskHistoryTurn("user", "How is R. Sharma performing?"),
                    new com.krikbuzz.ai.dto.AskHistoryTurn("assistant", "R. Sharma has 10 runs off 2 balls (SR 500.0).")
            );
            AskResponse res = service.askQuestion("demo", "is it good?", history);
            assertThat(res.answer()).contains("R. Sharma").contains("500.0");
            assertThat(capturedPrompt.toString())
                    .contains("RECENT_CONVERSATION_HISTORY:")
                    .contains("USER: How is R. Sharma performing?")
                    .contains("ASSISTANT: R. Sharma has 10 runs off 2 balls (SR 500.0).")
                    .contains("NEVER reply with \\\"Hello!");
        } finally {
            server.stop(0);
        }
    }

    private static void writeJson(com.sun.net.httpserver.HttpExchange ex, String json) throws java.io.IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(200, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
        ex.close();
    }

    private static GeminiService buildService(HttpServer server, String apiKey) {
        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        ObjectMapper mapper = new ObjectMapper();
        AppProperties props = new AppProperties(
                null, null, null, null, null, null,
                new AppProperties.Ws(2000, 65536, 100),
                new AppProperties.Gemini(apiKey, baseUrl, PRIMARY_MODEL, 2000, 3000)
        );
        RestClient client = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(new JdkClientHttpRequestFactory(
                        HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build()))
                .build();

        Match match = new Match("demo", "IND vs AUS", "IND", "AUS", "Wankhede Stadium", 20, MatchStatus.LIVE, Instant.now());
        List<Ball> balls = List.of(
                new Ball(UUID.randomUUID(), "demo", 1, 1L, 1, 1, 1,
                        "R. Sharma", "Y. Jaiswal", "M. Starc", 4, 0, ExtraType.NONE,
                        true, false, null, null, null, "0.1 Four!", Instant.now()),
                new Ball(UUID.randomUUID(), "demo", 1, 2L, 1, 1, 2,
                        "R. Sharma", "Y. Jaiswal", "M. Starc", 6, 0, ExtraType.NONE,
                        true, false, null, null, null, "0.2 Six!", Instant.now())
        );

        MatchRepository matchRepo = (MatchRepository) Proxy.newProxyInstance(
                MatchRepository.class.getClassLoader(),
                new Class<?>[]{MatchRepository.class},
                (p, m, a) -> "findById".equals(m.getName()) && "demo".equals(a[0])
                        ? Optional.of(match) : Optional.empty()
        );
        BallRepository ballRepo = (BallRepository) Proxy.newProxyInstance(
                BallRepository.class.getClassLoader(),
                new Class<?>[]{BallRepository.class},
                (p, m, a) -> m.getName().startsWith("findByMatchId") ? balls : List.of()
        );

        Map<String, String> cache = new ConcurrentHashMap<>();
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = (ValueOperations<String, String>) Proxy.newProxyInstance(
                ValueOperations.class.getClassLoader(),
                new Class<?>[]{ValueOperations.class},
                (p, m, a) -> {
                    if ("get".equals(m.getName())) return cache.get(String.valueOf(a[0]));
                    if ("set".equals(m.getName()) && a.length >= 2) cache.put(String.valueOf(a[0]), String.valueOf(a[1]));
                    return null;
                }
        );
        StringRedisTemplate redis = new StringRedisTemplate() {
            @Override public ValueOperations<String, String> opsForValue() { return valueOps; }
        };

        return new GeminiService(
                client, mapper, props,
                new MatchService(matchRepo, ballRepo, e -> {}),
                new MatchHub(mapper, props),
                redis, FALLBACK_MODEL
        );
    }
}
