package com.krikbuzz.ai;

import com.krikbuzz.match.ExtraType;
import com.krikbuzz.match.MatchStatus;
import com.krikbuzz.match.ScorecardEngine;
import com.krikbuzz.match.WicketType;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AskGroundingTest {

    @Test
    void buildsAccurateSnapshotAndAnswersGroundedQuestions() {
        ScorecardEngine.MatchStatsSnapshot snapshot = sampleSnapshot();

        assertThat(snapshot.runs()).isEqualTo(15);
        assertThat(snapshot.wickets()).isEqualTo(1);
        assertThat(snapshot.overs()).isEqualTo("1.0");
        assertThat(snapshot.runRate()).isEqualTo(15.0);
        assertThat(snapshot.fallOfWickets()).hasSize(1);
        assertThat(snapshot.overByOverRuns()).hasSize(1);
        assertThat(snapshot.overByOverRuns().get(0).runs()).isEqualTo(15);

        assertThat(AskGrounding.answerFromSnapshot(snapshot, "Who is the top scorer?"))
                .contains("R. Sharma")
                .contains("8");

        assertThat(AskGrounding.answerFromSnapshot(snapshot, "Who is the highest wicket-taker?"))
                .contains("M. Starc")
                .contains("1 wicket");

        assertThat(AskGrounding.answerFromSnapshot(snapshot, "What is the current run rate?"))
                .contains("15.0");

        assertThat(AskGrounding.answerFromSnapshot(snapshot, "How many runs in over 1?"))
                .contains("15 run(s)");
    }

    @Test
    void refusesOutOfScopeQuestionsWithoutInventingData() {
        ScorecardEngine.MatchStatsSnapshot snapshot = sampleSnapshot();

        assertThat(AskGrounding.answerFromSnapshot(snapshot, "What is the weather in Mumbai?"))
                .containsIgnoringCase("do not have information")
                .doesNotContainIgnoringCase("sunny")
                .doesNotContainIgnoringCase("degrees");

        assertThat(AskGrounding.answerFromSnapshot(snapshot, "What is the stadium attendance tonight?"))
                .containsIgnoringCase("do not have information");

        assertThat(AskGrounding.answerFromSnapshot(snapshot, "What is Virat Kohli's career ODI average?"))
                .containsIgnoringCase("do not have information");

        // Greetings return a friendly grounded reply, never an out-of-scope refusal
        assertThat(AskGrounding.answerFromSnapshot(snapshot, "hi"))
                .containsIgnoringCase("hi!")
                .contains("IND")
                .contains("15/1")
                .doesNotContainIgnoringCase("do not have");
        assertThat(AskGrounding.answerFromSnapshot(snapshot, "Hello!"))
                .containsIgnoringCase("ask me about");
        // Greeting + out-of-scope question must STILL refuse strictly
        assertThat(AskGrounding.answerFromSnapshot(snapshot, "hi what is the weather?"))
                .containsIgnoringCase("do not have information");

        // Multi-turn follow-up resolution & mid-conversation non-greeting guard
        List<com.krikbuzz.ai.dto.AskHistoryTurn> history = List.of(
                new com.krikbuzz.ai.dto.AskHistoryTurn("user", "how is R. Sharma performing?"),
                new com.krikbuzz.ai.dto.AskHistoryTurn("assistant", "R. Sharma has scored 8 runs off 2 balls (SR 400.0).")
        );
        assertThat(AskGrounding.answerFromSnapshot(snapshot, "is it good?", history))
                .contains("R. Sharma")
                .contains("strong")
                .contains("400.0")
                .doesNotContainIgnoringCase("hello!");

        assertThat(AskGrounding.answerFromSnapshot(snapshot, "hi", history))
                .doesNotContainIgnoringCase("hello!");

        assertThat(AskGrounding.answerFromSnapshot(snapshot, "who is the strongest player", history))
                .containsIgnoringCase("do not have information");
    }

    @Test
    void buildsGroundedThreeBulletHighlightsAndHandlesZeroBalls() {
        AskGrounding.InningsSummarySnapshot empty = new AskGrounding.InningsSummarySnapshot(
                "demo", 1, 1, "IND", 0, 0, 0, 0, "0.0", 0.0,
                null, null, null, null, 0, 0, "",
                null, 0, 0, null, 0, 0, "0.0", 0L
        );
        List<String> emptyBullets = AskGrounding.buildHighlightsFromSnapshot(empty);
        assertThat(emptyBullets).hasSize(3);
        assertThat(emptyBullets.get(0)).contains("IND").contains("0/0");
        assertThat(String.join(" ", emptyBullets)).doesNotContainIgnoringCase("win%");

        AskGrounding.InningsSummarySnapshot chase = new AskGrounding.InningsSummarySnapshot(
                "demo", 1, 2, "AUS", 142, 3, 94, 15, "15.4", 9.06,
                186, 10.15, 44, 26, 28, 1, "Overs 14-16",
                "S. Smith", 54, 34, "J. Bumrah", 2, 24, "3.4", 200L
        );
        List<String> chaseBullets = AskGrounding.buildHighlightsFromSnapshot(chase);
        assertThat(chaseBullets).hasSize(3);
        assertThat(chaseBullets.get(0)).contains("AUS").contains("142/3").contains("15.4").contains("186").contains("need 44 off 26b");
        assertThat(chaseBullets.get(1)).contains("Overs 14-16").contains("28 runs").contains("1 wicket");
        assertThat(chaseBullets.get(2)).contains("S. Smith").contains("54").contains("J. Bumrah").contains("2/24");
    }

    private static ScorecardEngine.MatchStatsSnapshot sampleSnapshot() {
        ScorecardEngine.MatchMeta meta = new ScorecardEngine.MatchMeta(
                "demo", "IND", "AUS", 20, MatchStatus.LIVE, 1, null, null, 7
        );
        List<ScorecardEngine.BallSnapshot> balls = List.of(
                new ScorecardEngine.BallSnapshot(1, 1, 1, 1, "R. Sharma", "Y. Jaiswal", "M. Starc", 4, 0, ExtraType.NONE, false, null, null, null, "Four"),
                new ScorecardEngine.BallSnapshot(2, 1, 1, 2, "R. Sharma", "Y. Jaiswal", "M. Starc", 4, 0, ExtraType.NONE, false, null, null, null, "Four again"),
                new ScorecardEngine.BallSnapshot(3, 1, 1, 3, "Y. Jaiswal", "R. Sharma", "M. Starc", 0, 1, ExtraType.WIDE, false, null, null, null, "Wide"),
                new ScorecardEngine.BallSnapshot(4, 1, 1, 3, "Y. Jaiswal", "R. Sharma", "M. Starc", 6, 0, ExtraType.NONE, false, null, null, null, "Six!"),
                new ScorecardEngine.BallSnapshot(5, 1, 1, 4, "Y. Jaiswal", "R. Sharma", "M. Starc", 0, 0, ExtraType.NONE, true, WicketType.CAUGHT, "Y. Jaiswal", "G. Maxwell", "Wicket!"),
                new ScorecardEngine.BallSnapshot(6, 1, 1, 5, "V. Kohli", "R. Sharma", "M. Starc", 0, 0, ExtraType.NONE, false, null, null, null, "Dot"),
                new ScorecardEngine.BallSnapshot(7, 1, 1, 6, "V. Kohli", "R. Sharma", "M. Starc", 0, 0, ExtraType.NONE, false, null, null, null, "Dot")
        );
        return ScorecardEngine.buildSnapshot(meta, balls);
    }
}
