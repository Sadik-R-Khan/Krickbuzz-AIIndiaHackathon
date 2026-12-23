package com.krikbuzz.match.dto;

import java.util.List;

public record InningsScorecardDto(
        int inningsNumber,
        String battingTeam,
        String bowlingTeam,
        int runs,
        int wickets,
        int legalBalls,
        String overs,
        double runRate,
        Double requiredRunRate,
        ExtrasDto extras,
        List<BatterLineDto> batters,
        List<BowlerLineDto> bowlers,
        List<String> recentBalls
) {
}
