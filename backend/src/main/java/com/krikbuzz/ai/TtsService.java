package com.krikbuzz.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.krikbuzz.common.ApiException;
import com.krikbuzz.config.AppProperties;
import com.krikbuzz.match.MatchService;
import com.krikbuzz.match.dto.BallDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

/**
 * 3-tier zero-fail broadcast TTS engine:
 *   Tier 1: Sarvam AI {@code bulbul:v4-flash} (primary, native EN/Devanagari Hinglish)
 *   Tier 2: Gemini 3.8 Flash TTS (backup with independent 60s 429 circuit breaker)
 *   Tier 3: Optional.empty() -> HTTP 204 No Content (never HTTP 500)
 */
@Service
public class TtsService {

    public static final String AUDIO_CACHE_PREFIX = "krikbuzz:audio:";
    public static final Duration AUDIO_CACHE_TTL = Duration.ofMinutes(5);
    public static final int PCM_SAMPLE_RATE = 24_000;
    public static final int PCM_CHANNELS = 1;
    public static final int PCM_BITS_PER_SAMPLE = 16;
    private static final long RATE_LIMIT_COOLDOWN_MS = 60_000L;

    private static final Logger log = LoggerFactory.getLogger(TtsService.class);
    private static final Pattern LEADING_OVER_PREFIX = Pattern.compile("^\\s*\\d+\\.\\d+\\s+");

    public record VocalDirection(String style, String transcriptPrefix) {}
    public record SarvamProsody(double pace, double pitch, double loudness, double temperature) {}

    private final RestClient sarvamRestClient;
    private final String sarvamApiKey;
    private final String sarvamModel;
    private final String sarvamSpeakerEn;
    private final String sarvamSpeakerHinglish;

    private final RestClient geminiTtsRestClient;
    private final AppProperties properties;
    private final MatchService matchService;
    private final StringRedisTemplate redisTemplate;
    private final String geminiModel;
    private final String geminiVoiceEn;
    private final String geminiVoiceHinglish;
    private final UnaryOperator<String> hinglishToDevanagari;

    private final AtomicLong sarvamCooldownUntilMs = new AtomicLong(0L);
    private final AtomicLong geminiTtsCooldownUntilMs = new AtomicLong(0L);

    /**
     * Backward-compatible 6-arg constructor (Gemini-only unit tests).
     */
    public TtsService(
            RestClient geminiTtsRestClient,
            AppProperties properties,
            MatchService matchService,
            StringRedisTemplate redisTemplate,
            String geminiModel,
            String geminiVoice
    ) {
        this(
                null, "", "bulbul:v4-flash", "shubh_enhi_ads", "shubh_enhi_ads",
                geminiTtsRestClient, properties, matchService, redisTemplate,
                geminiModel, geminiVoice, geminiVoice, UnaryOperator.identity()
        );
    }

    /**
     * Backward-compatible 8-arg constructor (Gemini-only unit tests with transliterator).
     */
    public TtsService(
            RestClient geminiTtsRestClient,
            AppProperties properties,
            MatchService matchService,
            StringRedisTemplate redisTemplate,
            String geminiModel,
            String geminiVoiceEn,
            String geminiVoiceHinglish,
            UnaryOperator<String> hinglishToDevanagari
    ) {
        this(
                null, "", "bulbul:v4-flash", "shubh_enhi_ads", "shubh_enhi_ads",
                geminiTtsRestClient, properties, matchService, redisTemplate,
                geminiModel, geminiVoiceEn, geminiVoiceHinglish, hinglishToDevanagari
        );
    }

