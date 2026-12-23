package com.krikbuzz.match.dto;

import com.krikbuzz.match.MatchStatus;

import java.time.Instant;

public record MatchDetailDto(
        String id,
        String title,
        String teamA,
        String teamB,
        String venue,
        int oversLimit,
        MatchStatus status,
        int currentInnings,
        Integer targetRuns,
        String winner,
        long lastSeq,
        ScorecardDto scorecard,
        Instant createdAt,
        Instant updatedAt
) {
}
