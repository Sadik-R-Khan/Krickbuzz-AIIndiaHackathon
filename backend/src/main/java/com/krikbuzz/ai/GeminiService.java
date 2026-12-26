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
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

@Service
public class GeminiService {

    private static final Logger log = LoggerFactory.getLogger(GeminiService.class);

    private static final String SUMMARY_CACHE_PREFIX = "krikbuzz:summary:";
    private static final Duration SUMMARY_TTL = Duration.ofMinutes(3);
    private static final Duration EARLY_SUMMARY_TTL = Duration.ofSeconds(15);

    private final RestClient geminiRestClient;
    private final ObjectMapper objectMapper;
    private final AppProperties properties;
    private final MatchService matchService;
    private final MatchHub matchHub;
    private final StringRedisTemplate redisTemplate;

    public GeminiService(
            @Qualifier("geminiRestClient") RestClient geminiRestClient,
            ObjectMapper objectMapper,
            AppProperties properties,
            MatchService matchService,
            MatchHub matchHub,
            StringRedisTemplate redisTemplate
    ) {
        this.geminiRestClient = geminiRestClient;
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.matchService = matchService;
        this.matchHub = matchHub;
        this.redisTemplate = redisTemplate;
    }

    /**
     * Strictly non-blocking async commentary worker fired AFTER DB commit.
     * Generates BOTH English and Desi Hinglish 1-liners strictly from this ball's data only,
     * saves both to DB, and broadcasts { "type": "commentary", "matchId", "seq", "commentary", "commentaryHinglish" }.
     */
    @Async("aiTaskExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onBallRecorded(MatchEvents.BallRecordedEvent event) {
        BallDto ball = event.ball();
        String english = buildFallbackCommentary(ball);
        String hinglish = buildFallbackHinglishCommentary(ball);

        if (properties.gemini().hasApiKey()) {
            String prompt = buildDualCommentaryPrompt(ball);
            Optional<String> raw = callGemini(prompt, 0.25, 240);
            if (raw.isPresent()) {
                String[] pair = parseDualCommentary(raw.get(), ball);
                if (pair != null) {
                    english = pair[0];
                    hinglish = pair[1];
                }
            }
        }

        matchService.saveCommentary(event.matchId(), ball.seq(), english, hinglish);
        matchHub.broadcastEvent(event.matchId(), WsMessages.CommentaryMessage.of(
                event.matchId(), ball.seq(), english, hinglish
        ));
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

    private Optional<String> callGemini(String prompt, double temperature) {
        return callGemini(prompt, temperature, 180);
    }

    private Optional<String> callGemini(String prompt, double temperature, int maxOutputTokens) {
        try {
            AppProperties.Gemini cfg = properties.gemini();
            Map<String, Object> body = Map.of(
                    "contents", List.of(Map.of(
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
                            .queryParam("key", cfg.apiKey())
                            .build(cfg.model()))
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
        } catch (Exception ex) {
            log.warn("Gemini API call failed, falling back cleanly: {}", ex.getMessage());
            return Optional.empty();
        }
    }

    private String buildDualCommentaryPrompt(BallDto ball) {
        int displayOver = Math.max(0, ball.over() - 1);
        return """
                Return ONLY a raw JSON object {"en":"...","hinglish":"..."} with no markdown fences.
                Write ONE energetic cricket commentary line (max 20 words each) strictly from this ball's data only.
                - "en": crisp Pro Broadcast English starting with "%d.%d ".
                - "hinglish": authentic, energetic Indian TV broadcast Desi Hinglish (Roman script) starting with "%d.%d ".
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

    private String[] parseDualCommentary(String raw, BallDto ball) {
        try {
            String cleaned = raw.trim();
            if (cleaned.startsWith("```")) {
                cleaned = cleaned.replaceAll("^```(?:json)?\\s*", "").replaceAll("\\s*```$", "").trim();
            }
            JsonNode node = objectMapper.readTree(cleaned);
            String en = node.path("en").asText("").trim();
            String hi = node.path("hinglish").asText("").trim();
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
            return new String[]{en, hi};
        } catch (Exception ex) {
            log.warn("Failed to parse dual EN/Hinglish commentary JSON, using grounded fallback: {}", ex.getMessage());
            return null;
        }
    }

    private String buildFallbackCommentary(BallDto ball) {
        String label = Math.max(0, ball.over() - 1) + "." + ball.ballInOver();
        if (ball.isWicket()) {
            return label + " WICKET! " + ball.bowler() + " dismisses " + ball.batsman()
                    + " (" + ball.wicketType() + ").";
        }
        if (ball.extrasType() == ExtraType.WIDE) {
            return label + " Wide ball from " + ball.bowler() + ", " + ball.extrasRuns() + " extra run(s).";
        }
        if (ball.extrasType() == ExtraType.NO_BALL) {
            return label + " No ball from " + ball.bowler() + ", " + ball.totalRuns() + " run(s) added.";
        }
        return switch (ball.runsBat()) {
            case 6 -> label + " SIX! " + ball.batsman() + " sends " + ball.bowler() + " over the boundary!";
            case 4 -> label + " FOUR! " + ball.batsman() + " finds the fence off " + ball.bowler() + ".";
            case 0 -> label + " Dot ball — " + ball.bowler() + " keeps it tight to " + ball.batsman() + ".";
            default -> label + " " + ball.batsman() + " takes " + ball.runsBat() + " run(s) off " + ball.bowler() + ".";
        };
    }

    static String buildFallbackHinglishCommentary(BallDto ball) {
        String label = Math.max(0, ball.over() - 1) + "." + ball.ballInOver();
        if (ball.isWicket()) {
            String dismissal = ball.wicketType() != null ? ball.wicketType().name() : "OUT";
            return label + " ARRE WICKET! " + ball.bowler() + " ne " + ball.batsman()
                    + " ko chalta kiya (" + dismissal + ") — stadium mein hungama!";
        }
        if (ball.extrasType() == ExtraType.WIDE) {
            return label + " Wide ball! " + ball.bowler() + " bhatke line se, "
                    + ball.extrasRuns() + " extra run mila.";
        }
        if (ball.extrasType() == ExtraType.NO_BALL) {
            return label + " No ball! " + ball.bowler() + " ki galti, "
                    + ball.totalRuns() + " run khate mein jude.";
        }
        if (ball.extrasType() == ExtraType.BYE || ball.extrasType() == ExtraType.LEG_BYE) {
            return label + " Extra " + ball.extrasRuns() + " run ("
                    + ball.extrasType().name().toLowerCase(Locale.ROOT).replace('_', ' ')
                    + ") — " + ball.batsman() + " ne daud kar chura liya!";
        }
        return switch (ball.runsBat()) {
            case 6 -> label + " DHAMAKEDAR CHHAKKA! " + ball.batsman() + " ne " + ball.bowler()
                    + " ki gend ko seedha boundary ke paar pahuncha diya!";
            case 4 -> label + " KYA SHOT, CHAUKA! " + ball.batsman() + " ne " + ball.bowler()
                    + " par zabardast boundary jaddi!";
            case 0 -> label + " Dot ball — " + ball.bowler() + " ka tight spell jaari, "
                    + ball.batsman() + " ko bandh kar rakha.";
            case 1 -> label + " Halka haath se single — " + ball.batsman()
                    + " ne strike rotate kiya " + ball.bowler() + " ke khilaaf.";
            default -> label + " " + ball.batsman() + " ne " + ball.bowler()
                    + " par badiya daud laga kar " + ball.runsBat() + " runs bator liye!";
        };
    }
}
