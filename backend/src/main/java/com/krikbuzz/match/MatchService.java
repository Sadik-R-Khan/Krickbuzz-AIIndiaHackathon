package com.krikbuzz.match;

import com.krikbuzz.ai.AskGrounding;
import com.krikbuzz.common.ApiException;
import com.krikbuzz.match.dto.BallDto;
import com.krikbuzz.match.dto.BallsResponse;
import com.krikbuzz.match.dto.BatterLineDto;
import com.krikbuzz.match.dto.BowlerLineDto;
import com.krikbuzz.match.dto.CompactScorecardDto;
import com.krikbuzz.match.dto.MatchDetailDto;
import com.krikbuzz.match.dto.MatchSummaryDto;
import com.krikbuzz.match.dto.RecordBallRequest;
import com.krikbuzz.match.dto.ScorecardDto;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

@Service
public class MatchService {

    public static final String DEMO_MATCH_ID = "demo";

    private static final List<String> IND_BATTERS = List.of(
            "R. Sharma", "Y. Jaiswal", "V. Kohli", "S. Yadav", "H. Pandya",
            "R. Pant", "R. Jadeja", "A. Patel", "J. Bumrah", "A. Singh", "K. Yadav"
    );
    private static final List<String> IND_BOWLERS = List.of(
            "J. Bumrah", "A. Singh", "H. Pandya", "R. Jadeja", "K. Yadav", "A. Patel"
    );
    private static final List<String> AUS_BATTERS = List.of(
            "T. Head", "M. Marsh", "S. Smith", "G. Maxwell", "M. Stoinis",
            "J. Inglis", "T. David", "P. Cummins", "M. Starc", "A. Zampa", "J. Hazlewood"
    );
    private static final List<String> AUS_BOWLERS = List.of(
            "M. Starc", "J. Hazlewood", "P. Cummins", "A. Zampa", "G. Maxwell", "M. Stoinis"
    );

    private final MatchRepository matchRepository;
    private final BallRepository ballRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final Random random = new Random();

    public MatchService(
            MatchRepository matchRepository,
            BallRepository ballRepository,
            ApplicationEventPublisher eventPublisher
    ) {
        this.matchRepository = matchRepository;
        this.ballRepository = ballRepository;
        this.eventPublisher = eventPublisher;
    }

    @Transactional(readOnly = true)
    public List<MatchSummaryDto> listMatches() {
        return matchRepository.findAllByOrderByCreatedAtAsc().stream()
                .map(match -> {
                    CompactScorecardDto compact = buildScorecard(match).toCompact();
                    return new MatchSummaryDto(
                            match.getId(),
                            match.getTitle(),
                            match.getTeamA(),
                            match.getTeamB(),
                            match.getVenue(),
                            match.getOversLimit(),
                            match.getStatus(),
                            match.getCurrentInnings(),
                            match.getTargetRuns(),
                            match.getWinner(),
                            match.getLastSeq(),
                            compact,
                            match.getCreatedAt()
                    );
                })
                .toList();
    }

    @Transactional(readOnly = true)
    public MatchDetailDto getMatchDetail(String matchId) {
        Match match = findMatch(matchId);
        ScorecardDto scorecard = buildScorecard(match);
        return new MatchDetailDto(
                match.getId(),
                match.getTitle(),
                match.getTeamA(),
                match.getTeamB(),
                match.getVenue(),
                match.getOversLimit(),
                match.getStatus(),
                match.getCurrentInnings(),
                match.getTargetRuns(),
                match.getWinner(),
                match.getLastSeq(),
                scorecard,
                match.getCreatedAt(),
                match.getUpdatedAt()
        );
    }

    @Transactional(readOnly = true)
    public ScorecardDto getScorecard(String matchId) {
        return buildScorecard(findMatch(matchId));
    }

    @Transactional(readOnly = true)
    public ScorecardEngine.MatchStatsSnapshot getStatsSnapshot(String matchId) {
        Match match = findMatch(matchId);
        List<Ball> balls = ballRepository.findByMatchIdAndGameNumberOrderBySeqAsc(matchId, match.getGameNumber());
        return ScorecardEngine.buildSnapshot(toMeta(match), balls.stream().map(ScorecardEngine.BallSnapshot::from).toList());
    }

