package com.krikbuzz.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.ai.dto.AskResponse;
import com.krikbuzz.ai.dto.ModerationResult;
import com.krikbuzz.config.AppProperties;
import com.krikbuzz.match.ExtraType;
import com.krikbuzz.match.MatchEvents;
import com.krikbuzz.match.MatchService;
import com.krikbuzz.match.ScorecardEngine;
import com.krikbuzz.match.dto.MatchSummaryResponse;
import com.krikbuzz.match.dto.BallDto;
import com.krikbuzz.ws.MatchHub;
import com.krikbuzz.ws.WsMessages;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

@Service
public class GeminiService {

    private static final Logger log = LoggerFactory.getLogger(GeminiService.class);

    public static final String DEVANAGARI_CACHE_PREFIX = "krikbuzz:tts:devanagari:";
    public static final Duration DEVANAGARI_TTL = Duration.ofMinutes(15);
    private static final long RATE_LIMIT_COOLDOWN_MS = 60_000L;

    private static final String SUMMARY_CACHE_PREFIX = "krikbuzz:summary:";
    private static final Duration SUMMARY_TTL = Duration.ofMinutes(3);
    private static final Duration EARLY_SUMMARY_TTL = Duration.ofSeconds(15);

    private final RestClient geminiRestClient;
    private final ObjectMapper objectMapper;
    private final AppProperties properties;
    private final MatchService matchService;
    private final MatchHub matchHub;
    private final StringRedisTemplate redisTemplate;
    private final String commentaryModel;

    // Independent per-model 60-second 429 circuit breakers
    private final AtomicLong commentaryCooldownUntilMs = new AtomicLong(0L);
    private final AtomicLong mainModelCooldownUntilMs = new AtomicLong(0L);

    public GeminiService(
            RestClient geminiRestClient,
            ObjectMapper objectMapper,
            AppProperties properties,
            MatchService matchService,
            MatchHub matchHub,
            StringRedisTemplate redisTemplate
    ) {
        this(geminiRestClient, objectMapper, properties, matchService, matchHub, redisTemplate, "gemma-4-26b-a4b-it");
    }

    @Autowired
    public GeminiService(
            @Qualifier("geminiRestClient") RestClient geminiRestClient,
            ObjectMapper objectMapper,
            AppProperties properties,
            MatchService matchService,
            MatchHub matchHub,
            StringRedisTemplate redisTemplate,
            @Value("${app.gemini.commentary-model:gemma-4-26b-a4b-it}") String commentaryModel
    ) {
        this.geminiRestClient = geminiRestClient;
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.matchService = matchService;
        this.matchHub = matchHub;
        this.redisTemplate = redisTemplate;
        this.commentaryModel = (commentaryModel == null || commentaryModel.isBlank())
                ? properties.gemini().model()
                : commentaryModel.trim();
    }

