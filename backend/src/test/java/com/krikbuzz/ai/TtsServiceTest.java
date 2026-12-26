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
            assertThat(capturedBody.toString()).contains("Fenrir");
            assertThat(capturedBody.toString()).contains("<gasp> ARRE WICKET!");
            assertThat(capturedBody.toString()).doesNotContain("1.1 ARRE");

            // 2. Upstream 429 degrades cleanly to Optional.empty() (HTTP 204), never throwing
            mode.set(1);
            cache.clear();
            assertThat(tts.getBallAudio("demo", 7L, "en")).isEmpty();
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
