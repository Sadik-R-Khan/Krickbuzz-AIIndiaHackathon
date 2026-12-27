package com.krikbuzz.prediction;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "leaderboard_history")
public class LeaderboardHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    @Column(name = "match_id", nullable = false, length = 64)
    private String matchId;

    @Column(name = "match_number", nullable = false)
    private int matchNumber;

    @Column(name = "match_summary", nullable = false, length = 255)
    private String matchSummary;

    @Column(name = "completed_at", nullable = false)
    private Instant completedAt;

    @Column(name = "entries_json", nullable = false, columnDefinition = "TEXT")
    private String entriesJson;

    protected LeaderboardHistory() {
    }

    public LeaderboardHistory(
            String matchId,
            int matchNumber,
            String matchSummary,
            Instant completedAt,
            String entriesJson
    ) {
        this.matchId = matchId;
        this.matchNumber = matchNumber;
        this.matchSummary = matchSummary;
        this.completedAt = completedAt;
        this.entriesJson = entriesJson;
    }

    public Long getId() { return id; }
    public String getMatchId() { return matchId; }
    public int getMatchNumber() { return matchNumber; }
    public String getMatchSummary() { return matchSummary; }
    public Instant getCompletedAt() { return completedAt; }
    public String getEntriesJson() { return entriesJson; }
}
