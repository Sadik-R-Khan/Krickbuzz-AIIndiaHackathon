package com.krikbuzz.match.dto;

import java.util.List;

/**
 * Exact contract response for GET /api/matches/{id}/balls?since={seq}.
 * Top-level key MUST be "balls".
 */
public record BallsResponse(List<BallDto> balls) {
}