    @Transactional(readOnly = true)
    public AskGrounding.InningsSummarySnapshot getInningsSummarySnapshot(String matchId) {
        Match match = findMatch(matchId);
        int gameNumber = match.getGameNumber();
        int innings = match.getCurrentInnings();
        List<Ball> gameBalls = ballRepository.findByMatchIdAndGameNumberOrderBySeqAsc(matchId, gameNumber);
        ScorecardDto card = buildScorecard(match, gameBalls);

        var activeInnings = card.innings().stream()
                .filter(i -> i.inningsNumber() == innings)
                .findFirst()
                .orElse(null);

        String teamBatting = innings == 2 ? match.getTeamB() : match.getTeamA();
        int runs = activeInnings != null ? activeInnings.runs() : 0;
        int wickets = activeInnings != null ? activeInnings.wickets() : 0;
        int legalBalls = activeInnings != null ? activeInnings.legalBalls() : 0;
        int completedOvers = legalBalls / 6;
        String overs = activeInnings != null ? activeInnings.overs() : "0.0";
        double crr = activeInnings != null ? activeInnings.runRate() : 0.0;
        Integer targetRuns = match.getTargetRuns();
        Double rrr = activeInnings != null ? activeInnings.requiredRunRate() : null;
        Integer runsNeeded = targetRuns != null ? Math.max(0, targetRuns - runs) : null;
        Integer ballsRemaining = targetRuns != null ? Math.max(0, match.getOversLimit() * 6 - legalBalls) : null;

        // Last up to 3 overs in active (gameNumber, innings)
        int maxOver = 0;
        for (Ball b : gameBalls) {
            if (b.getInnings() == innings && b.getOver() > maxOver) {
                maxOver = b.getOver();
            }
        }
        int minOver = maxOver > 0 ? Math.max(1, maxOver - 2) : 0;
        int last3Runs = 0;
        int last3Wickets = 0;
        for (Ball b : gameBalls) {
            if (b.getInnings() == innings && maxOver > 0 && b.getOver() >= minOver && b.getOver() <= maxOver) {
                last3Runs += b.totalRuns();
                if (b.isWicket()) {
                    last3Wickets++;
                }
            }
        }
        String last3Range = maxOver == 0
                ? ""
                : (minOver == maxOver ? "Over " + maxOver : "Overs " + minOver + "-" + maxOver);

        BatterLineDto topBatter = activeInnings == null ? null : activeInnings.batters().stream()
                .sorted(Comparator.comparingInt(BatterLineDto::runs).reversed()
                        .thenComparingInt(BatterLineDto::balls)
                        .thenComparing(BatterLineDto::name))
                .findFirst()
                .orElse(null);

        BowlerLineDto bestBowler = activeInnings == null ? null : activeInnings.bowlers().stream()
                .sorted(Comparator.comparingInt(BowlerLineDto::wickets).reversed()
                        .thenComparingInt(BowlerLineDto::runsConceded)
                        .thenComparing(BowlerLineDto::name))
                .findFirst()
                .orElse(null);

        long generatedAtSeq = gameBalls.isEmpty()
                ? match.getLastSeq()
                : gameBalls.get(gameBalls.size() - 1).getSeq();

        return new AskGrounding.InningsSummarySnapshot(
                match.getId(),
                gameNumber,
                innings,
                teamBatting,
                runs,
                wickets,
                legalBalls,
                completedOvers,
                overs,
                crr,
                targetRuns,
                rrr,
                runsNeeded,
                ballsRemaining,
                last3Runs,
                last3Wickets,
                last3Range,
                topBatter != null ? topBatter.name() : null,
                topBatter != null ? topBatter.runs() : 0,
                topBatter != null ? topBatter.balls() : 0,
                bestBowler != null ? bestBowler.name() : null,
                bestBowler != null ? bestBowler.wickets() : 0,
                bestBowler != null ? bestBowler.runsConceded() : 0,
                bestBowler != null ? bestBowler.overs() : "0.0",
                generatedAtSeq
        );
    }

    public record ReplayData(
            List<BallDto> balls,
            Map<Long, CompactScorecardDto> scorecardsBySeq,
            CompactScorecardDto activeScorecard
    ) {}

