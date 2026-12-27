package com.krikbuzz.prediction.dto;

import java.time.Instant;
import java.util.List;

public record LeaderboardHistoryDto(
        long id,
        int matchNumber,
        String matchSummary,
        Instant completedAt,
        List<LeaderboardEntryDto> entries
) {
}