    /**
     * Full constructor for tests covering Sarvam primary -> Gemini backup -> 204 cascade.
     */
    public TtsService(
            RestClient sarvamRestClient,
            String sarvamApiKey,
            String sarvamModel,
            String sarvamSpeakerEn,
            String sarvamSpeakerHinglish,
            RestClient geminiTtsRestClient,
            AppProperties properties,
            MatchService matchService,
            StringRedisTemplate redisTemplate,
            String geminiModel,
            String geminiVoiceEn,
            String geminiVoiceHinglish,
            UnaryOperator<String> hinglishToDevanagari
    ) {
        this.sarvamRestClient = sarvamRestClient;
        this.sarvamApiKey = sarvamApiKey == null ? "" : sarvamApiKey.trim();
        this.sarvamModel = sarvamModel;
        this.sarvamSpeakerEn = sarvamSpeakerEn;
        this.sarvamSpeakerHinglish = sarvamSpeakerHinglish;
        this.geminiTtsRestClient = geminiTtsRestClient;
        this.properties = properties;
        this.matchService = matchService;
        this.redisTemplate = redisTemplate;
        this.geminiModel = geminiModel;
        this.geminiVoiceEn = geminiVoiceEn;
        this.geminiVoiceHinglish = geminiVoiceHinglish;
        this.hinglishToDevanagari = hinglishToDevanagari != null ? hinglishToDevanagari : UnaryOperator.identity();
    }

    @Autowired
    public TtsService(
            @Qualifier("sarvamRestClient") RestClient sarvamRestClient,
            @Value("${app.tts.sarvam-api-key:}") String sarvamApiKey,
            @Value("${app.tts.sarvam-model:bulbul:v4-flash}") String sarvamModel,
            @Value("${app.tts.sarvam-speaker-en:ashwin_en_sports_energetic}") String sarvamSpeakerEn,
            @Value("${app.tts.sarvam-speaker-hinglish:ratan_hi_sports}") String sarvamSpeakerHinglish,
            @Qualifier("ttsRestClient") RestClient geminiTtsRestClient,
            AppProperties properties,
            MatchService matchService,
            StringRedisTemplate redisTemplate,
            GeminiService geminiService,
            @Value("${app.tts.gemini-model:gemini-3.8-flash-tts}") String geminiModel,
            @Value("${app.tts.gemini-voice-en:${app.tts.gemini-voice:Fenrir}}") String geminiVoiceEn,
            @Value("${app.tts.gemini-voice-hinglish:${app.tts.gemini-voice:Fenrir}}") String geminiVoiceHinglish
    ) {
        this(
                sarvamRestClient, sarvamApiKey, sarvamModel, sarvamSpeakerEn, sarvamSpeakerHinglish,
                geminiTtsRestClient, properties, matchService, redisTemplate,
                geminiModel, geminiVoiceEn, geminiVoiceHinglish,
                geminiService::convertHinglishToDevanagari
        );
    }