    /**
     * Strictly non-blocking async commentary worker fired AFTER DB commit.
     * Viewer-gated: when {@code event.generateAi()} is false (idle simulator tick with 0 viewers),
     * skips LLM entirely and uses crisp grounded EN + Hinglish + Devanagari fallback templates.
     * Otherwise calls {@code gemma-4-26b-a4b-it} in a single Gemma-safe user-part JSON request.
     */
    @Async("aiTaskExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onBallRecorded(MatchEvents.BallRecordedEvent event) {
        BallDto ball = event.ball();
        String english = buildFallbackCommentary(ball);
        String hinglish = buildFallbackHinglishCommentary(ball);
        String devanagari = TtsService.stripOverPrefix(buildFallbackDevanagariCommentary(ball));

        if (event.generateAi() && properties.gemini().hasApiKey()) {
            String prompt = buildTripleCommentaryPrompt(ball);
            Optional<String> raw = callModel(commentaryModel, commentaryCooldownUntilMs, prompt, 0.25, 360);
            if (raw.isPresent()) {
                String[] triple = parseTripleCommentary(objectMapper, raw.get(), ball);
                if (triple != null) {
                    english = triple[0];
                    hinglish = triple[1];
                    devanagari = TtsService.stripOverPrefix(triple[2]);
                }
            }
        } else if (!event.generateAi()) {
            log.debug("No active viewers for match {}; using fallback templates for seq {}",
                    event.matchId(), ball.seq());
        }

        // Pre-cache Devanagari speech text in Redis so Hinglish TTS requires zero extra LLM hop
        if (!devanagari.isBlank()) {
            try {
                redisTemplate.opsForValue().set(
                        devanagariCacheKey(event.matchId(), ball.seq()),
                        devanagari,
                        DEVANAGARI_TTL
                );
            } catch (Exception ex) {
                log.warn("Redis Devanagari cache write skipped for {} seq {}: {}",
                        event.matchId(), ball.seq(), ex.getMessage());
            }
        }

        matchService.saveCommentary(event.matchId(), ball.seq(), english, hinglish);
        matchHub.broadcastEvent(event.matchId(), WsMessages.CommentaryMessage.of(
                event.matchId(), ball.seq(), english, hinglish
        ));
    }

    public static String devanagariCacheKey(String matchId, long seq) {
        return DEVANAGARI_CACHE_PREFIX + matchId + ":" + seq;
    }

    public AskResponse askQuestion(String matchId, String question) {
        ScorecardEngine.MatchStatsSnapshot snapshot = matchService.getStatsSnapshot(matchId);

        if (properties.gemini().hasApiKey()) {
            try {
                String snapshotJson = objectMapper.writeValueAsString(snapshot);
                String prompt = """
                        You are Krikbuzz Live's match stats assistant.
                        Answer the question using ONLY the JSON match stats snapshot below.
                        Do NOT use outside knowledge. Do NOT guess weather, crowd, career stats, or anything missing from the JSON.
                        If the user asks about a player who is NOT present in the JSON snapshot, explicitly state that the player is not in the current match data — NEVER substitute team score or stats.
                        If the JSON does not contain the answer, respond: "I do not have that information in the current match data."

                        MATCH_STATS_SNAPSHOT_JSON:
                        %s

                        QUESTION: %s
                        """.formatted(snapshotJson, question.trim());

                Optional<String> generated = callGemini(prompt, 0.0);
                if (generated.isPresent() && !generated.get().isBlank()) {
                    return new AskResponse(generated.get().trim());
                }
            } catch (Exception ex) {
                log.warn("Failed to serialize snapshot or call Gemini for /ask: {}", ex.getMessage());
            }
        }

        return new AskResponse(AskGrounding.answerFromSnapshot(snapshot, question));
    }

    /**
     * Generates 3 grounded broadcast highlight bullets for the active (gameNumber, innings),
     * cached in Redis per completed over and language (3 min TTL; 15s TTL when completedOvers == 0).
     */
    public MatchSummaryResponse getInningsSummary(String matchId) {
        return getInningsSummary(matchId, "en");
    }

    public MatchSummaryResponse getInningsSummary(String matchId, String rawLang) {
        String lang = normalizeLang(rawLang);
        AskGrounding.InningsSummarySnapshot snapshot = matchService.getInningsSummarySnapshot(matchId);
        String cacheKey = SUMMARY_CACHE_PREFIX
                + snapshot.matchId() + ":"
                + snapshot.gameNumber() + ":"
                + snapshot.innings() + ":"
                + snapshot.completedOvers() + ":"
                + lang;

        try {
            String cached = redisTemplate.opsForValue().get(cacheKey);
            if (cached != null && !cached.isBlank()) {
                return objectMapper.readValue(cached, MatchSummaryResponse.class);
            }
        } catch (Exception ex) {
            log.warn("Redis summary cache read skipped for {}: {}", cacheKey, ex.getMessage());
        }

        List<String> bullets = generateSummaryBullets(snapshot, lang);
        MatchSummaryResponse response = new MatchSummaryResponse(
                snapshot.matchId(),
                snapshot.gameNumber(),
                snapshot.innings(),
                snapshot.completedOvers(),
                snapshot.generatedAtSeq(),
                bullets
        );

        try {
            Duration ttl = snapshot.completedOvers() == 0 ? EARLY_SUMMARY_TTL : SUMMARY_TTL;
            redisTemplate.opsForValue().set(cacheKey, objectMapper.writeValueAsString(response), ttl);
        } catch (Exception ex) {
            log.warn("Redis summary cache write skipped for {}: {}", cacheKey, ex.getMessage());
        }

        return response;
    }

