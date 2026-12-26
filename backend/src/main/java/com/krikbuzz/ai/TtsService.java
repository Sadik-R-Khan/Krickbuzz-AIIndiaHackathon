package com.krikbuzz.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.krikbuzz.common.ApiException;
import com.krikbuzz.config.AppProperties;
import com.krikbuzz.match.MatchService;
import com.krikbuzz.match.dto.BallDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Pure Gemini 3.8 Flash TTS broadcast audio engine using the Gemini Interactions API.
 * Strictly zero-failure: missing API key, 429s, timeouts, or parse issues always return
 * Optional.empty() (mapped to HTTP 204 No Content), never HTTP 500.
 */
@Service
public class TtsService {

    public static final String AUDIO_CACHE_PREFIX = "krikbuzz:audio:";
    public static final Duration AUDIO_CACHE_TTL = Duration.ofMinutes(5);
    public static final int PCM_SAMPLE_RATE = 24_000;
    public static final int PCM_CHANNELS = 1;
    public static final int PCM_BITS_PER_SAMPLE = 16;

    private static final Logger log = LoggerFactory.getLogger(TtsService.class);
    private static final Pattern LEADING_OVER_PREFIX = Pattern.compile("^\\s*\\d+\\.\\d+\\s+");

    public record VocalDirection(String style, String transcriptPrefix) {}

    private final RestClient ttsRestClient;
    private final AppProperties properties;
    private final MatchService matchService;
    private final StringRedisTemplate redisTemplate;
    private final String model;
    private final String voice;

    public TtsService(
            @Qualifier("ttsRestClient") RestClient ttsRestClient,
            AppProperties properties,
            MatchService matchService,
            StringRedisTemplate redisTemplate,
            @Value("${app.tts.gemini-model:gemini-3.8-flash-tts}") String model,
            @Value("${app.tts.gemini-voice:Fenrir}") String voice
    ) {
        this.ttsRestClient = ttsRestClient;
        this.properties = properties;
        this.matchService = matchService;
        this.redisTemplate = redisTemplate;
        this.model = model;
        this.voice = voice;
    }