    @Transactional(readOnly = true)
    public BallsResponse getBallsSince(String matchId, long since) {
        Match match = findMatch(matchId);
        List<Ball> rows;
        if (since <= 0L) {
            // Fresh load: return ONLY active game_number balls (never mix prior finished games)
            rows = ballRepository.findByMatchIdAndGameNumberOrderBySeqAsc(matchId, match.getGameNumber());
        } else {
            // Incremental catch-up / reconnect: return retained balls with seq > since
            rows = ballRepository.findByMatchIdAndSeqGreaterThanOrderBySeqAsc(matchId, since);
        }
        List<BallDto> balls = rows.stream()
                .map(BallDto::from)
                .toList();
        return new BallsResponse(balls);
    }

    @Transactional(readOnly = true)
    public List<BallDto> getBallsSincePaged(String matchId, long since, int limit) {
        Match match = findMatch(matchId);
        int clamped = Math.max(1, Math.min(limit, 500));
        List<Ball> rows;
        if (since <= 0L) {
            rows = ballRepository.findByMatchIdAndGameNumberAndSeqGreaterThanOrderBySeqAsc(
                    matchId, match.getGameNumber(), 0L, PageRequest.of(0, clamped));
        } else {
            rows = ballRepository.findByMatchIdAndSeqGreaterThanOrderBySeqAsc(
                    matchId, since, PageRequest.of(0, clamped));
        }
        return rows.stream().map(BallDto::from).toList();
    }

    @Transactional(readOnly = true)
    public ReplayData getReplayData(String matchId, long since) {
        Match match = findMatch(matchId);
        List<Ball> rows;
        if (since <= 0L) {
            rows = ballRepository.findByMatchIdAndGameNumberOrderBySeqAsc(matchId, match.getGameNumber());
        } else {
            rows = ballRepository.findByMatchIdAndSeqGreaterThanOrderBySeqAsc(matchId, since);
        }

        CompactScorecardDto activeScorecard = buildScorecard(match).toCompact();
        Map<Long, CompactScorecardDto> scorecardsBySeq = new HashMap<>();

        if (!rows.isEmpty()) {
            // Compute exact per-game scorecards so old-game balls never receive the new game's scorecard
            Map<Integer, List<Ball>> byGame = new LinkedHashMap<>();
            for (Ball b : rows) {
                byGame.computeIfAbsent(b.getGameNumber(), k -> new ArrayList<>()).add(b);
            }
            for (Map.Entry<Integer, List<Ball>> entry : byGame.entrySet()) {
                int gameNumber = entry.getKey();
                List<Ball> fullGameBalls = ballRepository.findByMatchIdAndGameNumberOrderBySeqAsc(matchId, gameNumber);
                List<ScorecardEngine.BallSnapshot> allSnaps = fullGameBalls.stream()
                        .map(ScorecardEngine.BallSnapshot::from)
                        .toList();
                ScorecardEngine.MatchMeta meta = new ScorecardEngine.MatchMeta(
                        match.getId(),
                        match.getTeamA(),
                        match.getTeamB(),
                        match.getOversLimit(),
                        gameNumber == match.getGameNumber() ? match.getStatus() : MatchStatus.COMPLETED,
                        gameNumber == match.getGameNumber() ? match.getCurrentInnings() : 2,
                        gameNumber == match.getGameNumber() ? match.getTargetRuns() : null,
                        gameNumber == match.getGameNumber() ? match.getWinner() : null,
                        match.getLastSeq()
                );
                CompactScorecardDto gameCard = ScorecardEngine.compute(meta, allSnaps).toCompact();
                for (Ball b : entry.getValue()) {
                    scorecardsBySeq.put(b.getSeq(), gameCard);
                }
            }
        }

        List<BallDto> dtos = rows.stream().map(BallDto::from).toList();
        return new ReplayData(dtos, scorecardsBySeq, activeScorecard);
    }

    @Transactional(readOnly = true)
    public boolean hasBallInOver(String matchId, int gameNumber, int innings, int over) {
        return ballRepository.existsByMatchIdAndGameNumberAndInningsAndOver(matchId, gameNumber, innings, over);
    }

    /**
     * Immediately simulates, persists, and broadcasts 1 realistic ball for matchId.
     */
    @Transactional
    public BallDto simulateOneBall(String matchId) {
        return simulateOneBall(matchId, true);
    }

