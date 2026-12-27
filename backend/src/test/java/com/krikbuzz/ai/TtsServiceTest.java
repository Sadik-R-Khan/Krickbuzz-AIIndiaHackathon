package com.krikbuzz.ai;

import com.krikbuzz.common.ApiException;
import com.krikbuzz.config.AppProperties;
import com.krikbuzz.match.Ball;
import com.krikbuzz.match.BallRepository;
import com.krikbuzz.match.ExtraType;
import com.krikbuzz.match.MatchRepository;
import com.krikbuzz.match.MatchService;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.io.OutputStream;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Pure unit tests for {@link TtsService} (Mockito-free for JDK 25 compatibility).
 */
class TtsServiceTest {

    @Test
    void stripsLeadingOverPrefixCleanly() {
        assertThat(TtsService.stripOverPrefix("15.4 SIX! R. Sharma launches it!"))
                .isEqualTo("SIX! R. Sharma launches it!");
        assertThat(TtsService.stripOverPrefix("0.1 Dot ball."))
                .isEqualTo("Dot ball.");
        assertThat(TtsService.stripOverPrefix("  No prefix here  "))
                .isEqualTo("No prefix here");
        assertThat(TtsService.stripOverPrefix(null)).isEmpty();
    }

    @Test
    void riffGuardPassesValidWavVerbatimAndWrapsRawPcm() {
        byte[] rawPcm = new byte[]{1, 2, 3, 4, 5, 6, 7, 8};
        byte[] wrapped = TtsService.ensureWavHeader(rawPcm);

        assertThat(wrapped).hasSize(44 + rawPcm.length);
        assertThat(TtsService.isRiffWav(wrapped)).isTrue();
        ByteBuffer bb = ByteBuffer.wrap(wrapped).order(ByteOrder.LITTLE_ENDIAN);
        assertThat(new String(wrapped, 0, 4, StandardCharsets.US_ASCII)).isEqualTo("RIFF");
        assertThat(bb.getInt(4)).isEqualTo(36 + rawPcm.length);
        assertThat(new String(wrapped, 8, 4, StandardCharsets.US_ASCII)).isEqualTo("WAVE");
        assertThat(bb.getShort(22)).isEqualTo((short) 1);      // mono
        assertThat(bb.getInt(24)).isEqualTo(24_000);           // 24 kHz
        assertThat(bb.getShort(34)).isEqualTo((short) 16);     // 16-bit PCM
        assertThat(new String(wrapped, 36, 4, StandardCharsets.US_ASCII)).isEqualTo("data");
        assertThat(bb.getInt(40)).isEqualTo(rawPcm.length);

        // Passing an already-RIFF WAV must return the exact same array reference without double-wrapping
        byte[] secondPass = TtsService.ensureWavHeader(wrapped);
        assertThat(secondPass).isSameAs(wrapped);
        assertThat(secondPass).hasSize(44 + rawPcm.length);
    }

    @Test
    void returnsEmptyGracefullyWhenGeminiApiKeyIsBlank() {
        Map<String, String> cache = new ConcurrentHashMap<>();
        Ball ball = sampleBall(12L, 6, "1.6 SIX! Boom!", "1.6 DHAMAKEDAR CHHAKKA!");
        TtsService tts = buildService("", "http://127.0.0.1:1", cache, ball);

        assertThat(tts.getBallAudio("demo", 12L, "en")).isEmpty();
        assertThat(tts.getBallAudio("demo", 12L, "hinglish")).isEmpty();
        assertThat(cache).isEmpty();
    }

