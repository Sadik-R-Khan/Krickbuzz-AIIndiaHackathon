package com.krikbuzz.prediction;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.common.ApiException;
import com.krikbuzz.match.Match;
import com.krikbuzz.match.MatchEvents;
import com.krikbuzz.match.MatchService;
import com.krikbuzz.match.MatchStatus;
import com.krikbuzz.prediction.dto.LeaderboardEntryDto;
import com.krikbuzz.prediction.dto.LeaderboardHistoryDto;
import com.krikbuzz.prediction.dto.PredictionDto;
import com.krikbuzz.prediction.dto.SubmitPredictionRequest;
import com.krikbuzz.ws.MatchHub;
import com.krikbuzz.ws.WsMessages;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
public class PredictionService {

    private static final Logger log = LoggerFactory.getLogger(PredictionService.class);
    private static final TypeReference<List<LeaderboardEntryDto>> ENTRIES_TYPE = new TypeReference<>() {};

    private final PredictionRepository predictionRepository;
    private final LeaderboardHistoryRepository historyRepository;
    private final MatchService matchService;
    private final MatchHub matchHub;
    private final ObjectMapper objectMapper;

    public PredictionService(
            PredictionRepository predictionRepository,
            LeaderboardHistoryRepository historyRepository,
            MatchService matchService,
            MatchHub matchHub,
            ObjectMapper objectMapper
    ) {
        this.predictionRepository = predictionRepository;
        this.historyRepository = historyRepository;
        this.matchService = matchService;
        this.matchHub = matchHub;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public PredictionDto submitPrediction(String matchId, UUID userId, SubmitPredictionRequest request) {
        Match match = matchService.findMatch(matchId);
        if (!PredictionScorer.isValidBucket(request.bucket())) {
            throw ApiException.badRequest("bucket must be one of: 0-5, 6-10, 11+");
        }
        String bucket = request.bucket().trim();
        int innings = request.innings();
        int over = request.over();

        if (match.getStatus() == MatchStatus.COMPLETED) {
            throw ApiException.conflict("Match is already completed; predictions are locked");
        }
        if (innings != match.getCurrentInnings()) {
            throw ApiException.conflict("Predictions are only allowed for current innings (" + match.getCurrentInnings() + ")");
        }
        if (over < 1 || over > match.getOversLimit()) {
            throw ApiException.conflict("over must be between 1 and " + match.getOversLimit());
        }
        if (matchService.hasBallInOver(matchId, match.getGameNumber(), innings, over)) {
            throw ApiException.conflict("Over " + over + " has already started; predictions are locked");
        }
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        int inserted = predictionRepository.insertIfAbsent(
                id, matchId, userId, match.getGameNumber(), innings, over, bucket, now
        );
        if (inserted == 0) {
            throw ApiException.conflict("You already submitted a prediction for innings " + innings + " over " + over);
        }

        return new PredictionDto(
                id, matchId, userId, innings, over, bucket,
                null, null, PredictionStatus.PENDING, 0, now, null
        );
    }

    @Transactional(readOnly = true)
    public List<PredictionDto> getUserPredictions(String matchId, UUID userId) {
        matchService.findMatch(matchId);
        return predictionRepository.findByMatchIdAndUserIdOrderByCreatedAtDesc(matchId, userId)
                .stream()
                .map(PredictionDto::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<LeaderboardEntryDto> getLeaderboard(String matchId) {
        matchService.findMatch(matchId);
        List<PredictionRepository.LeaderboardRow> rows = predictionRepository.findLeaderboard(matchId);
        List<LeaderboardEntryDto> result = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            PredictionRepository.LeaderboardRow r = rows.get(i);
            result.add(new LeaderboardEntryDto(
                    i + 1,
                    r.getUserId(),
                    r.getName(),
                    r.getTotalPoints(),
                    r.getSettledCount(),
                    r.getCorrectCount()
            ));
        }
        return result;
    }

    @Transactional(readOnly = true)
    public List<LeaderboardHistoryDto> getLeaderboardHistory(String matchId) {
        matchService.findMatch(matchId);
        List<LeaderboardHistory> rows = historyRepository.findTop15ByMatchIdOrderByCompletedAtDescIdDesc(matchId);
        List<LeaderboardHistoryDto> result = new ArrayList<>(rows.size());
        for (LeaderboardHistory row : rows) {
            List<LeaderboardEntryDto> entries = parseEntries(row.getEntriesJson());
            result.add(new LeaderboardHistoryDto(
                    row.getId(),
                    row.getMatchNumber(),
                    row.getMatchSummary(),
                    row.getCompletedAt(),
                    entries
            ));
        }
        return result;
    }

    /**
     * Archives the finished match's leaderboard (when at least 1 participant exists),
     * enforces the 15-match retention cap, clears active predictions so live standings
     * reset to [] for the new match, and broadcasts the empty leaderboard via WebSocket/PubSub.
     */
    @Transactional
    public void archiveAndResetLeaderboard(String matchId, String matchSummary) {
        List<LeaderboardEntryDto> entries = getLeaderboard(matchId);
        if (!entries.isEmpty()) {
            try {
                int nextMatchNumber = historyRepository.findMaxMatchNumber(matchId) + 1;
                String safeSummary = (matchSummary == null || matchSummary.isBlank())
                        ? "Completed match #" + nextMatchNumber
                        : (matchSummary.length() > 255 ? matchSummary.substring(0, 255) : matchSummary);
                String entriesJson = objectMapper.writeValueAsString(entries);
                historyRepository.save(new LeaderboardHistory(
                        matchId, nextMatchNumber, safeSummary, Instant.now(), entriesJson
                ));
                historyRepository.flush();
                historyRepository.pruneOlderThanLatest15(matchId);
            } catch (Exception ex) {
                log.error("Failed to archive leaderboard history for match {}: {}", matchId, ex.getMessage());
            }
        }

        predictionRepository.deleteByMatchId(matchId);
        matchHub.broadcastEvent(matchId, WsMessages.LeaderboardWsMessage.of(matchId, List.of()));
    }

    @Order(10)
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onOverCompleted(MatchEvents.OverCompletedEvent event) {
        List<Prediction> pending = predictionRepository.findByMatchIdAndGameNumberAndStatusAndInningsAndOver(
                event.matchId(), event.gameNumber(), PredictionStatus.PENDING, event.innings(), event.completedOver()
        );
        if (pending.isEmpty()) {
            return;
        }
        String actualBucket = PredictionScorer.bucketForRuns(event.totalRunsInOver());
        Instant now = Instant.now();
        for (Prediction p : pending) {
            int points = PredictionScorer.score(p.getBucket(), actualBucket);
            p.settle(event.totalRunsInOver(), actualBucket, points, now);
        }
        predictionRepository.saveAll(pending);

        List<LeaderboardEntryDto> leaderboard = getLeaderboard(event.matchId());
        matchHub.broadcastEvent(event.matchId(), WsMessages.LeaderboardWsMessage.of(event.matchId(), leaderboard));
    }

    @Order(20)
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onMatchRolledOver(MatchEvents.MatchRolledOverEvent event) {
        archiveAndResetLeaderboard(event.matchId(), event.matchSummary());
    }

    private List<LeaderboardEntryDto> parseEntries(String json) {
        try {
            return objectMapper.readValue(json, ENTRIES_TYPE);
        } catch (Exception ex) {
            log.warn("Failed to parse archived leaderboard entries JSON: {}", ex.getMessage());
            return List.of();
        }
    }
}