    @Transactional
    public BallDto simulateOneBall(String matchId, boolean allowAi) {
        Match match = matchRepository.findByIdForUpdate(matchId)
                .orElseThrow(() -> ApiException.notFound("Match not found: " + matchId));

        if (match.getStatus() == MatchStatus.COMPLETED) {
            if (DEMO_MATCH_ID.equals(match.getId())) {
                match.resetForNewGame(Instant.now());
                matchRepository.save(match);
            } else {
                throw ApiException.badRequest("Match is already completed");
            }
        }

        List<Ball> gameBalls = ballRepository.findByMatchIdAndGameNumberOrderBySeqAsc(matchId, match.getGameNumber());
        RecordBallRequest nextBall = generateRealisticBall(match.getCurrentInnings(), gameBalls);
        return recordBallWithLockedMatch(match, gameBalls, nextBall, null, true, false, allowAi);
    }

    @Transactional
    public BallDto recordBall(String matchId, RecordBallRequest request) {
        return recordBallInternal(matchId, request, null, true);
    }

    @Transactional
    public BallDto recordBallInternal(String matchId, RecordBallRequest request, String commentary, boolean publishEvents) {
        Match match = matchRepository.findByIdForUpdate(matchId)
                .orElseThrow(() -> ApiException.notFound("Match not found: " + matchId));

        if (match.getStatus() == MatchStatus.COMPLETED) {
            throw ApiException.badRequest("Match is already completed");
        }
        List<Ball> gameBalls = ballRepository.findByMatchIdAndGameNumberOrderBySeqAsc(matchId, match.getGameNumber());
        return recordBallWithLockedMatch(match, gameBalls, request, commentary, publishEvents, true, true);
    }

    private BallDto recordBallWithLockedMatch(
            Match match,
            List<Ball> gameBalls,
            RecordBallRequest request,
            String precomputedCommentary,
            boolean publishEvents,
            boolean enforceManualLegality,
            boolean allowAi
    ) {
        validateBallRequest(request);
        if (enforceManualLegality) {
            validateManualBallLegality(match, gameBalls, request);
        }

        Instant now = Instant.now();
        if (match.getStatus() == MatchStatus.UPCOMING || match.getStatus() == MatchStatus.INNINGS_BREAK) {
            match.setStatus(MatchStatus.LIVE, now);
        }

        int innings = match.getCurrentInnings();
        int legalBallsInInnings = 0;
        for (Ball b : gameBalls) {
            if (b.getInnings() == innings && b.isLegal()) {
                legalBallsInInnings++;
            }
        }

        ExtraType extraType = request.extrasType();
        boolean isLegal = extraType.isLegalDelivery();
        int over = (legalBallsInInnings / 6) + 1; // 1-indexed overs
        int ballInOver = (legalBallsInInnings % 6) + 1;
        long seq = match.consumeNextSeq(now);

        Ball ball = new Ball(
                UUID.randomUUID(),
                match.getId(),
                match.getGameNumber(),
                seq,
                innings,
                over,
                ballInOver,
                request.batsman().trim(),
                request.nonStriker().trim(),
                request.bowler().trim(),
                request.runsBat(),
                request.extrasRuns(),
                extraType,
                isLegal,
                request.isWicket(),
                request.isWicket() ? (request.wicketType() == null ? WicketType.BOWLED : request.wicketType()) : null,
                request.isWicket() ? defaultDismissed(request) : null,
                request.isWicket() ? blankToNull(request.fielder()) : null,
                precomputedCommentary,
                now
        );
        ballRepository.save(ball);

        List<Ball> updatedBalls = new ArrayList<>(gameBalls);
        updatedBalls.add(ball);

        int newLegalBalls = legalBallsInInnings + (isLegal ? 1 : 0);
        boolean overCompleted = isLegal && newLegalBalls % 6 == 0;
        int maxLegalBalls = match.getOversLimit() * 6;

        ScorecardDto scorecardBeforeTransition = buildScorecard(match, updatedBalls);
        var currentInningsCard = scorecardBeforeTransition.innings().stream()
                .filter(i -> i.inningsNumber() == innings)
                .findFirst()
                .orElseThrow();

        boolean inningsEnded = false;
        int finishedGameNumber = match.getGameNumber();
        String rolledOverSummary = null;
        if (innings == 1) {
            if (currentInningsCard.wickets() >= 10 || newLegalBalls >= maxLegalBalls) {
                match.startSecondInnings(currentInningsCard.runs() + 1, now);
                inningsEnded = true;
            }
        } else {
            int target = match.getTargetRuns() != null ? match.getTargetRuns() : scorecardBeforeTransition.innings().get(0).runs() + 1;
            if (currentInningsCard.runs() >= target || currentInningsCard.wickets() >= 10 || newLegalBalls >= maxLegalBalls) {
                inningsEnded = true;
                String winner;
                String margin;
                if (currentInningsCard.runs() >= target) {
                    winner = match.getTeamB();
                    int wicketsLeft = Math.max(1, 10 - currentInningsCard.wickets());
                    margin = match.getTeamB() + " won by " + wicketsLeft + " wicket" + (wicketsLeft == 1 ? "" : "s");
                } else if (currentInningsCard.runs() == target - 1) {
                    winner = "TIE";
                    margin = "Match tied";
                } else {
                    winner = match.getTeamA();
                    int runsDiff = Math.max(1, (target - 1) - currentInningsCard.runs());
                    margin = match.getTeamA() + " won by " + runsDiff + " run" + (runsDiff == 1 ? "" : "s");
                }
                if (DEMO_MATCH_ID.equals(match.getId())) {
                    var inn1 = scorecardBeforeTransition.innings().get(0);
                    rolledOverSummary = String.format(
                            "%s %d/%d vs %s %d/%d • %s",
                            match.getTeamA(), inn1.runs(), inn1.wickets(),
                            match.getTeamB(), currentInningsCard.runs(), currentInningsCard.wickets(),
                            margin
                    );
                    // Always-live demo match: loop back to innings 1 without ever resetting nextSeq,
                    // retaining only current game N and immediately preceding game N - 1.
                    match.resetForNewGame(now);
                    int minRetainedGame = match.getGameNumber() - 1;
                    if (minRetainedGame > 1) {
                        ballRepository.deleteOldGames(match.getId(), minRetainedGame);
                    }
                } else {
                    match.complete(winner, now);
                }
            }
        }

        matchRepository.save(match);

        BallDto ballDto = BallDto.from(ball);
        CompactScorecardDto compactScorecard = new CompactScorecardDto(
                currentInningsCard.runs(),
                currentInningsCard.wickets(),
                currentInningsCard.overs(),
                currentInningsCard.runRate(),
                currentInningsCard.legalBalls(),
                innings,
                match.getTargetRuns(),
                match.getWinner()
        );

        if (publishEvents) {
            eventPublisher.publishEvent(new MatchEvents.BallRecordedEvent(match.getId(), ballDto, compactScorecard, allowAi));

            if (overCompleted || inningsEnded) {
                int runsInOver = 0;
                for (Ball b : updatedBalls) {
                    if (b.getInnings() == innings && b.getOver() == over) {
                        runsInOver += b.totalRuns();
                    }
                }
                eventPublisher.publishEvent(new MatchEvents.OverCompletedEvent(
                        match.getId(), ball.getGameNumber(), innings, over, runsInOver
                ));
            }
            if (rolledOverSummary != null) {
                eventPublisher.publishEvent(new MatchEvents.MatchRolledOverEvent(
                        match.getId(), finishedGameNumber, rolledOverSummary
                ));
            }
        }

        return ballDto;
    }