    @Test
    void throws404ForUnknownBallSeq() {
        TtsService tts = buildService("", "http://127.0.0.1:1", new ConcurrentHashMap<>(), null);

        assertThatThrownBy(() -> tts.getBallAudio("demo", 999L, "en"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    void servesCachedWavFromRedisWithoutCallingUpstream() throws Exception {
        AtomicInteger upstreamCalls = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1beta/interactions", ex -> {
            upstreamCalls.incrementAndGet();
            ex.sendResponseHeaders(500, -1);
            ex.close();
        });
        server.start();
        try {
            byte[] cachedWav = TtsService.ensureWavHeader(new byte[]{10, 20, 30, 40});
            Map<String, String> cache = new ConcurrentHashMap<>();
            cache.put(TtsService.buildCacheKey("demo", 5L, "en", "Fenrir"),
                    Base64.getEncoder().encodeToString(cachedWav));

            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            TtsService tts = buildService("test-key", baseUrl, cache, sampleBall(5L, 4, "0.5 FOUR!", "0.5 CHAUKA!"));

            Optional<byte[]> result = tts.getBallAudio("demo", 5L, "en");
            assertThat(result).isPresent();
            assertThat(result.get()).isEqualTo(cachedWav);
            assertThat(upstreamCalls.get()).isZero();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void callsInteractionsApiPreservesRiffAndDegradesToEmptyOnUpstreamError() throws Exception {
        byte[] expectedWav = TtsService.ensureWavHeader(new byte[]{11, 22, 33, 44, 55, 66});
        String b64 = Base64.getEncoder().encodeToString(expectedWav);
        AtomicInteger mode = new AtomicInteger(0); // 0=200 OK RIFF, 1=429 rate limit
        StringBuilder capturedBody = new StringBuilder();
        StringBuilder capturedKeyHeader = new StringBuilder();

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1beta/interactions", ex -> {
            capturedKeyHeader.setLength(0);
            capturedKeyHeader.append(ex.getRequestHeaders().getFirst("x-goog-api-key"));
            capturedBody.setLength(0);
            capturedBody.append(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            if (mode.get() == 0) {
                String json = """
                        {"outputs":[{"type":"audio","mime_type":"audio/wav","data":"%s"}]}
                        """.formatted(b64);
                byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().add("Content-Type", "application/json");
                ex.sendResponseHeaders(200, bytes.length);
                try (OutputStream os = ex.getResponseBody()) {
                    os.write(bytes);
                }
            } else {
                ex.sendResponseHeaders(429, -1);
            }
            ex.close();
        });
        server.start();

        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            Map<String, String> cache = new ConcurrentHashMap<>();
            Ball wicketBall = new Ball(
                    UUID.randomUUID(), "demo", 1, 7L, 1, 2, 1,
                    "V. Kohli", "R. Sharma", "M. Starc", 0, 0, ExtraType.NONE,
                    true, true, com.krikbuzz.match.WicketType.BOWLED, "V. Kohli", null,
                    "1.1 WICKET! Clean bowled!", Instant.now()
            );
            wicketBall.setCommentaryHinglish("1.1 ARRE WICKET! Clean bowled!");

            TtsService tts = buildService("fake-gemini-key", baseUrl, cache, wicketBall);

            // 1. 200 OK with RIFF WAV passes through without double-wrapping
            Optional<byte[]> result = tts.getBallAudio("demo", 7L, "hinglish");
            assertThat(result).isPresent();
            assertThat(result.get()).isEqualTo(expectedWav);
            assertThat(capturedKeyHeader.toString()).isEqualTo("fake-gemini-key");
            assertThat(capturedBody.toString()).contains("gemini-3.8-flash-tts");
            assertThat(capturedBody.toString()).contains("\"response_format\":{\"type\":\"audio\"}");
            assertThat(capturedBody.toString()).contains("Fenrir");
            assertThat(capturedBody.toString()).contains("shocked, high energy, speaking rapidly");
            assertThat(capturedBody.toString()).contains("<gasp> ARRE Wicket!");
            assertThat(capturedBody.toString()).doesNotContain("1.1 ARRE");

            // 2. Upstream 429 degrades cleanly to Optional.empty() (HTTP 204), never throwing
            mode.set(1);
            cache.clear();
            assertThat(tts.getBallAudio("demo", 7L, "en")).isEmpty();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void routineBallOmitsAnnotationsAndExtractsOutputAudioDataFirst() throws Exception {
        byte[] expectedWav = TtsService.ensureWavHeader(new byte[]{5, 4, 3, 2, 1});
        String b64 = Base64.getEncoder().encodeToString(expectedWav);
        StringBuilder capturedBody = new StringBuilder();

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1beta/interactions", ex -> {
            capturedBody.append(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            String json = """
                    {"output_audio":{"mime_type":"audio/wav","data":"%s"}}
                    """.formatted(b64);
            byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(bytes);
            }
            ex.close();
        });
        server.start();

        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            Ball dotBall = sampleBall(3L, 0, "0.3 Dot ball.", "0.3 Dot ball — tight spell.");
            AppProperties props = new AppProperties(
                    null, null, null, null, null, null, null,
                    new AppProperties.Gemini("fake-key", baseUrl, "gemini-3.5-flash-lite", 2000, 3000)
            );
            RestClient client = RestClient.builder()
                    .baseUrl(baseUrl)
                    .requestFactory(new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                            .connectTimeout(Duration.ofSeconds(2)).build()))
                    .build();
            MatchRepository matchRepo = (MatchRepository) Proxy.newProxyInstance(
                    MatchRepository.class.getClassLoader(), new Class<?>[]{MatchRepository.class}, (p, m, a) -> null);
            BallRepository ballRepo = (BallRepository) Proxy.newProxyInstance(
                    BallRepository.class.getClassLoader(), new Class<?>[]{BallRepository.class},
                    (p, m, a) -> "findByMatchIdAndSeq".equals(m.getName()) ? Optional.of(dotBall) : null);
            Map<String, String> cache = new ConcurrentHashMap<>();
            @SuppressWarnings("unchecked")
            ValueOperations<String, String> valueOps = (ValueOperations<String, String>) Proxy.newProxyInstance(
                    ValueOperations.class.getClassLoader(), new Class<?>[]{ValueOperations.class},
                    (p, m, a) -> "get".equals(m.getName()) ? cache.get(String.valueOf(a[0])) : null);
            StringRedisTemplate redis = new StringRedisTemplate() {
                @Override public ValueOperations<String, String> opsForValue() { return valueOps; }
            };

            TtsService tts = new TtsService(
                    client, props, new MatchService(matchRepo, ballRepo, e -> {}),
                    redis, "gemini-3.8-flash-tts", "Fenrir", "Fenrir",
                    roman -> "डॉट बॉल — टाइट स्पेल।"
            );

            Optional<byte[]> res = tts.getBallAudio("demo", 3L, "hinglish");
            assertThat(res).isPresent();
            assertThat(res.get()).isEqualTo(expectedWav);
            assertThat(capturedBody.toString()).doesNotContain("annotations");
            assertThat(capturedBody.toString()).doesNotContain("speech_metadata");
            assertThat(capturedBody.toString()).contains("डॉट बॉल — टाइट स्पेल।");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void appliesExactTurnLevelStylesForFourSixWicketAndReadsCachedDevanagari() throws Exception {
        byte[] expectedWav = TtsService.ensureWavHeader(new byte[]{9, 8, 7, 6});
        String b64 = Base64.getEncoder().encodeToString(expectedWav);
        StringBuilder capturedBody = new StringBuilder();
        AtomicInteger transliterateCalls = new AtomicInteger();

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1beta/interactions", ex -> {
            capturedBody.setLength(0);
            capturedBody.append(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            String json = """
                    {"output_audio":{"mime_type":"audio/wav","data":"%s"}}
                    """.formatted(b64);
            byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(bytes);
            }
            ex.close();
        });
        server.start();

        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            Ball fourBall = sampleBall(10L, 4, "1.4 FOUR!", "1.4 KYA SHOT, FOUR!");
            Ball sixBall = sampleBall(11L, 6, "1.5 SIX!", "1.5 DHAMAKEDAR SIX!");
            Map<String, Ball> balls = Map.of("demo:10", fourBall, "demo:11", sixBall);
            Map<String, String> cache = new ConcurrentHashMap<>();
            // Pre-populate Redis Devanagari cache for seq=11
            cache.put(GeminiService.devanagariCacheKey("demo", 11L), "धमाकेदार six — बाहर भेजा!");

