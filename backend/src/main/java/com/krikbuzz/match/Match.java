package com.krikbuzz.match;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "matches")
public class Match {

    @Id
    @Column(name = "id", nullable = false, updatable = false, length = 64)
    private String id;

    @Column(name = "title", nullable = false, length = 160)
    private String title;

    @Column(name = "team_a", nullable = false, length = 16)
    private String teamA;

    @Column(name = "team_b", nullable = false, length = 16)
    private String teamB;

    @Column(name = "venue", nullable = false, length = 160)
    private String venue;

    @Column(name = "overs_limit", nullable = false)
    private int oversLimit;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 24)
    private MatchStatus status;

    @Column(name = "current_innings", nullable = false)
    private int currentInnings;

    @Column(name = "game_number", nullable = false)
    private int gameNumber;

    @Column(name = "target_runs")
    private Integer targetRuns;

    @Column(name = "winner", length = 16)
    private String winner;

    @Column(name = "next_seq", nullable = false)
    private long nextSeq;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Match() {
    }

    public Match(
            String id,
            String title,
            String teamA,
            String teamB,
            String venue,
            int oversLimit,
            MatchStatus status,
            Instant now
    ) {
        this.id = id;
        this.title = title;
        this.teamA = teamA;
        this.teamB = teamB;
        this.venue = venue;
        this.oversLimit = oversLimit;
        this.status = status;
        this.currentInnings = 1;
        this.gameNumber = 1;
        this.nextSeq = 1L;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public String getId() { return id; }
    public String getTitle() { return title; }
    public String getTeamA() { return teamA; }
    public String getTeamB() { return teamB; }
    public String getVenue() { return venue; }
    public int getOversLimit() { return oversLimit; }
    public MatchStatus getStatus() { return status; }
    public int getCurrentInnings() { return currentInnings; }
    public int getGameNumber() { return gameNumber; }
    public Integer getTargetRuns() { return targetRuns; }
    public String getWinner() { return winner; }
    public long getNextSeq() { return nextSeq; }
    public long getLastSeq() { return Math.max(0L, nextSeq - 1L); }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }

    public long consumeNextSeq(Instant now) {
        long seq = this.nextSeq;
        this.nextSeq = seq + 1L;
        this.updatedAt = now;
        return seq;
    }

    public void setStatus(MatchStatus status, Instant now) {
        this.status = status;
        this.updatedAt = now;
    }

    public void startSecondInnings(int targetRuns, Instant now) {
        this.currentInnings = 2;
        this.targetRuns = targetRuns;
        this.status = MatchStatus.LIVE;
        this.updatedAt = now;
    }

    public void complete(String winner, Instant now) {
        this.winner = winner;
        this.status = MatchStatus.COMPLETED;
        this.updatedAt = now;
    }

    /**
     * Resets an always-live demo match back to innings 1 for a new game
     * WITHOUT ever resetting nextSeq.
     */
    public void resetForNewGame(Instant now) {
        this.gameNumber += 1;
        this.currentInnings = 1;
        this.targetRuns = null;
        this.winner = null;
        this.status = MatchStatus.LIVE;
        this.updatedAt = now;
    }
}