    /**
     * Synthesizes (or serves from Redis cache) 24 kHz mono WAV audio via:
     * Sarvam AI (Tier 1) -> Gemini 3.8 Flash TTS (Tier 2) -> Optional.empty() / 204 (Tier 3).
     * Throws 404 ONLY if the (matchId, seq) ball does not exist.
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

        boolean hasSarvam = sarvamRestClient != null && !sarvamApiKey.isBlank();
        String sarvamSpeaker = "hinglish".equals(lang) ? sarvamSpeakerHinglish : sarvamSpeakerEn;
        String geminiVoice = "hinglish".equals(lang) ? geminiVoiceHinglish : geminiVoiceEn;

        String sarvamCacheKey = buildCacheKey(matchId, seq, lang, "sarvam", sarvamSpeaker);
        String geminiCacheKey = buildCacheKey(matchId, seq, lang, "gemini", geminiVoice);

        // 1. Check Tier 1 (Sarvam) Redis WAV cache
        if (hasSarvam) {
            Optional<byte[]> cachedSarvam = readCachedWav(sarvamCacheKey);
            if (cachedSarvam.isPresent()) {
                return cachedSarvam;
            }
        }

        // Also check legacy key format (used by older callers/tests) and Gemini cache when Sarvam unavailable
        if (!hasSarvam) {
            Optional<byte[]> cachedLegacy = readCachedWav(buildCacheKey(matchId, seq, lang, geminiVoice));
            if (cachedLegacy.isPresent()) {
                return cachedLegacy;
            }
            Optional<byte[]> cachedGemini = readCachedWav(geminiCacheKey);
            if (cachedGemini.isPresent()) {
                return cachedGemini;
            }
        }

        // Fast short-circuit when neither Tier 1 (Sarvam) nor Tier 2 (Gemini) is configured
        boolean canCallSarvam = hasSarvam && System.currentTimeMillis() >= sarvamCooldownUntilMs.get();
        boolean canCallGemini = properties.gemini().hasApiKey() && System.currentTimeMillis() >= geminiTtsCooldownUntilMs.get();
        if (!canCallSarvam && !canCallGemini) {
            Optional<byte[]> cachedGeminiFallback = readCachedWav(geminiCacheKey);
            return cachedGeminiFallback;
        }

        String rawSpokenText = "hinglish".equals(lang)
                ? resolveDevanagariText(matchId, seq, cleanTranscript)
                : cleanTranscript;
        String spokenText = sanitizeForSpeech(rawSpokenText, ball.isWicket(), ball.runsBat(), lang);

        // 2. Tier 1 — Sarvam AI (bulbul:v4-flash)
        if (canCallSarvam) {
            Optional<byte[]> sarvamWav = callSarvamTts(matchId, seq, lang, ball, spokenText, sarvamSpeaker);
            if (sarvamWav.isPresent()) {
                writeCachedWav(sarvamCacheKey, sarvamWav.get());
                return sarvamWav;
            }
        }

        // 3. Tier 2 — Gemini 3.8 Flash TTS backup
        Optional<byte[]> cachedGeminiFallback = readCachedWav(geminiCacheKey);
        if (cachedGeminiFallback.isPresent()) {
            return cachedGeminiFallback;
        }
        if (canCallGemini) {
            Optional<byte[]> geminiWav = callGeminiTts(matchId, seq, lang, ball, spokenText, geminiVoice);
            if (geminiWav.isPresent()) {
                writeCachedWav(geminiCacheKey, geminiWav.get());
                return geminiWav;
            }
        }

        // 4. Tier 3 — Zero-fail floor (HTTP 204 No Content)
        return Optional.empty();
    }

    private Optional<byte[]> callSarvamTts(
            String matchId,
            long seq,
            String lang,
            BallDto ball,
            String spokenText,
            String speaker
    ) {
        SarvamProsody prosody = selectSarvamProsody(ball);
        String languageCode = "hinglish".equals(lang) ? "hi-IN" : "en-IN";

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("text", spokenText);
        body.put("language_code", languageCode);
        body.put("model", sarvamModel);
        body.put("speaker", speaker);
        body.put("pace", prosody.pace());
        body.put("pitch", prosody.pitch());
        body.put("loudness", prosody.loudness());
        body.put("temperature", prosody.temperature());
        body.put("speech_sample_rate", PCM_SAMPLE_RATE);
        body.put("output_audio_codec", "wav");
        body.put("enable_preprocessing", true);

        try {
            JsonNode root = sarvamRestClient.post()
                    .uri("/text-to-speech")
                    .header("api-subscription-key", sarvamApiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(JsonNode.class);

            if (root == null) {
                log.warn("Sarvam TTS returned empty body for {} seq {} ({}), falling back to Tier 2", matchId, seq, lang);
                return Optional.empty();
            }
            String b64 = root.path("audios").path(0).asText("");
            if (b64.isBlank()) {
                log.warn("Sarvam TTS missing audios[0] for {} seq {} ({}), falling back to Tier 2", matchId, seq, lang);
                return Optional.empty();
            }
            byte[] decoded = Base64.getDecoder().decode(b64);
            if (decoded.length == 0) {
                return Optional.empty();
            }
            return Optional.of(ensureWavHeader(decoded));
        } catch (RestClientResponseException ex) {
            if (ex.getStatusCode().value() == 429) {
                sarvamCooldownUntilMs.set(System.currentTimeMillis() + RATE_LIMIT_COOLDOWN_MS);
            }
            String snippet = ex.getResponseBodyAsString();
            if (snippet.length() > 220) {
                snippet = snippet.substring(0, 220) + "...";
            }
            log.warn("Sarvam TTS failed ({}) for {} seq {} ({}), falling back to Tier 2: {}",
                    ex.getStatusCode().value(), matchId, seq, lang, snippet);
            return Optional.empty();
        } catch (Exception ex) {
            log.warn("Sarvam TTS error for {} seq {} ({}), falling back to Tier 2: {}",
                    matchId, seq, lang, ex.getMessage());
            return Optional.empty();
        }
    }

    private Optional<byte[]> callGeminiTts(
            String matchId,
            long seq,
            String lang,
            BallDto ball,
            String spokenText,
            String activeVoice
    ) {
        VocalDirection direction = selectVocalDirection(ball);
        String transcript = direction.transcriptPrefix() + spokenText;

        Map<String, Object> contentBlock = new LinkedHashMap<>();
        contentBlock.put("type", "text");
        contentBlock.put("text", transcript);
        if (direction.style() != null && !direction.style().isBlank()) {
            contentBlock.put("annotations", List.of(Map.of(
                    "type", "speech_metadata",
                    "style", direction.style()
            )));
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", geminiModel);
        body.put("store", false);
        body.put("response_format", Map.of("type", "audio"));
        body.put("input", List.of(Map.of(
                "type", "user_input",
                "content", List.of(contentBlock)
        )));
        body.put("generation_config", Map.of(
                "speech_config", List.of(Map.of("voice", activeVoice))
        ));

        try {
            JsonNode root = geminiTtsRestClient.post()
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
            return Optional.of(ensureWavHeader(decoded));
        } catch (HttpClientErrorException.TooManyRequests ex) {
            geminiTtsCooldownUntilMs.set(System.currentTimeMillis() + RATE_LIMIT_COOLDOWN_MS);
            log.warn("Gemini TTS hit 429 for {} seq {} ({}); opening 60s circuit breaker", matchId, seq, lang);
            return Optional.empty();
        } catch (Exception ex) {
            String msg = ex.getMessage() == null ? "" : ex.getMessage();
            if (msg.contains("429") || msg.contains("too_many_requests")) {
                geminiTtsCooldownUntilMs.set(System.currentTimeMillis() + RATE_LIMIT_COOLDOWN_MS);
            }
            log.warn("Gemini TTS request failed for {} seq {} ({}), returning 204 cleanly: {}",
                    matchId, seq, lang, msg);
            return Optional.empty();
        }
    }

    private Optional<byte[]> readCachedWav(String cacheKey) {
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
        return Optional.empty();
    }

    private void writeCachedWav(String cacheKey, byte[] wav) {
        try {
            redisTemplate.opsForValue().set(cacheKey, Base64.getEncoder().encodeToString(wav), AUDIO_CACHE_TTL);
        } catch (Exception ex) {
            log.warn("Redis TTS cache write skipped for {}: {}", cacheKey, ex.getMessage());
        }
    }

    private String resolveDevanagariText(String matchId, long seq, String romanClean) {
        String devKey = GeminiService.devanagariCacheKey(matchId, seq);
        try {
            String cachedDev = redisTemplate.opsForValue().get(devKey);
            if (cachedDev != null && !cachedDev.isBlank()) {
                return stripOverPrefix(cachedDev);
            }
        } catch (Exception ex) {
            log.warn("Redis Devanagari cache read skipped for {}: {}", devKey, ex.getMessage());
        }

        String converted = hinglishToDevanagari.apply(romanClean);
        if (converted != null && !converted.isBlank()) {
            String stripped = stripOverPrefix(converted);
            try {
                redisTemplate.opsForValue().set(devKey, stripped, GeminiService.DEVANAGARI_TTL);
            } catch (Exception ex) {
                log.warn("Redis Devanagari cache write skipped for {}: {}", devKey, ex.getMessage());
            }
            return stripped;
        }
        return romanClean;
    }

    public static String buildCacheKey(String matchId, long seq, String lang, String voice) {
        return AUDIO_CACHE_PREFIX + matchId + ":" + seq + ":" + lang + ":" + voice;
    }

    public static String buildCacheKey(String matchId, long seq, String lang, String provider, String voice) {
        return AUDIO_CACHE_PREFIX + matchId + ":" + seq + ":" + lang + ":" + provider + ":" + voice;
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
     * Normalizes commentary strictly for natural spoken TTS (DB/UI stays untouched):
     * prevents letter-by-letter spelling ("F O U R"), removes awkward initial pauses ("J. "),
     * cleans "run(s)", and adds punchy interjections on boundaries/wickets if flat.
     */
    public static String sanitizeForSpeech(String text, boolean isWicket, int runsBat) {
        return sanitizeForSpeech(text, isWicket, runsBat, "en");
    }

