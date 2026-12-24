package com.krikbuzz.prediction.dto;

import com.krikbuzz.prediction.Prediction;
import com.krikbuzz.prediction.PredictionStatus;

import java.time.Instant;
import java.util.UUID;

public record PredictionDto(
        UUID id,
        String matchId,
        UUID userId,
        int innings,
        int over,
        String bucket,
        Integer actualRuns,
        String actualBucket,
        PredictionStatus status,
        int pointsAwarded,
        Instant createdAt,
        Instant settledAt
) {
    public static PredictionDto from(Prediction p) {
        return new PredictionDto(
                p.getId(),
                p.getMatchId(),
                p.getUserId(),
                p.getInnings(),
                p.getOver(),
                p.getBucket(),
                p.getActualRuns(),
                p.getActualBucket(),
                p.getStatus(),
                p.getPointsAwarded(),
                p.getCreatedAt(),
                p.getSettledAt()
        );
    }
}
