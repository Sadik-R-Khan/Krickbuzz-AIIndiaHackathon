package com.krikbuzz.match.dto;

public record BatterLineDto(
        String name,
        int runs,
        int balls,
        int fours,
        int sixes,
        double strikeRate,
        boolean out,
        String dismissal
) {
}
