package com.krikbuzz.ws;

import com.krikbuzz.match.ExtraType;
import com.krikbuzz.match.WicketType;
import com.krikbuzz.match.dto.BallDto;
import com.krikbuzz.match.dto.CompactScorecardDto;

/**
 * Exact mandatory flat JSON WebSocket message for ball events:
 * "type": "ball" and "seq": <long> at TOP LEVEL, never nested.
 */
public record WsBallMessage(
        String type,
        long seq,
        String matchId,
        int innings,
        int over,
        int ballInOver,
        int runsBat,
        ExtraType extrasType,
        int extrasRuns,
        boolean isLegal,
        boolean isWicket,
        WicketType wicketType,
        String batsman,
        String nonStriker,
        String bowler,
        String commentary,
        String commentaryHinglish,
        CompactScorecardDto scorecard
) {
    public static WsBallMessage from(BallDto ball, CompactScorecardDto scorecard) {
        return new WsBallMessage(
                "ball",
                ball.seq(),
                ball.matchId(),
                ball.innings(),
                ball.over(),
                ball.ballInOver(),
                ball.runsBat(),
                ball.extrasType(),
                ball.extrasRuns(),
                ball.isLegal(),
                ball.isWicket(),
                ball.wicketType(),
                ball.batsman(),
                ball.nonStriker(),
                ball.bowler(),
                ball.commentary(),
                ball.commentaryHinglish(),
                scorecard
        );
    }
}
