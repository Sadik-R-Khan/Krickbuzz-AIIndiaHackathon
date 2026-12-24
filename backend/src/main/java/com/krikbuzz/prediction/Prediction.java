package com.krikbuzz.prediction;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "predictions")
public class Prediction {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "match_id", nullable = false, updatable = false, length = 64)
    private String matchId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "game_number", nullable = false, updatable = false)
    private int gameNumber;

    @Column(name = "innings", nullable = false, updatable = false)
    private int innings;

    @Column(name = "over_number", nullable = false, updatable = false)
    private int over;

    @Column(name = "bucket", nullable = false, length = 8)
    private String bucket;

    @Column(name = "actual_runs")
    private Integer actualRuns;

    @Column(name = "actual_bucket", length = 8)
    private String actualBucket;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private PredictionStatus status;

    @Column(name = "points_awarded", nullable = false)
    private int pointsAwarded;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "settled_at")
    private Instant settledAt;

    protected Prediction() {
    }

    public Prediction(
            UUID id,
            String matchId,
            UUID userId,
            int gameNumber,
            int innings,
            int over,
            String bucket,
            Instant createdAt
    ) {
        this.id = id;
        this.matchId = matchId;
        this.userId = userId;
        this.gameNumber = gameNumber;
        this.innings = innings;
        this.over = over;
        this.bucket = bucket;
        this.status = PredictionStatus.PENDING;
        this.pointsAwarded = 0;
        this.createdAt = createdAt;
    }

    public UUID getId() { return id; }
    public String getMatchId() { return matchId; }
    public UUID getUserId() { return userId; }
    public int getGameNumber() { return gameNumber; }
    public int getInnings() { return innings; }
    public int getOver() { return over; }
    public String getBucket() { return bucket; }
    public Integer getActualRuns() { return actualRuns; }
    public String getActualBucket() { return actualBucket; }
    public PredictionStatus getStatus() { return status; }
    public int getPointsAwarded() { return pointsAwarded; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getSettledAt() { return settledAt; }

    public void settle(int actualRuns, String actualBucket, int pointsAwarded, Instant settledAt) {
        this.actualRuns = actualRuns;
        this.actualBucket = actualBucket;
        this.pointsAwarded = pointsAwarded;
        this.status = PredictionStatus.SETTLED;
        this.settledAt = settledAt;
    }
}
