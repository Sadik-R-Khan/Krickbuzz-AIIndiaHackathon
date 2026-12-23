package com.krikbuzz.match.dto;

import com.krikbuzz.match.Ball;
import com.krikbuzz.match.ExtraType;
import com.krikbuzz.match.WicketType;

import java.time.Instant;
import java.util.UUID;

public record BallDto(
        UUID id,
        String matchId,
        long seq,
        int innings,
        int over,
        int ballInOver,
        int runsBat,
        ExtraType extrasType,
        int extrasRuns,
        int totalRuns,
        boolean isLegal,
        boolean isWicket,
        WicketType wicketType,
        String batsman,
        String nonStriker,
        String bowler,
        String dismissedPlayer,
        String fielder,
        String commentary,
        String commentaryHinglish,
        Instant createdAt
) {
    /**
     * Backward-compatible 20-arg constructor (e.g., existing unit tests).
     */
    public BallDto(
            UUID id,
            String matchId,
            long seq,
            int innings,
            int over,
            int ballInOver,
            int runsBat,
            ExtraType extrasType,
            int extrasRuns,
            int totalRuns,
            boolean isLegal,
            boolean isWicket,
            WicketType wicketType,
            String batsman,
            String nonStriker,
            String bowler,
            String dismissedPlayer,
            String fielder,
            String commentary,
            Instant createdAt
    ) {
        this(
                id, matchId, seq, innings, over, ballInOver,
                runsBat, extrasType, extrasRuns, totalRuns,
                isLegal, isWicket, wicketType,
                batsman, nonStriker, bowler, dismissedPlayer, fielder,
                commentary, null, createdAt
        );
    }

    public static BallDto from(Ball ball) {
        return new BallDto(
                ball.getId(),
                ball.getMatchId(),
                ball.getSeq(),
                ball.getInnings(),
                ball.getOver(),
                ball.getBallInOver(),
                ball.getRunsBat(),
                ball.getExtrasType(),
                ball.getExtrasRuns(),
                ball.totalRuns(),
                ball.isLegal(),
                ball.isWicket(),
                ball.getWicketType(),
                ball.getBatsman(),
                ball.getNonStriker(),
                ball.getBowler(),
                ball.getDismissedPlayer(),
                ball.getFielder(),
                ball.getCommentary(),
                ball.getCommentaryHinglish(),
                ball.getCreatedAt()
        );
    }
}