    public static String normalizeLang(String rawLang) {
        return "hinglish".equalsIgnoreCase(rawLang == null ? "" : rawLang.trim()) ? "hinglish" : "en";
    }

    private List<String> generateSummaryBullets(AskGrounding.InningsSummarySnapshot snapshot, String lang) {
        if (properties.gemini().hasApiKey() && snapshot.legalBalls() > 0) {
            try {
                String snapshotJson = objectMapper.writeValueAsString(snapshot);
                String languageInstruction = "hinglish".equals(lang)
                        ? "Write in authentic, energetic Indian broadcast Desi Hinglish (Roman script, mixing crisp Hindi + English cricket terms)."
                        : "Write in crisp, energetic Pro Broadcast English.";
                String prompt = """
                        You are Krikbuzz Live's grounded broadcast editor.
                        %s
                        Return ONLY a raw JSON array of EXACTLY 3 concise cricket highlight strings
                        (each max 22 words) strictly derived from the JSON snapshot below.
                        Do NOT invent win-probability percentages, crowd mood, pitch conditions, or outside facts.
                        Do NOT include markdown fences or any text outside the JSON array.

                        INNINGS_SNAPSHOT_JSON:
                        %s
                        """.formatted(languageInstruction, snapshotJson);

                Optional<String> raw = callGemini(prompt, 0.0, 512);
                if (raw.isPresent()) {
                    List<String> parsed = parseSummaryBullets(raw.get());
                    if (parsed.size() == 3) {
                        return parsed;
                    }
                }
            } catch (Exception ex) {
                log.warn("Failed to generate Gemini innings summary ({}), falling back cleanly: {}", lang, ex.getMessage());
            }
        }
        return "hinglish".equals(lang)
                ? AskGrounding.buildHinglishHighlightsFromSnapshot(snapshot)
                : AskGrounding.buildHighlightsFromSnapshot(snapshot);
    }

    private List<String> parseSummaryBullets(String raw) {
        try {
            String cleaned = raw.trim();
            if (cleaned.startsWith("```")) {
                cleaned = cleaned.replaceAll("^```(?:json)?\\s*", "").replaceAll("\\s*```$", "").trim();
            }
            JsonNode node = objectMapper.readTree(cleaned);
            if (!node.isArray() || node.size() != 3) {
                return List.of();
            }
            List<String> bullets = new ArrayList<>(3);
            for (JsonNode item : node) {
                String text = item.asText("").trim();
                if (text.isEmpty()) {
                    return List.of();
                }
                bullets.add(text);
            }
            return List.copyOf(bullets);
        } catch (Exception ex) {
            return List.of();
        }
    }

    public ModerationResult moderateMessage(String content) {
        if (!properties.gemini().hasApiKey()) {
            return ModerationResult.allow();
        }
        String prompt = """
                You are a strict live-sports chat moderator.
                If the message contains hate speech, slurs, harassment, threats, explicit sexual content, or spam, reply ONLY: "REJECT: <short reason>".
                Otherwise reply ONLY: "ALLOW".
                Message: "%s"
                """.formatted(content.replace("\"", "'"));

        Optional<String> response = callGemini(prompt, 0.0);
        if (response.isEmpty()) {
            return ModerationResult.allow();
        }
        String text = response.get().trim();
        if (text.toUpperCase(Locale.ROOT).startsWith("REJECT")) {
            int colon = text.indexOf(':');
            String reason = colon >= 0 ? text.substring(colon + 1).trim() : "Violates community guidelines";
            return ModerationResult.reject(reason.isEmpty() ? "Violates community guidelines" : reason);
        }
        return ModerationResult.allow();
    }

