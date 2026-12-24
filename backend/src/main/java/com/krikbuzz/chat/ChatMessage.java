package com.krikbuzz.chat;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "chat_messages")
public class ChatMessage {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "match_id", nullable = false, updatable = false, length = 64)
    private String matchId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "name", nullable = false, updatable = false, length = 80)
    private String name;

    @Column(name = "text", nullable = false, columnDefinition = "TEXT")
    private String text;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected ChatMessage() {
    }

    public ChatMessage(UUID id, String matchId, UUID userId, String name, String text, Instant createdAt) {
        this.id = id;
        this.matchId = matchId;
        this.userId = userId;
        this.name = name;
        this.text = text;
        this.createdAt = createdAt;
    }

    public UUID getId() { return id; }
    public String getMatchId() { return matchId; }
    public UUID getUserId() { return userId; }
    public String getName() { return name; }
    public String getText() { return text; }
    public Instant getCreatedAt() { return createdAt; }
}
