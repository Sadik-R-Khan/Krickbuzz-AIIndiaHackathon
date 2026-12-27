package com.krikbuzz.chat;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "chat_history")
public class ChatHistory {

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

    @Column(name = "message_count", nullable = false)
    private int messageCount;

    @Column(name = "messages_json", nullable = false, columnDefinition = "TEXT")
    private String messagesJson;

    protected ChatHistory() {
    }

    public ChatHistory(
            String matchId,
            int matchNumber,
            String matchSummary,
            Instant completedAt,
            int messageCount,
            String messagesJson
    ) {
        this.matchId = matchId;
        this.matchNumber = matchNumber;
        this.matchSummary = matchSummary;
        this.completedAt = completedAt;
        this.messageCount = messageCount;
        this.messagesJson = messagesJson;
    }

    public Long getId() { return id; }
    public String getMatchId() { return matchId; }
    public int getMatchNumber() { return matchNumber; }
    public String getMatchSummary() { return matchSummary; }
    public Instant getCompletedAt() { return completedAt; }
    public int getMessageCount() { return messageCount; }
    public String getMessagesJson() { return messagesJson; }
}