    /**
     * Converts Romanized Hinglish commentary into natural Devanagari Hindi mixed with
     * standard English cricket terms strictly for TTS pronunciation.
     * Falls back to the original string on blank key, timeout, or API failure.
     */
    public String convertHinglishToDevanagari(String romanHinglish) {
        if (romanHinglish == null || romanHinglish.isBlank() || !properties.gemini().hasApiKey()) {
            return romanHinglish == null ? "" : romanHinglish;
        }
        String prompt = """
                Transliterate this Romanized Hinglish cricket commentary line into natural Devanagari Hindi
                mixed with standard English cricket terms kept readable for speech.
                Return ONLY the single converted line with no quotes or extra text.
                Line: %s
                """.formatted(romanHinglish.trim());
        return callGemini(prompt, 0.0, 160)
                .map(String::trim)
                .map(s -> s.replaceAll("^\"|\"$", "").trim())
                .filter(s -> !s.isBlank())
                .orElse(romanHinglish);
    }

    private Optional<String> callGemini(String prompt, double temperature) {
        return callModel(properties.gemini().model(), mainModelCooldownUntilMs, prompt, temperature, 180);
    }

    private Optional<String> callGemini(String prompt, double temperature, int maxOutputTokens) {
        return callModel(properties.gemini().model(), mainModelCooldownUntilMs, prompt, temperature, maxOutputTokens);
    }

