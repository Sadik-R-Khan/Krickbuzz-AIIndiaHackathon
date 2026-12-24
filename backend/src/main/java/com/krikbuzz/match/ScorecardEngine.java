package com.krikbuzz.match;

import com.krikbuzz.match.dto.BatterLineDto;
import com.krikbuzz.match.dto.BowlerLineDto;
import com.krikbuzz.match.dto.ExtrasDto;
import com.krikbuzz.match.dto.InningsScorecardDto;
import com.krikbuzz.match.dto.ScorecardDto;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pure Java, stateless cricket scorecard & grounded stats snapshot engine.
 * Intentionally has zero Spring or JPA dependencies.
 */
public final class ScorecardEngine {

    private static final int MAX_RECENT_BALLS = 12;

    private ScorecardEngine() {
    }

    public record MatchMeta(
            String matchId,
            String teamA,
            String teamB,
            int oversLimit,
            MatchStatus status,
            int currentInnings,
            Integer targetRuns,
            String winner,
            long lastSeq
    ) {
    }

    public record BallSnapshot(
            long seq,
            int innings,
            int over,
            int ballInOver,
            String batsman,
            String nonStriker,
            String bowler,
            int runsBat,
            int extrasRuns,
            ExtraType extrasType,
            boolean isWicket,
            WicketType wicketType,
            String dismissedPlayer,
            String fielder,
            String commentary
    ) {
        public static BallSnapshot from(Ball ball) {
            return new BallSnapshot(
                    ball.getSeq(),
                    ball.getInnings(),
                    ball.getOver(),
                    ball.getBallInOver(),
                    ball.getBatsman(),
                    ball.getNonStriker(),
                    ball.getBowler(),
                    ball.getRunsBat(),
                    ball.getExtrasRuns(),
                    ball.getExtrasType(),
                    ball.isWicket(),
                    ball.getWicketType(),
                    ball.getDismissedPlayer(),
                    ball.getFielder(),
                    ball.getCommentary()
            );
        }
    }

    public record FallOfWicket(int innings, int wicketNumber, int scoreAtWicket, String overs, String dismissedPlayer, String bowler) {}

    public record OverSummary(int innings, int over, int runs, int wickets, String bowler) {}

    public record RecentBallSummary(long seq, int innings, int over, int ballInOver, String batsman, String bowler,
                                    int runsBat, int extrasRuns, ExtraType extrasType, boolean isWicket, String commentary) {}

    /**
     * Deterministic snapshot passed verbatim to Gemini for grounded /ask responses.
     */
    public record MatchStatsSnapshot(
            String matchId,
            String teamA,
            String teamB,
            int oversLimit,
            MatchStatus status,
            int currentInnings,
            Integer targetRuns,
            String winner,
            String score,
            int runs,
            int wickets,
            String overs,
            double runRate,
            List<InningsScorecardDto> innings,
            List<FallOfWicket> fallOfWickets,
            List<OverSummary> overByOverRuns,
            List<RecentBallSummary> last12Balls
    ) {}

    public static ScorecardDto compute(MatchMeta meta, List<BallSnapshot> balls) {
        List<BallSnapshot> innings1Balls = new ArrayList<>();
        List<BallSnapshot> innings2Balls = new ArrayList<>();
        for (BallSnapshot b : balls) {
            if (b.innings() == 1) {
                innings1Balls.add(b);
            } else if (b.innings() == 2) {
                innings2Balls.add(b);
            }
        }

        List<InningsScorecardDto> inningsList = new ArrayList<>();
        inningsList.add(computeInnings(1, meta.teamA(), meta.teamB(), meta.oversLimit(), null, innings1Balls));
        if (!innings2Balls.isEmpty() || meta.currentInnings() == 2 || meta.targetRuns() != null) {
            int target = meta.targetRuns() != null ? meta.targetRuns() : inningsList.get(0).runs() + 1;
            inningsList.add(computeInnings(2, meta.teamB(), meta.teamA(), meta.oversLimit(), target, innings2Balls));
        }

        InningsScorecardDto active = inningsList.get(inningsList.size() - 1);
        return new ScorecardDto(
                meta.matchId(),
                meta.status(),
                meta.currentInnings(),
                meta.targetRuns(),
                meta.winner(),
                meta.lastSeq(),
                active.runs(),
                active.wickets(),
                active.overs(),
                active.runRate(),
                inningsList
        );
    }