    @Transactional(readOnly = true)
    public Optional<BallDto> getBallBySeq(String matchId, long seq) {
        return ballRepository.findByMatchIdAndSeq(matchId, seq).map(BallDto::from);
    }

    @Transactional
    public void saveCommentary(String matchId, long seq, String commentary) {
        saveCommentary(matchId, seq, commentary, null);
    }

    @Transactional
    public void saveCommentary(String matchId, long seq, String commentary, String commentaryHinglish) {
        ballRepository.findByMatchIdAndSeq(matchId, seq).ifPresent(ball -> {
            ball.setCommentary(commentary);
            if (commentaryHinglish != null) {
                ball.setCommentaryHinglish(commentaryHinglish);
            }
            ballRepository.save(ball);
        });
    }

    @Transactional(readOnly = true)
    public Match findMatch(String matchId) {
        return matchRepository.findById(matchId)
                .orElseThrow(() -> ApiException.notFound("Match not found: " + matchId));
    }

    @Transactional
    public Match ensureDemoMatchExists() {
        return matchRepository.findById(DEMO_MATCH_ID).orElseGet(() -> {
            Match demo = new Match(
                    DEMO_MATCH_ID,
                    "IND vs AUS — 1st T20I",
                    "IND",
                    "AUS",
                    "Wankhede Stadium, Mumbai",
                    20,
                    MatchStatus.LIVE,
                    Instant.now()
            );
            return matchRepository.save(demo);
        });
    }

