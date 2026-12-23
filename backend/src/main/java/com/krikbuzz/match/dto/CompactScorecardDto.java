package com.krikbuzz.match.dto;

public record CompactScorecardDto(
        int runs,
        int wickets,
        String overs,
        double runRate,
        int legalBalls,
        int innings,
        Integer targetRuns,
        String winner
) {
}
