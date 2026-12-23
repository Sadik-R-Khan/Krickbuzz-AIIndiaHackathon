package com.krikbuzz.match.dto;

import java.util.List;

/**
 * Grounded AI innings highlights response served from {@code GET /api/matches/{id}/summary}.
 */
public record MatchSummaryResponse(
        String matchId,
        int gameNumber,
        int innings,
        int completedOvers,
        long generatedAtSeq,
        List<String> bullets
) {
}
