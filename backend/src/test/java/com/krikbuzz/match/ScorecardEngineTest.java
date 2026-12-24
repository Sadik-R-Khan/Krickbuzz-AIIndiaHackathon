package com.krikbuzz.match;

import com.krikbuzz.match.dto.BatterLineDto;
import com.krikbuzz.match.dto.BowlerLineDto;
import com.krikbuzz.match.dto.InningsScorecardDto;
import com.krikbuzz.match.dto.ScorecardDto;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ScorecardEngineTest {

    @Test
    void runRateIsZeroWhenZeroLegalBallsBowled() {
        ScorecardEngine.MatchMeta meta = new ScorecardEngine.MatchMeta(
                "demo", "IND", "AUS", 20, MatchStatus.LIVE, 1, null, null, 0
        );
        ScorecardDto card = ScorecardEngine.compute(meta, List.of());
        assertThat(card.runs()).isZero();
        assertThat(card.wickets()).isZero();
        assertThat(card.overs()).isEqualTo("0.0");
        assertThat(card.runRate()).isEqualTo(0.0);

        // A single wide adds 1 run, 0 legal balls -> overs stays "0.0", run rate stays 0.0
        ScorecardDto afterWide = ScorecardEngine.compute(meta, List.of(
                ball(1, 1, 1, 1, "R. Sharma", "Y. Jaiswal", "M. Starc", 0, 1, ExtraType.WIDE, false, null, null, null)
        ));
        assertThat(afterWide.runs()).isEqualTo(1);
        assertThat(afterWide.overs()).isEqualTo("0.0");
        assertThat(afterWide.runRate()).isEqualTo(0.0);
    }

    @Test
    void handlesLegalVsIllegalBallsAndRolloverFrom05To10() {
        ScorecardEngine.MatchMeta meta = new ScorecardEngine.MatchMeta(
                "demo", "IND", "AUS", 20, MatchStatus.LIVE, 1, null, null, 8
        );

        List<ScorecardEngine.BallSnapshot> fiveLegalPlusIllegal = List.of(
                ball(1, 1, 1, 1, "R. Sharma", "Y. Jaiswal", "M. Starc", 1, 0, ExtraType.NONE, false, null, null, null),
                ball(2, 1, 1, 2, "Y. Jaiswal", "R. Sharma", "M. Starc", 0, 1, ExtraType.WIDE, false, null, null, null),
                ball(3, 1, 1, 2, "Y. Jaiswal", "R. Sharma", "M. Starc", 1, 1, ExtraType.NO_BALL, false, null, null, null),
                ball(4, 1, 1, 2, "R. Sharma", "Y. Jaiswal", "M. Starc", 0, 1, ExtraType.BYE, false, null, null, null),
                ball(5, 1, 1, 3, "Y. Jaiswal", "R. Sharma", "M. Starc", 0, 2, ExtraType.LEG_BYE, false, null, null, null),
                ball(6, 1, 1, 4, "Y. Jaiswal", "R. Sharma", "M. Starc", 4, 0, ExtraType.NONE, false, null, null, null),
                ball(7, 1, 1, 5, "Y. Jaiswal", "R. Sharma", "M. Starc", 0, 0, ExtraType.NONE, true, WicketType.BOWLED, "Y. Jaiswal", null)
        );

        ScorecardDto at05 = ScorecardEngine.compute(meta, fiveLegalPlusIllegal);
        assertThat(at05.overs()).isEqualTo("0.5");
        assertThat(at05.runs()).isEqualTo(11); // 1 + 1wd + (1+1nb) + 1b + 2lb + 4 + 0
        assertThat(at05.wickets()).isEqualTo(1);

        List<ScorecardEngine.BallSnapshot> sixLegal = new java.util.ArrayList<>(fiveLegalPlusIllegal);
        sixLegal.add(ball(8, 1, 1, 6, "V. Kohli", "R. Sharma", "M. Starc", 1, 0, ExtraType.NONE, false, null, null, null));

        ScorecardDto at10 = ScorecardEngine.compute(meta, sixLegal);
        assertThat(at10.overs()).isEqualTo("1.0");
        assertThat(at10.runs()).isEqualTo(12);
        assertThat(at10.runRate()).isEqualTo(12.0);
        assertThat(at10.innings().get(0).extras().total()).isEqualTo(5);

        BowlerLineDto starc = at10.innings().get(0).bowlers().get(0);
        assertThat(starc.overs()).isEqualTo("1.0");
        assertThat(starc.wickets()).isEqualTo(1);
        assertThat(starc.runsConceded()).isEqualTo(9); // excludes 1 bye + 2 leg-byes
    }

    @Test
    void computesMultipleInningsAndRequiredRunRate() {
        ScorecardEngine.MatchMeta meta = new ScorecardEngine.MatchMeta(
                "demo", "IND", "AUS", 2, MatchStatus.LIVE, 2, 25, null, 3
        );
        List<ScorecardEngine.BallSnapshot> balls = List.of(
                ball(1, 1, 1, 1, "R. Sharma", "V. Kohli", "M. Starc", 6, 0, ExtraType.NONE, false, null, null, null),
                ball(2, 2, 1, 1, "T. Head", "M. Marsh", "J. Bumrah", 4, 0, ExtraType.NONE, false, null, null, null),
                ball(3, 2, 1, 2, "T. Head", "M. Marsh", "J. Bumrah", 1, 0, ExtraType.NONE, true, WicketType.RUN_OUT, "M. Marsh", "V. Kohli")
        );

        ScorecardDto card = ScorecardEngine.compute(meta, balls);
        assertThat(card.innings()).hasSize(2);
        InningsScorecardDto inn2 = card.innings().get(1);
        assertThat(inn2.runs()).isEqualTo(5);
        assertThat(inn2.wickets()).isEqualTo(1);
        assertThat(inn2.overs()).isEqualTo("0.2");
        assertThat(inn2.requiredRunRate()).isEqualTo(12.0); // 20 needed off 10 balls

        BowlerLineDto bumrah = inn2.bowlers().get(0);
        assertThat(bumrah.wickets()).isZero(); // run out does not credit bowler

        BatterLineDto head = inn2.batters().get(0);
        assertThat(head.runs()).isEqualTo(5);
        assertThat(head.balls()).isEqualTo(2);
    }

    private static ScorecardEngine.BallSnapshot ball(
            long seq, int inn, int over, int ballInOver,
            String batsman, String nonStriker, String bowler,
            int runsBat, int extrasRuns, ExtraType extrasType,
            boolean isWicket, WicketType wicketType, String dismissed, String fielder
    ) {
        return new ScorecardEngine.BallSnapshot(
                seq, inn, over, ballInOver, batsman, nonStriker, bowler,
                runsBat, extrasRuns, extrasType, isWicket, wicketType, dismissed, fielder, null
        );
    }
}