    public static MatchStatsSnapshot buildSnapshot(MatchMeta meta, List<BallSnapshot> balls) {
        ScorecardDto scorecard = compute(meta, balls);

        List<FallOfWicket> fow = new ArrayList<>();
        Map<String, OverAcc> overAccs = new LinkedHashMap<>();
        Map<Integer, Integer> runsByInnings = new LinkedHashMap<>();
        Map<Integer, Integer> wicketsByInnings = new LinkedHashMap<>();
        Map<Integer, Integer> legalBallsByInnings = new LinkedHashMap<>();

        for (BallSnapshot b : balls) {
            ExtraType extra = b.extrasType() == null ? ExtraType.NONE : b.extrasType();
            int innRuns = runsByInnings.getOrDefault(b.innings(), 0) + b.runsBat() + b.extrasRuns();
            runsByInnings.put(b.innings(), innRuns);

            int legal = legalBallsByInnings.getOrDefault(b.innings(), 0);
            if (extra.isLegalDelivery()) {
                legal++;
                legalBallsByInnings.put(b.innings(), legal);
            }

            if (b.isWicket()) {
                int wk = wicketsByInnings.getOrDefault(b.innings(), 0) + 1;
                wicketsByInnings.put(b.innings(), wk);
                String dismissed = (b.dismissedPlayer() == null || b.dismissedPlayer().isBlank())
                        ? b.batsman() : b.dismissedPlayer();
                fow.add(new FallOfWicket(b.innings(), wk, innRuns, formatOvers(legal), dismissed, b.bowler()));
            }

            String overKey = b.innings() + ":" + b.over();
            OverAcc oa = overAccs.computeIfAbsent(overKey, k -> new OverAcc(b.innings(), b.over(), b.bowler()));
            oa.runs += b.runsBat() + b.extrasRuns();
            if (b.isWicket()) {
                oa.wickets++;
            }
        }

        List<OverSummary> overSummaries = overAccs.values().stream()
                .map(oa -> new OverSummary(oa.innings, oa.over, oa.runs, oa.wickets, oa.bowler))
                .toList();

        int fromIdx = Math.max(0, balls.size() - MAX_RECENT_BALLS);
        List<RecentBallSummary> last12 = new ArrayList<>();
        for (int i = fromIdx; i < balls.size(); i++) {
            BallSnapshot b = balls.get(i);
            last12.add(new RecentBallSummary(
                    b.seq(), b.innings(), b.over(), b.ballInOver(), b.batsman(), b.bowler(),
                    b.runsBat(), b.extrasRuns(), b.extrasType(), b.isWicket(), b.commentary()
            ));
        }

        String score = scorecard.runs() + "/" + scorecard.wickets() + " (" + scorecard.overs() + " ov)";
        return new MatchStatsSnapshot(
                meta.matchId(),
                meta.teamA(),
                meta.teamB(),
                meta.oversLimit(),
                meta.status(),
                meta.currentInnings(),
                meta.targetRuns(),
                meta.winner(),
                score,
                scorecard.runs(),
                scorecard.wickets(),
                scorecard.overs(),
                scorecard.runRate(),
                scorecard.innings(),
                fow,
                overSummaries,
                last12
        );
    }

    public static String formatOvers(int legalBalls) {
        return (legalBalls / 6) + "." + (legalBalls % 6);
    }

    private static InningsScorecardDto computeInnings(
            int inningsNumber,
            String battingTeam,
            String bowlingTeam,
            int oversLimit,
            Integer targetRuns,
            List<BallSnapshot> balls
    ) {
        int totalRuns = 0;
        int wickets = 0;
        int legalBalls = 0;
        int wides = 0;
        int noBalls = 0;
        int byes = 0;
        int legByes = 0;

        Map<String, BatterAcc> batters = new LinkedHashMap<>();
        Map<String, BowlerAcc> bowlers = new LinkedHashMap<>();
        Map<Integer, OverBowlerAcc> overMap = new LinkedHashMap<>();
        List<String> allTokens = new ArrayList<>();

        for (BallSnapshot ball : balls) {
            ExtraType extra = ball.extrasType() == null ? ExtraType.NONE : ball.extrasType();
            int ballTotalRuns = ball.runsBat() + ball.extrasRuns();
            totalRuns += ballTotalRuns;

            if (extra.isLegalDelivery()) {
                legalBalls++;
            }

            switch (extra) {
                case WIDE -> wides += ball.extrasRuns();
                case NO_BALL -> noBalls += ball.extrasRuns();
                case BYE -> byes += ball.extrasRuns();
                case LEG_BYE -> legByes += ball.extrasRuns();
                case NONE -> { }
            }

            BatterAcc striker = batters.computeIfAbsent(ball.batsman(), BatterAcc::new);
            batters.computeIfAbsent(ball.nonStriker(), BatterAcc::new);

            striker.runs += ball.runsBat();
            if (extra != ExtraType.WIDE) {
                striker.balls++;
            }
            if (ball.runsBat() == 4) {
                striker.fours++;
            } else if (ball.runsBat() == 6) {
                striker.sixes++;
            }

            BowlerAcc bowler = bowlers.computeIfAbsent(ball.bowler(), BowlerAcc::new);
            if (extra.isLegalDelivery()) {
                bowler.legalBalls++;
            }
            int bowlerRuns = extra.countsAgainstBowler() ? ballTotalRuns : 0;
            bowler.runsConceded += bowlerRuns;

            OverBowlerAcc overAcc = overMap.computeIfAbsent(ball.over(), k -> new OverBowlerAcc(ball.bowler()));
            overAcc.bowler = ball.bowler();
            if (extra.isLegalDelivery()) {
                overAcc.legalBalls++;
            }
            overAcc.runsConceded += bowlerRuns;

            if (ball.isWicket()) {
                wickets++;
                WicketType wt = ball.wicketType() == null ? WicketType.BOWLED : ball.wicketType();
                if (wt.creditsBowler()) {
                    bowler.wickets++;
                }
                String dismissedName = (ball.dismissedPlayer() == null || ball.dismissedPlayer().isBlank())
                        ? ball.batsman()
                        : ball.dismissedPlayer();
                BatterAcc dismissed = batters.computeIfAbsent(dismissedName, BatterAcc::new);
                dismissed.out = true;
                dismissed.dismissal = formatDismissal(wt, ball.bowler(), ball.fielder());
            }

            allTokens.add(formatBallToken(ball, extra));
        }

        for (OverBowlerAcc overAcc : overMap.values()) {
            if (overAcc.legalBalls == 6 && overAcc.runsConceded == 0) {
                BowlerAcc bowler = bowlers.get(overAcc.bowler);
                if (bowler != null) {
                    bowler.maidens++;
                }
            }
        }

        double runRate = legalBalls == 0 ? 0.0 : round2(totalRuns * 6.0 / legalBalls);
        Double requiredRunRate = null;
        if (targetRuns != null) {
            int runsNeeded = targetRuns - totalRuns;
            int ballsRemaining = (oversLimit * 6) - legalBalls;
            if (runsNeeded <= 0) {
                requiredRunRate = 0.0;
            } else if (ballsRemaining > 0) {
                requiredRunRate = round2(runsNeeded * 6.0 / ballsRemaining);
            } else {
                requiredRunRate = 0.0;
            }
        }

        List<BatterLineDto> batterLines = batters.values().stream()
                .map(BatterAcc::toDto)
                .toList();

        List<BowlerLineDto> bowlerLines = bowlers.values().stream()
                .map(BowlerAcc::toDto)
                .toList();

        List<String> recent = allTokens.size() <= MAX_RECENT_BALLS
                ? allTokens
                : allTokens.subList(allTokens.size() - MAX_RECENT_BALLS, allTokens.size());

        ExtrasDto extrasDto = new ExtrasDto(wides, noBalls, byes, legByes, wides + noBalls + byes + legByes);

        return new InningsScorecardDto(
                inningsNumber,
                battingTeam,
                bowlingTeam,
                totalRuns,
                wickets,
                legalBalls,
                formatOvers(legalBalls),
                runRate,
                requiredRunRate,
                extrasDto,
                batterLines,
                bowlerLines,
                List.copyOf(recent)
        );
    }

