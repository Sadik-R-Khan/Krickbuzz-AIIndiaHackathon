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
import com.krikbuzz.match.dto.BallDto;
import com.krikbuzz.ws.MatchHub;
import com.krikbuzz.ws.WsMessages;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

@Service
public class GeminiService {

    private static final Logger log = LoggerFactory.getLogger(GeminiService.class);

    private final RestClient geminiRestClient;
    private final ObjectMapper objectMapper;
    private final AppProperties properties;
    private final MatchService matchService;
    private final MatchHub matchHub;

    public GeminiService(
            @Qualifier("geminiRestClient") RestClient geminiRestClient,
            ObjectMapper objectMapper,
            AppProperties properties,
            MatchService matchService,
            MatchHub matchHub
    ) {
        this.geminiRestClient = geminiRestClient;
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.matchService = matchService;
        this.matchHub = matchHub;
    }

    /**
     * Strictly non-blocking async commentary worker fired AFTER DB commit.
     * Generates 1 line strictly from this ball's data only, saves to DB,
     * and broadcasts { "type": "commentary", "matchId", "seq", "commentary" }.
     */
    @Async("aiTaskExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onBallRecorded(MatchEvents.BallRecordedEvent event) {
        BallDto ball = event.ball();
        String commentary;

        if (properties.gemini().hasApiKey()) {
            String prompt = buildCommentaryPrompt(ball);
            commentary = callGemini(prompt, 0.2).map(String::trim)
                    .filter(s -> !s.isBlank())
                    .orElseGet(() -> buildFallbackCommentary(ball));
        } else {
            commentary = buildFallbackCommentary(ball);
        }

        matchService.saveCommentary(event.matchId(), ball.seq(), commentary);
        matchHub.broadcastEvent(event.matchId(), WsMessages.CommentaryMessage.of(
                event.matchId(), ball.seq(), commentary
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
        try {
            AppProperties.Gemini cfg = properties.gemini();
            Map<String, Object> body = Map.of(
                    "contents", List.of(Map.of(
                            "parts", List.of(Map.of("text", prompt))
                    )),
                    "generationConfig", Map.of(
                            "temperature", temperature,
                            "maxOutputTokens", 180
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

    private String buildCommentaryPrompt(BallDto ball) {
        return """
                Write ONE energetic cricket commentary line (max 20 words) strictly from this ball's data only.
                Do NOT invent any facts not listed below.
                Over %d.%d | Bowler: %s | Batsman: %s | RunsBat: %d | Extras: %d (%s) | Wicket: %s%s
                """.formatted(
                ball.over(),
                ball.ballInOver(),
                ball.bowler(),
                ball.batsman(),
                ball.runsBat(),
                ball.extrasRuns(),
                ball.extrasType(),
                ball.isWicket(),
                ball.isWicket() ? " (" + ball.wicketType() + ")" : ""
        );
    }

    private String buildFallbackCommentary(BallDto ball) {
        String label = ball.over() + "." + ball.ballInOver();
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
}