    public static String sanitizeForSpeech(String text, boolean isWicket, int runsBat, String lang) {
        if (text == null || text.isBlank()) {
            return "";
        }
        String s = stripOverPrefix(text);

        // Normalize ALL-CAPS cricket words so Bulbul v4 never spells them letter-by-letter
        s = s.replaceAll("\\bRUN OUT\\b", "run out");
        s = s.replaceAll("\\bFOUR\\b", "Four");
        s = s.replaceAll("\\bSIX\\b", "Six");
        s = s.replaceAll("\\bWICKET\\b", "Wicket");
        s = s.replaceAll("\\bOUT\\b", "Out");
        s = s.replaceAll("\\bBOWLED\\b", "bowled");
        s = s.replaceAll("\\bCAUGHT\\b", "caught");
        s = s.replaceAll("\\bSTUMPED\\b", "stumped");
        s = s.replaceAll("\\bCHAUKA\\b", "Chauka");
        s = s.replaceAll("\\bCHHAKKA\\b", "Chhakka");
        s = s.replaceAll("\\bLBW\\b", "leg before wicket");

        // Fix literal run(s)
        s = s.replaceAll("\\b1\\s+run\\(s\\)", "1 run");
        s = s.replaceAll("\\b(\\d+)\\s+run\\(s\\)", "$1 runs");

        // Strip single-letter player initial dots so TTS doesn't insert a sentence pause
        s = s.replaceAll("\\b([A-Z])\\.\\s+([A-Z][a-z]+)", "$2");
        s = s.replaceAll("\\s+", " ").trim();

        boolean isHinglish = "hinglish".equalsIgnoreCase(lang);
        String lower = s.toLowerCase();
        if (isWicket) {
            boolean hasInterjection = lower.startsWith("oh!") || lower.startsWith("got him")
                    || lower.startsWith("arre") || s.startsWith("ओह") || s.startsWith("अरे");
            if (!hasInterjection) {
                s = (isHinglish ? "ओह! आउट हो गए! " : "Oh! Got him! ") + s;
            }
        } else if (runsBat == 6) {
            boolean hasInterjection = lower.startsWith("boom") || lower.startsWith("massive")
                    || lower.startsWith("what a") || s.startsWith("अरे वाह") || s.startsWith("धमाकेदार");
            if (!hasInterjection) {
                s = (isHinglish ? "अरे वाह! " : "Boom! ") + s;
            }
        } else if (runsBat == 4) {
            boolean hasInterjection = lower.startsWith("cracking") || lower.startsWith("what a")
                    || lower.startsWith("crisp") || s.startsWith("क्या शॉट") || s.startsWith("क्या shot");
            if (!hasInterjection) {
                s = (isHinglish ? "क्या शॉट है! " : "Cracking shot! ") + s;
            }
        }
        return s.trim();
    }

