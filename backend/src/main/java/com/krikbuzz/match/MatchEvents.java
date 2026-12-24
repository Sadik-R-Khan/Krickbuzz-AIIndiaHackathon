package com.krikbuzz.match;

import com.krikbuzz.match.dto.BallDto;
import com.krikbuzz.match.dto.CompactScorecardDto;

public final class MatchEvents {

    private MatchEvents() {
    }

    public record BallRecordedEvent(
            String matchId,
            BallDto ball,
            CompactScorecardDto scorecard,
            boolean generateAi
    ) {
        public BallRecordedEvent(String matchId, BallDto ball, CompactScorecardDto scorecard) {
            this(matchId, ball, scorecard, true);
        }
    }

    public record OverCompletedEvent(
            String matchId,
            int gameNumber,
            int innings,
            int completedOver,
            int totalRunsInOver
    ) {
    }

    public record MatchRolledOverEvent(
            String matchId,
            int finishedGameNumber,
            String matchSummary
    ) {
    }
}