    private RecordBallRequest generateRealisticBall(int innings, List<Ball> gameBalls) {
        List<String> batters = innings == 1 ? IND_BATTERS : AUS_BATTERS;
        List<String> bowlers = innings == 1 ? AUS_BOWLERS : IND_BOWLERS;

        int wickets = 0;
        int legal = 0;
        Ball last = null;
        for (Ball b : gameBalls) {
            if (b.getInnings() == innings) {
                if (b.isLegal()) legal++;
                if (b.isWicket()) wickets++;
                last = b;
            }
        }

        int strikerIdx = 0;
        int nonStrikerIdx = 1;
        int nextBatterIdx = Math.min(1 + wickets, batters.size() - 1);
        int bowlerIdx = (legal / 6) % bowlers.size();

        if (last != null) {
            int s = batters.indexOf(last.getBatsman());
            int ns = batters.indexOf(last.getNonStriker());
            strikerIdx = s >= 0 ? s : 0;
            nonStrikerIdx = ns >= 0 ? ns : 1;
            if (last.isWicket()) {
                if (last.getDismissedPlayer() != null && last.getDismissedPlayer().equals(last.getNonStriker())) {
                    nonStrikerIdx = nextBatterIdx;
                } else {
                    strikerIdx = nextBatterIdx;
                }
            } else if (last.getRunsBat() % 2 == 1) {
                int tmp = strikerIdx;
                strikerIdx = nonStrikerIdx;
                nonStrikerIdx = tmp;
            }
            if (legal % 6 == 0 && last.isLegal()) {
                int tmp = strikerIdx;
                strikerIdx = nonStrikerIdx;
                nonStrikerIdx = tmp;
            }
        }

        String batsman = batters.get(Math.min(strikerIdx, batters.size() - 1));
        String nonStriker = batters.get(Math.min(nonStrikerIdx, batters.size() - 1));
        String bowler = bowlers.get(bowlerIdx);
        String fielder = bowlers.get(random.nextInt(bowlers.size()));

        int roll = random.nextInt(100);
        if (roll < 5) {
            return new RecordBallRequest(batsman, nonStriker, bowler, 0, 1, ExtraType.WIDE, false, null, null, null);
        }
        if (roll < 7) {
            int batRuns = random.nextBoolean() ? 1 : 0;
            return new RecordBallRequest(batsman, nonStriker, bowler, batRuns, 1, ExtraType.NO_BALL, false, null, null, null);
        }
        if (roll < 9) {
            return new RecordBallRequest(batsman, nonStriker, bowler, 0, 1, ExtraType.LEG_BYE, false, null, null, null);
        }
        if (roll < 15) {
            WicketType[] types = {WicketType.CAUGHT, WicketType.BOWLED, WicketType.LBW, WicketType.RUN_OUT};
            WicketType wt = types[random.nextInt(types.length)];
            return new RecordBallRequest(batsman, nonStriker, bowler, 0, 0, ExtraType.NONE, true, wt, batsman, fielder);
        }
        if (roll < 40) {
            return new RecordBallRequest(batsman, nonStriker, bowler, 0, 0, ExtraType.NONE, false, null, null, null);
        }
        if (roll < 70) {
            return new RecordBallRequest(batsman, nonStriker, bowler, 1, 0, ExtraType.NONE, false, null, null, null);
        }
        if (roll < 82) {
            return new RecordBallRequest(batsman, nonStriker, bowler, 2, 0, ExtraType.NONE, false, null, null, null);
        }
        if (roll < 93) {
            return new RecordBallRequest(batsman, nonStriker, bowler, 4, 0, ExtraType.NONE, false, null, null, null);
        }
        return new RecordBallRequest(batsman, nonStriker, bowler, 6, 0, ExtraType.NONE, false, null, null, null);
    }

    private ScorecardDto buildScorecard(Match match) {
        return buildScorecard(match, ballRepository.findByMatchIdAndGameNumberOrderBySeqAsc(match.getId(), match.getGameNumber()));
    }

    private ScorecardDto buildScorecard(Match match, List<Ball> balls) {
        List<ScorecardEngine.BallSnapshot> snapshots = balls.stream()
                .map(ScorecardEngine.BallSnapshot::from)
                .toList();
        return ScorecardEngine.compute(toMeta(match), snapshots);
    }