    private static String formatDismissal(WicketType type, String bowler, String fielder) {
        String f = (fielder == null || fielder.isBlank()) ? "sub" : fielder;
        return switch (type) {
            case BOWLED -> "b " + bowler;
            case CAUGHT -> "c " + f + " b " + bowler;
            case LBW -> "lbw b " + bowler;
            case RUN_OUT -> "run out (" + f + ")";
            case STUMPED -> "st " + f + " b " + bowler;
            case HIT_WICKET -> "hit wicket b " + bowler;
        };
    }

    private static String formatBallToken(BallSnapshot ball, ExtraType extra) {
        String extraSuffix = switch (extra) {
            case WIDE -> ball.extrasRuns() + "wd";
            case NO_BALL -> ball.extrasRuns() + "nb";
            case BYE -> ball.extrasRuns() + "b";
            case LEG_BYE -> ball.extrasRuns() + "lb";
            case NONE -> "";
        };

        if (ball.isWicket()) {
            return extraSuffix.isEmpty() ? "W" : "W+" + extraSuffix;
        }
        if (extra == ExtraType.NONE) {
            return String.valueOf(ball.runsBat());
        }
        if (ball.runsBat() > 0) {
            return ball.runsBat() + "+" + extraSuffix;
        }
        return extraSuffix;
    }

    private static double round2(double value) {
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    private static final class BatterAcc {
        final String name;
        int runs;
        int balls;
        int fours;
        int sixes;
        boolean out;
        String dismissal = "not out";

        BatterAcc(String name) { this.name = name; }

        BatterLineDto toDto() {
            double sr = balls == 0 ? 0.0 : round2(runs * 100.0 / balls);
            return new BatterLineDto(name, runs, balls, fours, sixes, sr, out, dismissal);
        }
    }

    private static final class BowlerAcc {
        final String name;
        int legalBalls;
        int maidens;
        int runsConceded;
        int wickets;

        BowlerAcc(String name) { this.name = name; }

        BowlerLineDto toDto() {
            double econ = legalBalls == 0 ? 0.0 : round2(runsConceded * 6.0 / legalBalls);
            return new BowlerLineDto(name, legalBalls, formatOvers(legalBalls), maidens, runsConceded, wickets, econ);
        }
    }

    private static final class OverBowlerAcc {
        String bowler;
        int legalBalls;
        int runsConceded;

        OverBowlerAcc(String bowler) { this.bowler = bowler; }
    }

    private static final class OverAcc {
        final int innings;
        final int over;
        final String bowler;
        int runs;
        int wickets;

        OverAcc(int innings, int over, String bowler) {
            this.innings = innings;
            this.over = over;
            this.bowler = bowler;
        }
    }
}
