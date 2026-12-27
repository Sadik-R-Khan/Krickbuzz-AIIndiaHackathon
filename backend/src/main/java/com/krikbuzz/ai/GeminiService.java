package com.krikbuzz.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.ai.dto.AskHistoryTurn;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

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
            long startMs = System.currentTimeMillis();
            String prompt = buildTripleCommentaryPrompt(ball);
            Optional<String> raw = callModel(commentaryModel, commentaryCooldownUntilMs, prompt, 0.4, 180, true);
            long elapsedMs = System.currentTimeMillis() - startMs;
            if (raw.isPresent()) {
                String[] triple = parseTripleCommentary(objectMapper, raw.get(), ball);
                if (triple != null) {
                    english = triple[0];
                    hinglish = triple[1];
                    devanagari = TtsService.stripOverPrefix(triple[2]);
                    log.info("Commentary generated via {} for seq {} in {}ms", commentaryModel, ball.seq(), elapsedMs);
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
        return askQuestion(matchId, question, List.of());
    }

    public AskResponse askQuestion(String matchId, String question, List<AskHistoryTurn> rawHistory) {
        ScorecardEngine.MatchStatsSnapshot snapshot = matchService.getStatsSnapshot(matchId);
        List<AskHistoryTurn> history = sanitizeHistory(rawHistory);

        if (properties.gemini().hasApiKey()) {
            try {
                String snapshotJson = objectMapper.writeValueAsString(snapshot);
                String historyBlock = formatHistoryBlock(history);
                String prompt = """
                        You are Krikbuzz Live's match stats assistant.
                        Answer the question using ONLY the JSON match stats snapshot and recent conversation history below.
                        Do NOT use outside knowledge. Do NOT guess weather, future winners, external trivia, crowd, career stats, subjective opinions, or anything missing from the JSON.
                        CONVERSATION RULES:
                        - Resolve pronouns and follow-ups (e.g. "is it good?", "what about his economy?", "how many fours did he hit?") using the immediately preceding conversation turn plus current live stats from the JSON snapshot (for example, evaluate a batter's strike rate against T20 scoring rate and the team's current run rate using ONLY real numbers from the snapshot).
                        - NEVER reply with "Hello! The current score is..." or a greeting unless the user's message is genuinely an opening greeting (hi, hello, hey) with NO follow-up question.
                        - If the user sends a genuine standalone greeting ("hi", "hello", "hey") or asks what you can do, reply warmly in 1 short sentence mentioning the current score and inviting them to ask about live match stats (batters, bowlers, run rate, or overs).
                        - If the user asks about a player who is NOT present in the JSON snapshot, explicitly state that the player is not in the current match data — NEVER substitute team score or stats.
                        - For subjective or external questions (e.g. "who is the strongest player", "what is the weather tomorrow", "who will win") or anything missing from the JSON, respond exactly: "I do not have that information in the current match data."

                        MATCH_STATS_SNAPSHOT_JSON:
                        %s

                        RECENT_CONVERSATION_HISTORY:
                        %s

                        QUESTION: %s
                        """.formatted(snapshotJson, historyBlock, question.trim());

                Optional<String> generated = callWithGemmaFallback(
                        "ask",
                        prompt,
                        300,
                        raw -> {
                            String cleaned = stripCodeFences(raw);
                            return cleaned.isBlank() ? Optional.empty() : Optional.of(cleaned);
                        }
                );
                if (generated.isPresent()) {
                    return new AskResponse(generated.get());
                }
            } catch (Exception ex) {
                log.warn("Failed to serialize snapshot or call AI for /ask: {}", ex.getMessage());
            }
        }

        return new AskResponse(AskGrounding.answerFromSnapshot(snapshot, question, history));
    }

    static List<AskHistoryTurn> sanitizeHistory(List<AskHistoryTurn> rawHistory) {
        if (rawHistory == null || rawHistory.isEmpty()) {
            return List.of();
        }
        List<AskHistoryTurn> cleaned = new ArrayList<>();
        for (AskHistoryTurn turn : rawHistory) {
            if (turn == null || turn.text() == null) {
                continue;
            }
            String text = turn.text().replaceAll("\\s+", " ").trim();
            if (text.isEmpty()) {
                continue;
            }
            if (text.length() > 280) {
                text = text.substring(0, 280);
            }
            String role = "assistant".equalsIgnoreCase(turn.role() == null ? "" : turn.role().trim())
                    ? "assistant"
                    : "user";
            cleaned.add(new AskHistoryTurn(role, text));
        }
        if (cleaned.size() > 6) {
            return List.copyOf(cleaned.subList(cleaned.size() - 6, cleaned.size()));
        }
        return List.copyOf(cleaned);
    }

    private static String formatHistoryBlock(List<AskHistoryTurn> history) {
        if (history.isEmpty()) {
            return "(none)";
        }
        StringBuilder sb = new StringBuilder();
        for (AskHistoryTurn turn : history) {
            sb.append(turn.role().toUpperCase(Locale.ROOT)).append(": ").append(turn.text()).append('\n');
        }
        return sb.toString().trim();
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

                Optional<List<String>> parsed = callWithGemmaFallback(
                        "summary(" + lang + ")",
                        prompt,
                        512,
                        raw -> {
                            List<String> list = parseSummaryBullets(raw);
                            return list.size() == 3 ? Optional.of(list) : Optional.empty();
                        }
                );
                if (parsed.isPresent()) {
                    return parsed.get();
                }
            } catch (Exception ex) {
                log.warn("Failed to generate Gemini innings summary ({}), falling back cleanly: {}", lang, ex.getMessage());
            }
        }
        return "hinglish".equals(lang)
                ? AskGrounding.buildHinglishHighlightsFromSnapshot(snapshot)
                : AskGrounding.buildHighlightsFromSnapshot(snapshot);
    }

    static String stripCodeFences(String raw) {
        if (raw == null) {
            return "";
        }
        String cleaned = raw.trim();
        if (cleaned.startsWith("```")) {
            cleaned = cleaned.replaceAll("^```(?:json|text)?\\s*", "")
                    .replaceAll("\\s*```$", "")
                    .trim();
        }
        return cleaned;
    }

    private List<String> parseSummaryBullets(String raw) {
        try {
            String cleaned = stripCodeFences(raw);
            int firstBracket = cleaned.indexOf('[');
            int lastBracket = cleaned.lastIndexOf(']');
            if (firstBracket >= 0 && lastBracket > firstBracket) {
                cleaned = cleaned.substring(firstBracket, lastBracket + 1);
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

        return callWithGemmaFallback("moderation", prompt, 180, GeminiService::parseModerationResult)
                .orElseGet(ModerationResult::allow);
    }

    static Optional<ModerationResult> parseModerationResult(String raw) {
        String text = stripCodeFences(raw).replaceAll("^\"|\"$", "").trim();
        if (text.isEmpty()) {
            return Optional.empty();
        }
        String upper = text.toUpperCase(Locale.ROOT);
        if (upper.startsWith("REJECT")) {
            int colon = text.indexOf(':');
            String reason = colon >= 0 ? text.substring(colon + 1).trim() : "Violates community guidelines";
            return Optional.of(ModerationResult.reject(reason.isEmpty() ? "Violates community guidelines" : reason));
        }
        if (upper.startsWith("ALLOW")) {
            return Optional.of(ModerationResult.allow());
        }
        return Optional.empty();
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

    private <T> Optional<T> callWithGemmaFallback(
            String purpose,
            String prompt,
            int primaryMaxOutputTokens,
            Function<String, Optional<T>> parser
    ) {
        String primaryModel = properties.gemini().model();
        long startMs = System.currentTimeMillis();
        Optional<String> primaryRaw = callModel(
                primaryModel, mainModelCooldownUntilMs, prompt, 0.0, primaryMaxOutputTokens, false);
        if (primaryRaw.isPresent()) {
            Optional<T> parsed = parser.apply(primaryRaw.get());
            if (parsed.isPresent()) {
                log.info("Served {} via primary model {} in {}ms",
                        purpose, primaryModel, System.currentTimeMillis() - startMs);
                return parsed;
            }
            log.warn("Primary model {} returned empty/unparseable {} response; falling back to {}",
                    primaryModel, purpose, commentaryModel);
        }

        if (!commentaryModel.equals(primaryModel)) {
            long fallbackStartMs = System.currentTimeMillis();
            Optional<String> fallbackRaw = callModel(
                    commentaryModel, commentaryCooldownUntilMs, prompt, 0.0, 300, true);
            if (fallbackRaw.isPresent()) {
                Optional<T> parsed = parser.apply(fallbackRaw.get());
                if (parsed.isPresent()) {
                    log.info("Served {} via Gemma 4 fallback {} in {}ms",
                            purpose, commentaryModel, System.currentTimeMillis() - fallbackStartMs);
                    return parsed;
                }
                log.warn("Gemma 4 fallback {} returned empty/unparseable {} response; using local fallback",
                        commentaryModel, purpose);
            }
        }

        log.info("Both {} and {} unavailable for {}; using Tier 3 local fallback",
                primaryModel, commentaryModel, purpose);
        return Optional.empty();
    }

    private Optional<String> callGemini(String prompt, double temperature, int maxOutputTokens) {
        return callModel(properties.gemini().model(), mainModelCooldownUntilMs, prompt, temperature, maxOutputTokens, false);
    }

    private Optional<String> callModel(
            String modelName,
            AtomicLong cooldownUntilMs,
            String prompt,
            double temperature,
            int maxOutputTokens,
            boolean minimalThinking
    ) {
        long now = System.currentTimeMillis();
        long until = cooldownUntilMs.get();
        if (now < until) {
            log.debug("Skipping {} call — 429 circuit breaker active ({}s left)", modelName, (until - now) / 1000L);
            return Optional.empty();
        }
        try {
            AppProperties.Gemini cfg = properties.gemini();
            Map<String, Object> genConfig = new LinkedHashMap<>();
            genConfig.put("temperature", temperature);
            genConfig.put("maxOutputTokens", maxOutputTokens);
            if (minimalThinking) {
                // Disable default thinking tokens on Gemma 4 for ~1s commentary latency
                genConfig.put("thinkingConfig", Map.of("thinkingLevel", "MINIMAL"));
            }
            // Gemma-safe request format: single user content part, no systemInstruction or responseMimeType
            Map<String, Object> body = Map.of(
                    "contents", List.of(Map.of(
                            "role", "user",
                            "parts", List.of(Map.of("text", prompt))
                    )),
                    "generationConfig", genConfig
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
                RULES:
                - NEVER use ALL-CAPS words like FOUR, SIX, WICKET, OUT, CHAUKA, CHHAKKA. Use energetic Title/Sentence case ("What a shot! Four runs!", "Massive six!", "Wicket! Clean bowled!", "अरे वाह! शानदार चौका!").
                - NEVER write "run(s)". Use exact singular/plural ("1 run" vs "2 runs").
                - "en": crisp broadcast English starting with "%d.%d ".
                - "hinglish": energetic Romanized Indian broadcast Hinglish starting with "%d.%d ".
                - "hinglishDevanagari": the EXACT SAME Hinglish sentence in natural Devanagari Hindi mixed with Title/lowercase English cricket terms (four, six, cover, yorker, out, player names), NO numeric over prefix.
                Do NOT invent any facts not listed below.
                Ball seq=%d | Over %d.%d | Bowler: %s | Batsman: %s | RunsBat: %d | Extras: %d (%s) | Wicket: %s%s
                """.formatted(
                displayOver, ball.ballInOver(),
                displayOver, ball.ballInOver(),
                ball.seq(),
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
            String cleaned = stripCodeFences(raw);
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

    private static String pick(long seq, String... options) {
        return options[Math.floorMod((int) seq, options.length)];
    }

    private static String runWord(int count) {
        return count == 1 ? "1 run" : count + " runs";
    }

    private static String humanDismissal(BallDto ball) {
        if (ball.wicketType() == null) return "out";
        return ball.wicketType().name().toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    static String buildFallbackCommentary(BallDto ball) {
        String label = Math.max(0, ball.over() - 1) + "." + ball.ballInOver();
        String bt = ball.batsman();
        String bw = ball.bowler();
        long s = ball.seq();

        if (ball.isWicket()) {
            String d = humanDismissal(ball);
            return label + " " + pick(s,
                    "Wicket! " + bw + " strikes — " + bt + " is " + d + "!",
                    "Huge breakthrough! " + bw + " sends " + bt + " back (" + d + ")!",
                    "Got him! " + bt + " departs " + d + " off " + bw + "!",
                    "Drama out there! " + bw + " gets " + bt + " — " + d + "!"
            );
        }
        // Check ALL extras BEFORE checking runsBat == 0 (fixes 1lb/1b mislabeled as dot ball)
        if (ball.extrasType() == ExtraType.WIDE) {
            return label + " " + pick(s,
                    "Wide ball from " + bw + " — " + runWord(ball.extrasRuns()) + " extra!",
                    bw + " strays down the line — wide, " + runWord(ball.extrasRuns()) + " added!",
                    "Too wide from " + bw + ", umpire signals " + runWord(ball.extrasRuns()) + "!",
                    "Extra gift from " + bw + " — wide costs " + runWord(ball.extrasRuns()) + "."
            );
        }
        if (ball.extrasType() == ExtraType.NO_BALL) {
            return label + " " + pick(s,
                    "No ball! " + bw + " oversteps — " + runWord(ball.totalRuns()) + " added!",
                    "Free hit coming! No ball from " + bw + ", " + runWord(ball.totalRuns()) + " scored!",
                    "Overstepped! " + runWord(ball.totalRuns()) + " on the board from " + bw + "!",
                    "Big error by " + bw + " — no ball gives " + runWord(ball.totalRuns()) + "!"
            );
        }
        if (ball.extrasType() == ExtraType.LEG_BYE) {
            return label + " " + pick(s,
                    "Leg bye! Off the pads of " + bt + " for " + runWord(ball.extrasRuns()) + "!",
                    "Deflected off " + bt + "'s pad — " + runWord(ball.extrasRuns()) + " leg bye!",
                    "Quick leg bye taken by " + bt + " off " + bw + " — " + runWord(ball.extrasRuns()) + ".",
                    "Clips the pad and away — " + runWord(ball.extrasRuns()) + " leg bye!"
            );
        }
        if (ball.extrasType() == ExtraType.BYE) {
            return label + " " + pick(s,
                    "Bye! Past the keeper for " + runWord(ball.extrasRuns()) + "!",
                    "Sneaky bye stolen by " + bt + " — " + runWord(ball.extrasRuns()) + " added!",
                    "Missed everything, " + runWord(ball.extrasRuns()) + " bye off " + bw + ".",
                    "Good hustle — " + runWord(ball.extrasRuns()) + " bye on the board!"
            );
        }
        return switch (ball.runsBat()) {
            case 6 -> label + " " + pick(s,
                    "Massive six! " + bt + " launches " + bw + " high into the stands!",
                    "What a strike! Six runs off " + bw + " by " + bt + "!",
                    "All the way! " + bt + " clears the rope off " + bw + "!",
                    "Clean hit! " + bt + " sends " + bw + " sailing for six!"
            );
            case 4 -> label + " " + pick(s,
                    "What a shot! Four runs as " + bt + " cracks " + bw + "!",
                    "Crisp boundary! " + bt + " finds the fence off " + bw + "!",
                    "Races away for four! Classy timing from " + bt + "!",
                    "Pierced the gap! Four runs off " + bw + " by " + bt + "!"
            );
            case 0 -> label + " " + pick(s,
                    "Dot ball — " + bw + " keeps " + bt + " quiet.",
                    "Solid defence by " + bt + " — no run off " + bw + ".",
                    "Tight line from " + bw + ", straight back for no run.",
                    "Pressure builds! Another dot ball from " + bw + " to " + bt + "."
            );
            case 1 -> label + " " + pick(s,
                    bt + " tucks " + bw + " into the gap for 1 run.",
                    "Smart single — " + bt + " rotates strike off " + bw + ".",
                    "Quick 1 run pushed into mid-wicket by " + bt + ".",
                    "Easy single taken by " + bt + " off " + bw + "."
            );
            default -> label + " " + pick(s,
                    bt + " threads it away for " + runWord(ball.runsBat()) + " off " + bw + "!",
                    "Sharp running! " + bt + " picks up " + runWord(ball.runsBat()) + "!",
                    "Worked neatly into the deep for " + runWord(ball.runsBat()) + " by " + bt + ".",
                    "Good placement by " + bt + " — " + runWord(ball.runsBat()) + " added off " + bw + "!"
            );
        };
    }

    static String buildFallbackHinglishCommentary(BallDto ball) {
        String label = Math.max(0, ball.over() - 1) + "." + ball.ballInOver();
        String bt = ball.batsman();
        String bw = ball.bowler();
        long s = ball.seq();

        if (ball.isWicket()) {
            String d = humanDismissal(ball);
            return label + " " + pick(s,
                    "Arre wicket! " + bw + " ne " + bt + " ko " + d + " kiya!",
                    "Bada jhatka! " + bt + " pavillion wapas — " + d + "!",
                    "Out! " + bw + " ki kamaal ball, " + bt + " chalke gaye!",
                    "Zabardast breakthrough! " + bw + " ne " + bt + " ka wicket udaaya!"
            );
        }
        if (ball.extrasType() == ExtraType.WIDE) {
            return label + " " + pick(s,
                    "Wide ball! " + bw + " ki line bhatki — " + runWord(ball.extrasRuns()) + " extra!",
                    "Bahar daali ball " + bw + " ne — wide, " + runWord(ball.extrasRuns()) + " mila!",
                    "Umpire ke haath khule — wide ball, " + runWord(ball.extrasRuns()) + " extra!",
                    "Galti kar gaye " + bw + " — wide se " + runWord(ball.extrasRuns()) + " free!"
            );
        }
        if (ball.extrasType() == ExtraType.NO_BALL) {
            return label + " " + pick(s,
                    "No ball! " + bw + " ki galti — " + runWord(ball.totalRuns()) + " mile!",
                    "Overstep! " + bw + " se no ball — " + runWord(ball.totalRuns()) + " board par!",
                    "Arre no ball! Ab free hit — " + runWord(ball.totalRuns()) + " jud gaye!",
                    "Line cross kar gaye " + bw + " — " + runWord(ball.totalRuns()) + " extra mile!"
            );
        }
        if (ball.extrasType() == ExtraType.LEG_BYE) {
            return label + " " + pick(s,
                    "Leg bye! Pad se lag kar " + runWord(ball.extrasRuns()) + " mila!",
                    bt + " ke pad se nikal gayi ball — " + runWord(ball.extrasRuns()) + " leg bye!",
                    "Smart running! Pad par lagi aur " + runWord(ball.extrasRuns()) + " leg bye chura liya!",
                    "Halka touch pad par — " + runWord(ball.extrasRuns()) + " leg bye jud gaya!"
            );
        }
        if (ball.extrasType() == ExtraType.BYE) {
            return label + " " + pick(s,
                    "Bye! Keeper ko chhaka kar " + runWord(ball.extrasRuns()) + " mila!",
                    "Tez daud " + bt + " ki — " + runWord(ball.extrasRuns()) + " bye le liya!",
                    "Chupke se " + runWord(ball.extrasRuns()) + " bye chura liya " + bt + " ne!",
                    "Keeper ke peeche se ball gayi — " + runWord(ball.extrasRuns()) + " bye!"
            );
        }
        return switch (ball.runsBat()) {
            case 6 -> label + " " + pick(s,
                    "Dhamakedar six! " + bt + " ne " + bw + " ko boundary paar bheja!",
                    "Arre waah! " + bt + " ka jabardast chhakka " + bw + " par!",
                    "Seedha stand mein! " + bt + " ne lagaya laajawab six!",
                    "Kya power hai! " + bw + " ki ball hawa mein seedha six!"
            );
            case 4 -> label + " " + pick(s,
                    "Kya shot, chauka! " + bt + " ne " + bw + " par four jada!",
                    "Shandaar timing! " + bt + " ki ball boundary line paar, four!",
                    "Gap dhoond liya! " + bt + " ke bat se mast chauka!",
                    "Zabardast boundary! " + bw + " ko nahi chhoda " + bt + " ne!"
            );
            case 0 -> label + " " + pick(s,
                    "Dot ball — " + bw + " ne " + bt + " ko bandh rakha!",
                    "Kasa hua spell " + bw + " ka, koi run nahi!",
                    "Solid defence " + bt + " ka — is ball par dot!",
                    "Dabav badh raha hai — " + bw + " ki ek aur dot ball!"
            );
            case 1 -> label + " " + pick(s,
                    "Quick single — " + bt + " ne strike rotate kiya!",
                    "Halke haath se 1 run — " + bt + " ne scoreboard chalaaya!",
                    "Gap mein push karke " + bt + " ne liya 1 run!",
                    "Badiya single " + bt + " ka " + bw + " ke khilaaf!"
            );
            default -> label + " " + pick(s,
                    "Badiya running — " + bt + " ne " + runWord(ball.runsBat()) + " batore!",
                    "Tez daud " + bt + " ki — " + runWord(ball.runsBat()) + " mil gaye!",
                    "Gap mein maar kar " + runWord(ball.runsBat()) + " nikal liye!",
                    "Kamaal placement " + bt + " ka — " + runWord(ball.runsBat()) + " off " + bw + "!"
            );
        };
    }

    static String buildFallbackDevanagariCommentary(BallDto ball) {
        String bt = ball.batsman();
        String bw = ball.bowler();
        long s = ball.seq();

        if (ball.isWicket()) {
            String d = humanDismissal(ball);
            return pick(s,
                    "अरे wicket! " + bw + " ने " + bt + " को " + d + " किया!",
                    "बड़ा झटका! " + bt + " पवेलियन वापस — " + d + "!",
                    "ओह आउट! " + bw + " की कमाल ball, " + bt + " चलते बने!",
                    "ज़बरदस्त breakthrough! " + bw + " ने " + bt + " का wicket उड़ाया!"
            );
        }
        if (ball.extrasType() == ExtraType.WIDE) {
            return pick(s,
                    "Wide ball! " + bw + " की line भटकी — " + runWord(ball.extrasRuns()) + " extra!",
                    "बाहर डाली ball " + bw + " ने — wide, " + runWord(ball.extrasRuns()) + " मिला!",
                    "Umpire के हाथ खुले — wide ball, " + runWord(ball.extrasRuns()) + " extra!",
                    "गलती कर गए " + bw + " — wide से " + runWord(ball.extrasRuns()) + " free!"
            );
        }
        if (ball.extrasType() == ExtraType.NO_BALL) {
            return pick(s,
                    "No ball! " + bw + " की गलती — " + runWord(ball.totalRuns()) + " मिले!",
                    "Overstep! " + bw + " से no ball — " + runWord(ball.totalRuns()) + " board पर!",
                    "अरे no ball! अब free hit — " + runWord(ball.totalRuns()) + " जुड़ गए!",
                    "Line cross कर गए " + bw + " — " + runWord(ball.totalRuns()) + " extra मिले!"
            );
        }
        if (ball.extrasType() == ExtraType.LEG_BYE) {
            return pick(s,
                    "Leg bye! Pad से लग कर " + runWord(ball.extrasRuns()) + " मिला!",
                    bt + " के pad से निकल गई ball — " + runWord(ball.extrasRuns()) + " leg bye!",
                    "Smart running! Pad पर लगी और " + runWord(ball.extrasRuns()) + " leg bye चुरा लिया!",
                    "हल्का touch pad पर — " + runWord(ball.extrasRuns()) + " leg bye जुड़ गया!"
            );
        }
        if (ball.extrasType() == ExtraType.BYE) {
            return pick(s,
                    "Bye! Keeper को छका कर " + runWord(ball.extrasRuns()) + " मिला!",
                    "तेज़ दौड़ " + bt + " की — " + runWord(ball.extrasRuns()) + " bye ले लिया!",
                    "चुपके से " + runWord(ball.extrasRuns()) + " bye चुरा लिया " + bt + " ने!",
                    "Keeper के पीछे से ball गई — " + runWord(ball.extrasRuns()) + " bye!"
            );
        }
        return switch (ball.runsBat()) {
            case 6 -> pick(s,
                    "धमाकेदार six! " + bt + " ने " + bw + " को boundary पार भेजा!",
                    "अरे वाह! " + bt + " का ज़बरदस्त छक्का " + bw + " पर!",
                    "सीधा stand में! " + bt + " ने लगाया लाजवाब six!",
                    "क्या power है! " + bw + " की ball हवा में सीधा six!"
            );
            case 4 -> pick(s,
                    "क्या shot, चौका! " + bt + " ने " + bw + " पर four जड़ा!",
                    "शानदार timing! " + bt + " की ball boundary पार, four!",
                    "Gap ढूंढ लिया! " + bt + " के bat से मस्त चौका!",
                    "ज़बरदस्त boundary! " + bw + " को नहीं छोड़ा " + bt + " ने!"
            );
            case 0 -> pick(s,
                    "Dot ball — " + bw + " ने " + bt + " को बाँध रखा!",
                    "कसा हुआ spell " + bw + " का, कोई run नहीं!",
                    "Solid defence " + bt + " का — इस ball पर dot!",
                    "दबाव बढ़ रहा है — " + bw + " की एक और dot ball!"
            );
            case 1 -> pick(s,
                    "Quick single — " + bt + " ने strike rotate किया!",
                    "हल्के हाथ से 1 run — " + bt + " ने scoreboard चलाया!",
                    "Gap में push करके " + bt + " ने लिया 1 run!",
                    "बढ़िया single " + bt + " का " + bw + " के खिलाफ!"
            );
            default -> pick(s,
                    "बढ़िया running — " + bt + " ने " + runWord(ball.runsBat()) + " बटोरे!",
                    "तेज़ दौड़ " + bt + " की — " + runWord(ball.runsBat()) + " मिल गए!",
                    "Gap में मार कर " + runWord(ball.runsBat()) + " निकाल लिए!",
                    "कमाल placement " + bt + " का — " + runWord(ball.runsBat()) + " off " + bw + "!"
            );
        };
    }
}