    private ScorecardEngine.MatchMeta toMeta(Match match) {
        return new ScorecardEngine.MatchMeta(
                match.getId(),
                match.getTeamA(),
                match.getTeamB(),
                match.getOversLimit(),
                match.getStatus(),
                match.getCurrentInnings(),
                match.getTargetRuns(),
                match.getWinner(),
                match.getLastSeq()
        );
    }

    private static void validateManualBallLegality(Match match, List<Ball> gameBalls, RecordBallRequest req) {
        int innings = match.getCurrentInnings();
        int legalBalls = 0;
        int wickets = 0;
        Set<String> dismissed = new HashSet<>();
        Map<Integer, String> lastBowlerByOver = new HashMap<>();
        Map<String, Integer> legalBallsByBowler = new HashMap<>();

        for (Ball b : gameBalls) {
            if (b.getInnings() != innings) {
                continue;
            }
            if (b.isLegal()) {
                legalBalls++;
                legalBallsByBowler.merge(b.getBowler().toLowerCase(Locale.ROOT), 1, Integer::sum);
            }
            if (b.isWicket()) {
                wickets++;
                String d = (b.getDismissedPlayer() == null || b.getDismissedPlayer().isBlank())
                        ? b.getBatsman() : b.getDismissedPlayer();
                dismissed.add(d.trim().toLowerCase(Locale.ROOT));
            }
            lastBowlerByOver.put(b.getOver(), b.getBowler().trim().toLowerCase(Locale.ROOT));
        }

        // 1. Innings already complete
        if (wickets >= 10 || legalBalls >= match.getOversLimit() * 6) {
            throw ApiException.conflict("Innings " + innings + " is already complete");
        }

        // 2. Dismissed batter cannot bat again in the same innings
        String striker = req.batsman().trim().toLowerCase(Locale.ROOT);
        String nonStriker = req.nonStriker().trim().toLowerCase(Locale.ROOT);
        if (dismissed.contains(striker)) {
            throw ApiException.conflict("Batter '" + req.batsman().trim() + "' has already been dismissed in innings " + innings);
        }
        if (dismissed.contains(nonStriker)) {
            throw ApiException.conflict("Batter '" + req.nonStriker().trim() + "' has already been dismissed in innings " + innings);
        }

        int currentOver = (legalBalls / 6) + 1;
        String bowlerKey = req.bowler().trim().toLowerCase(Locale.ROOT);

        // 3. Same bowler cannot bowl consecutive overs
        if (currentOver > 1) {
            String prevOverBowler = lastBowlerByOver.get(currentOver - 1);
            if (prevOverBowler != null && prevOverBowler.equals(bowlerKey)) {
                throw ApiException.conflict("Bowler '" + req.bowler().trim() + "' cannot bowl consecutive overs");
            }
        }

        // 4. Bowler cannot exceed max allowed overs for the innings (oversLimit / 5, min 1)
        int maxLegalBallsPerBowler = Math.max(1, match.getOversLimit() / 5) * 6;
        int bowlerLegalBalls = legalBallsByBowler.getOrDefault(bowlerKey, 0);
        String currentOverBowler = lastBowlerByOver.get(currentOver);
        boolean continuingSameOver = currentOverBowler != null && currentOverBowler.equals(bowlerKey);
        if (!continuingSameOver && bowlerLegalBalls >= maxLegalBallsPerBowler) {
            throw ApiException.conflict("Bowler '" + req.bowler().trim() + "' has completed the maximum allowed overs");
        }
    }

    private static void validateBallRequest(RecordBallRequest req) {
        if (req.extrasType() == ExtraType.WIDE && req.runsBat() > 0) {
            throw ApiException.badRequest("runsBat must be 0 on a WIDE delivery");
        }
        if ((req.extrasType() == ExtraType.BYE || req.extrasType() == ExtraType.LEG_BYE) && req.runsBat() > 0) {
            throw ApiException.badRequest("runsBat must be 0 on BYE/LEG_BYE deliveries");
        }
        if (req.extrasType() == ExtraType.NONE && req.extrasRuns() > 0) {
            throw ApiException.badRequest("extrasRuns must be 0 when extrasType is NONE");
        }
    }

    private static String defaultDismissed(RecordBallRequest req) {
        String d = blankToNull(req.dismissedPlayer());
        return d != null ? d : req.batsman().trim();
    }

    private static String blankToNull(String s) {
        return (s == null || s.isBlank()) ? null : s.trim();
    }
}