    /**
     * Event-driven Sarvam AI Bulbul v4 energetic sports prosody tuning.
     */
    public static SarvamProsody selectSarvamProsody(BallDto ball) {
        if (ball.isWicket() || ball.runsBat() == 6) {
            return new SarvamProsody(1.22, 0.18, 1.45, 0.95);
        }
        if (ball.runsBat() == 4) {
            return new SarvamProsody(1.16, 0.12, 1.45, 0.85);
        }
        return new SarvamProsody(1.08, 0.02, 1.2, 0.65);
    }

    /**
     * Strict minimal turn-level style tweaks for Gemini 3.8 Flash TTS backup.
     */
    public static VocalDirection selectVocalDirection(BallDto ball) {
        if (ball.isWicket()) {
            return new VocalDirection("shocked, high energy, speaking rapidly", "<gasp> ");
        }
        if (ball.runsBat() == 6) {
            return new VocalDirection("high energy, excited, speaking rapidly", "");
        }
        if (ball.runsBat() == 4) {
            return new VocalDirection("excited, rising energy", "");
        }
        return new VocalDirection(null, "");
    }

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
        header.putInt(16);
        header.putShort((short) 1);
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

    public static Optional<String> extractBase64Audio(JsonNode root) {
        if (root == null || root.isMissingNode()) {
            return Optional.empty();
        }
        String direct = root.path("output_audio").path("data").asText("");
        if (!direct.isBlank()) {
            return Optional.of(direct);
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