            AppProperties props = new AppProperties(
                    null, null, null, null, null, null, null,
                    new AppProperties.Gemini("fake-key", baseUrl, "gemini-3.5-flash-lite", 2000, 3000)
            );
            RestClient client = RestClient.builder()
                    .baseUrl(baseUrl)
                    .requestFactory(new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                            .connectTimeout(Duration.ofSeconds(2)).build()))
                    .build();
            MatchRepository matchRepo = (MatchRepository) Proxy.newProxyInstance(
                    MatchRepository.class.getClassLoader(), new Class<?>[]{MatchRepository.class}, (p, m, a) -> null);
            BallRepository ballRepo = (BallRepository) Proxy.newProxyInstance(
                    BallRepository.class.getClassLoader(), new Class<?>[]{BallRepository.class},
                    (p, m, a) -> "findByMatchIdAndSeq".equals(m.getName())
                            ? Optional.ofNullable(balls.get(a[0] + ":" + a[1]))
                            : null);
            @SuppressWarnings("unchecked")
            ValueOperations<String, String> valueOps = (ValueOperations<String, String>) Proxy.newProxyInstance(
                    ValueOperations.class.getClassLoader(), new Class<?>[]{ValueOperations.class},
                    (p, m, a) -> {
                        if ("get".equals(m.getName())) return cache.get(String.valueOf(a[0]));
                        if ("set".equals(m.getName()) && a.length >= 2) cache.put(String.valueOf(a[0]), String.valueOf(a[1]));
                        return null;
                    });
            StringRedisTemplate redis = new StringRedisTemplate() {
                @Override public ValueOperations<String, String> opsForValue() { return valueOps; }
            };

            TtsService tts = new TtsService(
                    client, props, new MatchService(matchRepo, ballRepo, e -> {}),
                    redis, "gemini-3.8-flash-tts", "Fenrir", "Fenrir",
                    roman -> {
                        transliterateCalls.incrementAndGet();
                        return "fallback";
                    }
            );

            // FOUR style tweak
            assertThat(tts.getBallAudio("demo", 10L, "en")).isPresent();
            assertThat(capturedBody.toString()).contains("\"style\":\"excited, rising energy\"");
            assertThat(capturedBody.toString()).doesNotContain("<gasp>");

            // SIX style tweak + Redis Devanagari cache HIT (transliterator MUST NOT be called!)
            assertThat(tts.getBallAudio("demo", 11L, "hinglish")).isPresent();
            assertThat(capturedBody.toString()).contains("\"style\":\"high energy, excited, speaking rapidly\"");
            assertThat(capturedBody.toString()).contains("धमाकेदार six — बाहर भेजा!");
            assertThat(transliterateCalls.get()).isZero();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void sarvamPrimaryCascadeFallsBackToGeminiThen204() throws Exception {
        byte[] sarvamWav = TtsService.ensureWavHeader(new byte[]{1, 3, 5, 7});
        byte[] geminiWav = TtsService.ensureWavHeader(new byte[]{2, 4, 6, 8});
        String sarvamB64 = Base64.getEncoder().encodeToString(sarvamWav);
        String geminiB64 = Base64.getEncoder().encodeToString(geminiWav);

        AtomicInteger sarvamStatus = new AtomicInteger(200);
        AtomicInteger geminiStatus = new AtomicInteger(200);
        AtomicInteger geminiCalls = new AtomicInteger();
        StringBuilder sarvamHeader = new StringBuilder();
        StringBuilder sarvamBody = new StringBuilder();

        HttpServer sarvamServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        sarvamServer.createContext("/text-to-speech", ex -> {
            sarvamHeader.setLength(0);
            sarvamHeader.append(ex.getRequestHeaders().getFirst("api-subscription-key"));
            sarvamBody.setLength(0);
            sarvamBody.append(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            if (sarvamStatus.get() == 200) {
                byte[] bytes = ("{\"audios\":[\"" + sarvamB64 + "\"]}").getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().add("Content-Type", "application/json");
                ex.sendResponseHeaders(200, bytes.length);
                try (OutputStream os = ex.getResponseBody()) { os.write(bytes); }
            } else {
                ex.sendResponseHeaders(sarvamStatus.get(), -1);
            }
            ex.close();
        });
        sarvamServer.start();

        HttpServer geminiServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        geminiServer.createContext("/v1beta/interactions", ex -> {
            geminiCalls.incrementAndGet();
            if (geminiStatus.get() == 200) {
                byte[] bytes = ("{\"output_audio\":{\"data\":\"" + geminiB64 + "\"}}").getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().add("Content-Type", "application/json");
                ex.sendResponseHeaders(200, bytes.length);
                try (OutputStream os = ex.getResponseBody()) { os.write(bytes); }
            } else {
                ex.sendResponseHeaders(geminiStatus.get(), -1);
            }
            ex.close();
        });
        geminiServer.start();

        try {
            String sarvamUrl = "http://127.0.0.1:" + sarvamServer.getAddress().getPort();
            String geminiUrl = "http://127.0.0.1:" + geminiServer.getAddress().getPort();
            Ball sixBall = sampleBall(21L, 6, "3.3 SIX!", "3.3 DHAMAKEDAR SIX!");
            Map<String, String> cache = new ConcurrentHashMap<>();
            cache.put(GeminiService.devanagariCacheKey("demo", 21L), "धमाकेदार six!");

            RestClient sarvamClient = RestClient.builder().baseUrl(sarvamUrl).build();
            RestClient geminiClient = RestClient.builder().baseUrl(geminiUrl).build();
            AppProperties props = new AppProperties(
                    null, null, null, null, null, null, null,
                    new AppProperties.Gemini("gemini-key", geminiUrl, "gemini-3.5-flash-lite", 2000, 3000)
            );
            MatchRepository matchRepo = (MatchRepository) Proxy.newProxyInstance(
                    MatchRepository.class.getClassLoader(), new Class<?>[]{MatchRepository.class}, (p, m, a) -> null);
            BallRepository ballRepo = (BallRepository) Proxy.newProxyInstance(
                    BallRepository.class.getClassLoader(), new Class<?>[]{BallRepository.class},
                    (p, m, a) -> "findByMatchIdAndSeq".equals(m.getName()) ? Optional.of(sixBall) : null);
            @SuppressWarnings("unchecked")
            ValueOperations<String, String> valueOps = (ValueOperations<String, String>) Proxy.newProxyInstance(
                    ValueOperations.class.getClassLoader(), new Class<?>[]{ValueOperations.class},
                    (p, m, a) -> {
                        if ("get".equals(m.getName())) return cache.get(String.valueOf(a[0]));
                        if ("set".equals(m.getName()) && a.length >= 2) cache.put(String.valueOf(a[0]), String.valueOf(a[1]));
                        return null;
                    });
            StringRedisTemplate redis = new StringRedisTemplate() {
                @Override public ValueOperations<String, String> opsForValue() { return valueOps; }
            };

            TtsService tts = new TtsService(
                    sarvamClient, "sarvam-key", "bulbul:v4-flash", "shubh_enhi_ads", "shubh_enhi_ads",
                    geminiClient, props, new MatchService(matchRepo, ballRepo, e -> {}), redis,
                    "gemini-3.8-flash-tts", "Fenrir", "Fenrir", s -> s
            );

            // Tier 1: Sarvam succeeds with hi-IN, Devanagari, bulbul:v4-flash, SIX prosody (Gemini NOT called)
            Optional<byte[]> t1 = tts.getBallAudio("demo", 21L, "hinglish");
            assertThat(t1).isPresent();
            assertThat(t1.get()).isEqualTo(sarvamWav);
            assertThat(geminiCalls.get()).isZero();
            assertThat(sarvamHeader.toString()).isEqualTo("sarvam-key");
            assertThat(sarvamBody.toString())
                    .contains("\"language_code\":\"hi-IN\"")
                    .contains("\"model\":\"bulbul:v4-flash\"")
                    .contains("\"speaker\":\"shubh_enhi_ads\"")
                    .contains("\"pace\":1.22")
                    .contains("\"pitch\":0.18")
                    .contains("\"loudness\":1.45")
                    .contains("\"temperature\":0.95")
                    .contains("\"enable_preprocessing\":true")
                    .contains("\"speech_sample_rate\":24000")
                    .contains("धमाकेदार six!");

            // Tier 2: Sarvam 429 trips circuit breaker and falls back seamlessly to Gemini WAV
            cache.remove(TtsService.buildCacheKey("demo", 21L, "hinglish", "sarvam", "shubh_enhi_ads"));
            sarvamStatus.set(429);
            Optional<byte[]> t2 = tts.getBallAudio("demo", 21L, "hinglish");
            assertThat(t2).isPresent();
            assertThat(t2.get()).isEqualTo(geminiWav);
            assertThat(geminiCalls.get()).isEqualTo(1);

            // Tier 3: Gemini 429 too -> graceful empty (HTTP 204), never throws
            cache.remove(TtsService.buildCacheKey("demo", 21L, "hinglish", "gemini", "Fenrir"));
            geminiStatus.set(429);
            assertThat(tts.getBallAudio("demo", 21L, "hinglish")).isEmpty();
        } finally {
            sarvamServer.stop(0);
            geminiServer.stop(0);
        }
    }

    @Test
    void parsesGemmaMarkdownFencedTripleJsonAndTracksViewerGating() {
        com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        Ball ball = sampleBall(14L, 4, "", "");
        String fenced = """
                ```json
                {"en":"FOUR! Sharma cracks it past cover!","hinglish":"KYA SHOT! Sharma ne four mara!","hinglishDevanagari":"क्या shot! Sharma ने four मारा!"}
                ```
                """;
        String[] parsed = GeminiService.parseTripleCommentary(
                mapper, fenced, com.krikbuzz.match.dto.BallDto.from(ball));
        assertThat(parsed).isNotNull();
        assertThat(parsed[0]).isEqualTo("0.2 FOUR! Sharma cracks it past cover!");
        assertThat(parsed[1]).isEqualTo("0.2 KYA SHOT! Sharma ne four mara!");
        assertThat(parsed[2]).isEqualTo("क्या shot! Sharma ने four मारा!");

        // Viewer-gating: MatchHub reports false when 0 local sessions & no Redis
        AppProperties props = new AppProperties(
                null, null, null, null, null, null,
                new AppProperties.Ws(2000, 65536, 100), null
        );
        com.krikbuzz.ws.MatchHub hub = new com.krikbuzz.ws.MatchHub(mapper, props);
        assertThat(hub.hasLocalSessions("demo")).isFalse();
        assertThat(hub.hasActiveViewers("demo")).isFalse();
    }

    @Test
    void sanitizesSpeechRemovesCapsDotsAndAddsBoundaryInterjections() {
        assertThat(TtsService.sanitizeForSpeech("13.5 FOUR! H. Pandya cracks J. Hazlewood", false, 4, "en"))
                .isEqualTo("Cracking shot! Four! Pandya cracks Hazlewood");

        assertThat(TtsService.sanitizeForSpeech("2.1 SIX! V. Kohli takes 1 run(s) off M. Starc!", false, 6, "en"))
                .isEqualTo("Boom! Six! Kohli takes 1 run off Starc!");

        assertThat(TtsService.sanitizeForSpeech("4.6 WICKET! R. Pant BOWLED LBW — 2 run(s)", true, 0, "en"))
                .isEqualTo("Oh! Got him! Wicket! Pant bowled leg before wicket — 2 runs");

        assertThat(TtsService.sanitizeForSpeech("0.4 FOUR! H. Pandya ने चौका जड़ा!", false, 4, "hinglish"))
                .isEqualTo("क्या शॉट है! Four! Pandya ने चौका जड़ा!");
    }

    @Test
    void legByeFallbackNeverSaysDotBallAndVarietyPoolHasNoAllCaps() {
        com.krikbuzz.match.dto.BallDto lb = new com.krikbuzz.match.dto.BallDto(
                UUID.randomUUID(), "demo", 5L, 1, 1, 5, 0, ExtraType.LEG_BYE, 1, 1,
                true, false, null, "H. Pandya", "R. Pant", "M. Starc", null, null, null, Instant.now()
        );
        assertThat(GeminiService.buildFallbackCommentary(lb))
                .doesNotContainIgnoringCase("dot ball")
                .containsIgnoringCase("leg bye")
                .contains("1 run")
                .doesNotContain("run(s)");
        assertThat(GeminiService.buildFallbackHinglishCommentary(lb))
                .doesNotContainIgnoringCase("dot ball")
                .containsIgnoringCase("leg bye");
        assertThat(GeminiService.buildFallbackDevanagariCommentary(lb))
                .doesNotContainIgnoringCase("dot ball")
                .containsIgnoringCase("leg bye");

        // Consecutive seq values produce varied lines without ALL-CAPS keywords
        com.krikbuzz.match.dto.BallDto f1 = com.krikbuzz.match.dto.BallDto.from(sampleBall(1L, 4, "", ""));
        com.krikbuzz.match.dto.BallDto f2 = com.krikbuzz.match.dto.BallDto.from(sampleBall(2L, 4, "", ""));
        String l1 = GeminiService.buildFallbackCommentary(f1);
        String l2 = GeminiService.buildFallbackCommentary(f2);
        assertThat(l1).isNotEqualTo(l2);
        assertThat(l1).doesNotContain("FOUR").doesNotContain("run(s)");
        assertThat(l2).doesNotContain("FOUR").doesNotContain("run(s)");
    }

    @Test
    void gemma4CommentaryRequestIncludesThinkingLevelMinimal() throws Exception {
        StringBuilder capturedPath = new StringBuilder();
        StringBuilder capturedBody = new StringBuilder();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1beta/models/", ex -> {
            capturedPath.append(ex.getRequestURI().getPath());
            capturedBody.append(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            String resp = """
                    {"candidates":[{"content":{"parts":[{"text":"{\\"en\\":\\"2.1 What a shot! Four runs!\\",\\"hinglish\\":\\"2.1 Kya shot! Shandar chauka!\\",\\"hinglishDevanagari\\":\\"क्या shot! शानदार चौका!\\"}"}]}}]}
                    """;
            byte[] bytes = resp.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = ex.getResponseBody()) { os.write(bytes); }
            ex.close();
        });
        server.start();

        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
            AppProperties props = new AppProperties(
                    null, null, null, null, null, null,
                    new AppProperties.Ws(2000, 65536, 100),
                    new AppProperties.Gemini("fake-key", baseUrl, "gemini-3.5-flash-lite", 2000, 3000)
            );
            RestClient client = RestClient.builder().baseUrl(baseUrl).build();
            MatchRepository matchRepo = (MatchRepository) Proxy.newProxyInstance(
                    MatchRepository.class.getClassLoader(), new Class<?>[]{MatchRepository.class}, (p, m, a) -> null);
            Ball sample = sampleBall(13L, 4, "", "");
            BallRepository ballRepo = (BallRepository) Proxy.newProxyInstance(
                    BallRepository.class.getClassLoader(), new Class<?>[]{BallRepository.class},
                    (p, m, a) -> "findByMatchIdAndSeq".equals(m.getName()) ? Optional.of(sample) : null);
            Map<String, String> cache = new ConcurrentHashMap<>();
            @SuppressWarnings("unchecked")
            ValueOperations<String, String> valueOps = (ValueOperations<String, String>) Proxy.newProxyInstance(
                    ValueOperations.class.getClassLoader(), new Class<?>[]{ValueOperations.class},
                    (p, m, a) -> {
                        if ("set".equals(m.getName()) && a.length >= 2) cache.put(String.valueOf(a[0]), String.valueOf(a[1]));
                        return null;
                    });
            StringRedisTemplate redis = new StringRedisTemplate() {
                @Override public ValueOperations<String, String> opsForValue() { return valueOps; }
            };

            GeminiService service = new GeminiService(
                    client, mapper, props,
                    new MatchService(matchRepo, ballRepo, e -> {}),
                    new com.krikbuzz.ws.MatchHub(mapper, props),
                    redis, "gemma-4-26b-a4b-it"
            );

            com.krikbuzz.match.dto.BallDto dto = com.krikbuzz.match.dto.BallDto.from(sample);
            service.onBallRecorded(new com.krikbuzz.match.MatchEvents.BallRecordedEvent(
                    "demo", dto, new com.krikbuzz.match.dto.CompactScorecardDto(4, 0, "0.1", 24.0, 1, 1, null, null), true
            ));

            assertThat(capturedPath.toString()).contains("gemma-4-26b-a4b-it:generateContent");
            assertThat(capturedBody.toString()).contains("\"thinkingConfig\":{\"thinkingLevel\":\"MINIMAL\"}");
            assertThat(capturedBody.toString()).doesNotContain("systemInstruction");
            assertThat(capturedBody.toString()).doesNotContain("responseMimeType");
            assertThat(cache.get(GeminiService.devanagariCacheKey("demo", 13L))).isEqualTo("क्या shot! शानदार चौका!");
        } finally {
            server.stop(0);
        }
    }

    private static TtsService buildService(
            String apiKey,
            String baseUrl,
            Map<String, String> cache,
            Ball ball
    ) {
        AppProperties props = new AppProperties(
                null, null, null, null, null, null, null,
                new AppProperties.Gemini(apiKey, baseUrl, "gemini-2.5-flash", 2000, 3000)
        );

        RestClient client = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(2)).build()))
                .build();

        MatchRepository matchRepo = (MatchRepository) Proxy.newProxyInstance(
                MatchRepository.class.getClassLoader(),
                new Class<?>[]{MatchRepository.class},
                (p, m, a) -> null
        );
        BallRepository ballRepo = (BallRepository) Proxy.newProxyInstance(
                BallRepository.class.getClassLoader(),
                new Class<?>[]{BallRepository.class},
                (p, m, a) -> {
                    if ("findByMatchIdAndSeq".equals(m.getName())) {
                        if (ball != null && ball.getMatchId().equals(a[0]) && Long.valueOf(ball.getSeq()).equals(a[1])) {
                            return Optional.of(ball);
                        }
                        return Optional.empty();
                    }
                    return null;
                }
        );
        MatchService matchService = new MatchService(matchRepo, ballRepo, e -> {});

        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = (ValueOperations<String, String>) Proxy.newProxyInstance(
                ValueOperations.class.getClassLoader(),
                new Class<?>[]{ValueOperations.class},
                (p, m, a) -> {
                    if ("get".equals(m.getName())) {
                        return cache.get(String.valueOf(a[0]));
                    }
                    if ("set".equals(m.getName()) && a.length >= 2) {
                        cache.put(String.valueOf(a[0]), String.valueOf(a[1]));
                        return null;
                    }
                    return null;
                }
        );

        StringRedisTemplate redis = new StringRedisTemplate() {
            @Override
            public ValueOperations<String, String> opsForValue() {
                return valueOps;
            }
        };

        return new TtsService(client, props, matchService, redis, "gemini-3.8-flash-tts", "Fenrir");
    }

    private static Ball sampleBall(long seq, int runs, String en, String hi) {
        Ball b = new Ball(
                UUID.randomUUID(), "demo", 1, seq, 1, 1, (int) (seq % 6 == 0 ? 6 : seq % 6),
                "R. Sharma", "Y. Jaiswal", "M. Starc", runs, 0, ExtraType.NONE,
                true, false, null, null, null, en, Instant.now()
        );
        b.setCommentaryHinglish(hi);
        return b;
    }
}