    private Optional<String> callModel(
            String modelName,
            AtomicLong cooldownUntilMs,
            String prompt,
            double temperature,
            int maxOutputTokens
    ) {
        long now = System.currentTimeMillis();
        long until = cooldownUntilMs.get();
        if (now < until) {
            log.debug("Skipping {} call — 429 circuit breaker active ({}s left)", modelName, (until - now) / 1000L);
            return Optional.empty();
        }
        try {
            AppProperties.Gemini cfg = properties.gemini();
            // Gemma-safe request format: single user content part, no systemInstruction or responseMimeType
            Map<String, Object> body = Map.of(
                    "contents", List.of(Map.of(
                            "role", "user",
                            "parts", List.of(Map.of("text", prompt))
                    )),
                    "generationConfig", Map.of(
                            "temperature", temperature,
                            "maxOutputTokens", maxOutputTokens
                    )
            );

            JsonNode root = geminiRestClient.post()
                    .uri(uriBuilder -> uriBuilder
                            .path("/v1beta/models/{model}:generateContent")
                            .build(modelName))
                    .header("x-goog-api-key", cfg.apiKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(JsonNode.class);

            if (root == null) {
                return Optional.empty();
            }
            JsonNode textNode = root.path("candidates").path(0).path("content").path("parts").path(0).path("text");
            if (textNode.isMissingNode() || textNode.asText().isBlank()) {
                return Optional.empty();
            }
            return Optional.of(textNode.asText());
        } catch (HttpClientErrorException.TooManyRequests ex) {
            cooldownUntilMs.set(System.currentTimeMillis() + RATE_LIMIT_COOLDOWN_MS);
            log.warn("Model {} hit 429; opening 60s circuit breaker and falling back cleanly", modelName);
            return Optional.empty();
        } catch (Exception ex) {
            String msg = ex.getMessage() == null ? "" : ex.getMessage();
            if (msg.contains("429") || msg.contains("RESOURCE_EXHAUSTED")) {
                cooldownUntilMs.set(System.currentTimeMillis() + RATE_LIMIT_COOLDOWN_MS);
                log.warn("Model {} hit 429; opening 60s circuit breaker and falling back cleanly", modelName);
            } else {
                log.warn("Model {} API call failed, falling back cleanly: {}", modelName, msg);
            }
            return Optional.empty();
        }
    }

    private String buildTripleCommentaryPrompt(BallDto ball) {
        int displayOver = Math.max(0, ball.over() - 1);
        return """
                Return ONLY a raw JSON object {"en":"...","hinglish":"...","hinglishDevanagari":"..."} with no markdown fences.
                Write ONE punchy TV broadcast sentence (strictly 8-14 words) with natural punctuation (!, —, ...) strictly from this ball's data.
                - "en": crisp broadcast English starting with "%d.%d ".
                - "hinglish": energetic Romanized Indian broadcast Hinglish starting with "%d.%d ".
                - "hinglishDevanagari": the EXACT SAME Hinglish sentence written in natural Devanagari Hindi mixed with standard English cricket terms (four, six, cover, yorker, out, dot ball, player names), NO numeric over prefix.
                Do NOT invent any facts not listed below.
                Over %d.%d | Bowler: %s | Batsman: %s | RunsBat: %d | Extras: %d (%s) | Wicket: %s%s
                """.formatted(
                displayOver, ball.ballInOver(),
                displayOver, ball.ballInOver(),
                displayOver, ball.ballInOver(),
                ball.bowler(),
                ball.batsman(),
                ball.runsBat(),
                ball.extrasRuns(),
                ball.extrasType(),
                ball.isWicket(),
                ball.isWicket() ? " (" + ball.wicketType() + ")" : ""
        );
    }

    static String[] parseTripleCommentary(ObjectMapper mapper, String raw, BallDto ball) {
        try {
            String cleaned = raw.trim();
            if (cleaned.startsWith("```")) {
                cleaned = cleaned.replaceAll("^```(?:json)?\\s*", "").replaceAll("\\s*```$", "").trim();
            }
            // Defensively slice outermost JSON object in case Gemma adds brief wrapper text
            int firstBrace = cleaned.indexOf('{');
            int lastBrace = cleaned.lastIndexOf('}');
            if (firstBrace >= 0 && lastBrace > firstBrace) {
                cleaned = cleaned.substring(firstBrace, lastBrace + 1);
            }
            JsonNode node = mapper.readTree(cleaned);
            String en = node.path("en").asText("").trim();
            String hi = node.path("hinglish").asText("").trim();
            String dev = node.path("hinglishDevanagari").asText("").trim();
            String prefix = Math.max(0, ball.over() - 1) + "." + ball.ballInOver() + " ";
            if (en.isEmpty()) {
                en = buildFallbackCommentary(ball);
            } else if (!en.startsWith(prefix)) {
                en = prefix + en;
            }
            if (hi.isEmpty()) {
                hi = buildFallbackHinglishCommentary(ball);
            } else if (!hi.startsWith(prefix)) {
                hi = prefix + hi;
            }
            if (dev.isEmpty()) {
                dev = buildFallbackDevanagariCommentary(ball);
            }
            return new String[]{en, hi, dev};
        } catch (Exception ex) {
            log.warn("Failed to parse EN/Hinglish/Devanagari commentary JSON, using grounded fallback: {}", ex.getMessage());
            return null;
        }
    }

    static String buildFallbackCommentary(BallDto ball) {
        String label = Math.max(0, ball.over() - 1) + "." + ball.ballInOver();
        if (ball.isWicket()) {
            return label + " WICKET! " + ball.bowler() + " strikes — " + ball.batsman()
                    + " is out (" + ball.wicketType() + ")!";
        }
        if (ball.extrasType() == ExtraType.WIDE) {
            return label + " Wide ball from " + ball.bowler() + " — " + ball.extrasRuns() + " extra!";
        }
        if (ball.extrasType() == ExtraType.NO_BALL) {
            return label + " No ball! " + ball.totalRuns() + " run(s) added off " + ball.bowler() + ".";
        }
        return switch (ball.runsBat()) {
            case 6 -> label + " SIX! " + ball.batsman() + " launches " + ball.bowler() + " miles over!";
            case 4 -> label + " FOUR! " + ball.batsman() + " cracks " + ball.bowler() + " to the fence!";
            case 0 -> label + " Dot ball — " + ball.bowler() + " keeps " + ball.batsman() + " quiet.";
            default -> label + " " + ball.batsman() + " tucks " + ball.runsBat() + " run(s) off " + ball.bowler() + ".";
        };
    }

    static String buildFallbackHinglishCommentary(BallDto ball) {
        String label = Math.max(0, ball.over() - 1) + "." + ball.ballInOver();
        if (ball.isWicket()) {
            String dismissal = ball.wicketType() != null ? ball.wicketType().name() : "OUT";
            return label + " ARRE WICKET! " + ball.bowler() + " ne " + ball.batsman()
                    + " ko " + dismissal + " kiya!";
        }
        if (ball.extrasType() == ExtraType.WIDE) {
            return label + " Wide ball! " + ball.bowler() + " ki line bhatki — "
                    + ball.extrasRuns() + " extra!";
        }
        if (ball.extrasType() == ExtraType.NO_BALL) {
            return label + " No ball! " + ball.bowler() + " ki galti — "
                    + ball.totalRuns() + " run mile!";
        }
        if (ball.extrasType() == ExtraType.BYE || ball.extrasType() == ExtraType.LEG_BYE) {
            return label + " Extra " + ball.extrasRuns() + " run — " + ball.batsman()
                    + " ne daud kar chura liya!";
        }
        return switch (ball.runsBat()) {
            case 6 -> label + " DHAMAKEDAR SIX! " + ball.batsman() + " ne " + ball.bowler()
                    + " ko boundary paar bheja!";
            case 4 -> label + " KYA SHOT, FOUR! " + ball.batsman() + " ne " + ball.bowler()
                    + " par chauka jadda!";
            case 0 -> label + " Dot ball — " + ball.bowler() + " ne " + ball.batsman()
                    + " ko bandh rakha!";
            case 1 -> label + " Quick single — " + ball.batsman()
                    + " ne strike rotate kiya!";
            default -> label + " Badiya running — " + ball.batsman() + " ne "
                    + ball.runsBat() + " runs bator liye!";
        };
    }

    static String buildFallbackDevanagariCommentary(BallDto ball) {
        if (ball.isWicket()) {
            String dismissal = ball.wicketType() != null ? ball.wicketType().name() : "out";
            return "अरे wicket! " + ball.bowler() + " ने " + ball.batsman()
                    + " को " + dismissal + " किया!";
        }
        if (ball.extrasType() == ExtraType.WIDE) {
            return "Wide ball! " + ball.bowler() + " की line भटकी — "
                    + ball.extrasRuns() + " extra!";
        }
        if (ball.extrasType() == ExtraType.NO_BALL) {
            return "No ball! " + ball.bowler() + " की गलती — "
                    + ball.totalRuns() + " run मिले!";
        }
        if (ball.extrasType() == ExtraType.BYE || ball.extrasType() == ExtraType.LEG_BYE) {
            return "Extra " + ball.extrasRuns() + " run — " + ball.batsman()
                    + " ने दौड़ कर चुरा लिया!";
        }
        return switch (ball.runsBat()) {
            case 6 -> "धमाकेदार six! " + ball.batsman() + " ने " + ball.bowler()
                    + " को boundary पार भेजा!";
            case 4 -> "क्या shot, four! " + ball.batsman() + " ने " + ball.bowler()
                    + " पर चौका जड़ा!";
            case 0 -> "Dot ball — " + ball.bowler() + " ने " + ball.batsman()
                    + " को बाँध रखा!";
            case 1 -> "Quick single — " + ball.batsman()
                    + " ने strike rotate किया!";
            default -> "बढ़िया running — " + ball.batsman() + " ने "
                    + ball.runsBat() + " runs बटोर लिए!";
        };
    }
}
