package com.krikbuzz.match.dto;

import com.krikbuzz.match.MatchStatus;

import java.util.List;

public record ScorecardDto(
        String matchId,
        MatchStatus status,
        int currentInnings,
        Integer targetRuns,
        String winner,
        long lastSeq,
        int runs,
        int wickets,
        String overs,
        double runRate,
        List<InningsScorecardDto> innings
) {
    public CompactScorecardDto toCompact() {
        return new CompactScorecardDto(runs, wickets, overs, runRate,
                innings.isEmpty() ? 0 : innings.get(innings.size() - 1).legalBalls(),
                currentInnings, targetRuns, winner);
    }
}
