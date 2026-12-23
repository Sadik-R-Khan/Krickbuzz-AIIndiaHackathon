package com.krikbuzz.match.dto;

public record BowlerLineDto(
        String name,
        int legalBalls,
        String overs,
        int maidens,
        int runsConceded,
        int wickets,
        double economy
) {
}
