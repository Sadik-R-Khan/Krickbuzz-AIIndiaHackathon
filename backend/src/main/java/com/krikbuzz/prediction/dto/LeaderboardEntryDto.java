package com.krikbuzz.prediction.dto;

import java.util.UUID;

public record LeaderboardEntryDto(
        int rank,
        UUID userId,
        String name,
        long totalPoints,
        long settledCount,
        long correctCount
) {
}