    /**
     * Synthesizes (or serves from Redis cache) 24 kHz mono WAV audio for a ball delivery.
     * Throws 404 ONLY if the (matchId, seq) ball does not exist.
     * All upstream TTS failures degrade silently to Optional.empty() -> HTTP 204.
     */
    public Optional<byte[]> getBallAudio(String matchId, long seq, String rawLang) {
        String lang = GeminiService.normalizeLang(rawLang);
        BallDto ball = matchService.getBallBySeq(matchId, seq)
                .orElseThrow(() -> ApiException.notFound("Ball not found: " + matchId + " seq " + seq));

        String rawCommentary = "hinglish".equals(lang)
                && ball.commentaryHinglish() != null && !ball.commentaryHinglish().isBlank()
                ? ball.commentaryHinglish()
                : ball.commentary();

        String cleanTranscript = stripOverPrefix(rawCommentary);
        if (cleanTranscript.isBlank()) {
            return Optional.empty();
        }

        String cacheKey = buildCacheKey(matchId, seq, lang, voice);
        try {
            String cachedB64 = redisTemplate.opsForValue().get(cacheKey);
            if (cachedB64 != null && !cachedB64.isBlank()) {
                byte[] decoded = Base64.getDecoder().decode(cachedB64);
                if (decoded.length > 0) {
                    return Optional.of(ensureWavHeader(decoded));
                }
            }
        } catch (Exception ex) {
            log.warn("Redis TTS cache read skipped for {}: {}", cacheKey, ex.getMessage());
        }

        if (!properties.gemini().hasApiKey()) {
            return Optional.empty();
        }

        VocalDirection direction = selectVocalDirection(ball);
        String transcript = direction.transcriptPrefix() + cleanTranscript;

        try {
            Map<String, Object> body = Map.of(
                    "model", model,
                    "store", false,
                    "input", List.of(Map.of(
                            "type", "user_input",
                            "content", List.of(Map.of(
                                    "type", "text",
                                    "text", transcript,
                                    "annotations", List.of(Map.of(
                                            "type", "speech_metadata",
                                            "style", direction.style()
                                    ))
                            ))
                    )),
                    "generation_config", Map.of(
                            "speech_config", List.of(Map.of("voice", voice))
                    )
            );

            JsonNode root = ttsRestClient.post()
                    .uri("/v1beta/interactions")
                    .header("x-goog-api-key", properties.gemini().apiKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(JsonNode.class);

            Optional<String> b64Audio = extractBase64Audio(root);
            if (b64Audio.isEmpty()) {
                log.warn("Gemini TTS returned no audio block for {} seq {} ({})", matchId, seq, lang);
                return Optional.empty();
            }

            byte[] decoded = Base64.getDecoder().decode(b64Audio.get());
            if (decoded.length == 0) {
                return Optional.empty();
            }
            byte[] wav = ensureWavHeader(decoded);

            try {
                redisTemplate.opsForValue().set(cacheKey, Base64.getEncoder().encodeToString(wav), AUDIO_CACHE_TTL);
            } catch (Exception ex) {
                log.warn("Redis TTS cache write skipped for {}: {}", cacheKey, ex.getMessage());
            }

            return Optional.of(wav);
        } catch (Exception ex) {
            log.warn("Gemini TTS request failed for {} seq {} ({}), returning 204 cleanly: {}",
                    matchId, seq, lang, ex.getMessage());
            return Optional.empty();
        }
    }

    public static String buildCacheKey(String matchId, long seq, String lang, String voice) {
        return AUDIO_CACHE_PREFIX + matchId + ":" + seq + ":" + lang + ":" + voice;
    }

    /**
     * Strips leading numeric over prefix (e.g., "15.4 ") so TTS never reads decimals aloud.
     */
    public static String stripOverPrefix(String text) {
        if (text == null) {
            return "";
        }
        return LEADING_OVER_PREFIX.matcher(text).replaceFirst("").trim();
    }

    /**
     * Returns dynamic event-driven vocal style & inline expression tag for Gemini 3.8 Flash TTS.
     */
    public static VocalDirection selectVocalDirection(BallDto ball) {
        if (ball.isWicket()) {
            return new VocalDirection(
                    "electrifying Indian IPL cricket TV broadcaster bursting with dramatic shock and stadium excitement, fast punchy delivery",
                    "<gasp> "
            );
        }
        if (ball.runsBat() == 6) {
            return new VocalDirection(
                    "ecstatic Indian IPL cricket TV broadcaster exploding with pure stadium excitement, booming high energy",
                    ""
            );
        }
        if (ball.runsBat() == 4) {
            return new VocalDirection(
                    "enthusiastic Indian cricket commentator with rising excitement and crisp punchy delivery",
                    ""
            );
        }
        return new VocalDirection(
                "lively, warm Indian sports broadcaster, crisp and engaging",
                ""
        );
    }

    /**
     * RIFF guard: unary gemini-3.8-flash-tts returns complete 24 kHz mono WAV with a 44-byte RIFF header.
     * Passes valid RIFF bytes through verbatim (never double-wraps); only prepends a 24 kHz 16-bit mono
     * WAV header when raw PCM bytes are ever returned.
     */
    public static byte[] ensureWavHeader(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return new byte[0];
        }
        if (isRiffWav(bytes)) {
            return bytes;
        }
        int dataSize = bytes.length;
        int byteRate = PCM_SAMPLE_RATE * PCM_CHANNELS * (PCM_BITS_PER_SAMPLE / 8);
        int blockAlign = PCM_CHANNELS * (PCM_BITS_PER_SAMPLE / 8);

        ByteBuffer header = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN);
        header.put("RIFF".getBytes(StandardCharsets.US_ASCII));
        header.putInt(36 + dataSize);
        header.put("WAVE".getBytes(StandardCharsets.US_ASCII));
        header.put("fmt ".getBytes(StandardCharsets.US_ASCII));
        header.putInt(16); // PCM subchunk size
        header.putShort((short) 1); // PCM format
        header.putShort((short) PCM_CHANNELS);
        header.putInt(PCM_SAMPLE_RATE);
        header.putInt(byteRate);
        header.putShort((short) blockAlign);
        header.putShort((short) PCM_BITS_PER_SAMPLE);
        header.put("data".getBytes(StandardCharsets.US_ASCII));
        header.putInt(dataSize);
        header.put(bytes);
        return header.array();
    }

    public static boolean isRiffWav(byte[] bytes) {
        return bytes != null
                && bytes.length >= 4
                && bytes[0] == 'R'
                && bytes[1] == 'I'
                && bytes[2] == 'F'
                && bytes[3] == 'F';
    }

    /**
     * Defensively extracts base64 audio bytes from Gemini Interactions API response
     * (checking {@code outputs} and {@code steps[].content}).
     */
    public static Optional<String> extractBase64Audio(JsonNode root) {
        if (root == null || root.isMissingNode()) {
            return Optional.empty();
        }
        Optional<String> fromOutputs = findAudioDataInArray(root.path("outputs"));
        if (fromOutputs.isPresent()) {
            return fromOutputs;
        }
        JsonNode steps = root.path("steps");
        if (steps.isArray()) {
            for (JsonNode step : steps) {
                Optional<String> found = findAudioDataInArray(step.path("content"));
                if (found.isPresent()) {
                    return found;
                }
            }
        }
        return Optional.empty();
    }

    private static Optional<String> findAudioDataInArray(JsonNode array) {
        if (!array.isArray()) {
            return Optional.empty();
        }
        for (JsonNode item : array) {
            String type = item.path("type").asText("");
            String mime = item.path("mime_type").asText(item.path("mimeType").asText(""));
            if ("audio".equalsIgnoreCase(type) || mime.startsWith("audio/")) {
                String data = item.path("data").asText("");
                if (!data.isBlank()) {
                    return Optional.of(data);
                }
            }
            Optional<String> nested = findAudioDataInArray(item.path("content"));
            if (nested.isPresent()) {
                return nested;
            }
        }
        return Optional.empty();
    }
}
