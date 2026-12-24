package com.krikbuzz.chat.dto;

import com.krikbuzz.chat.ChatMessage;

import java.time.Instant;
import java.util.UUID;

public record ChatMessageDto(
        UUID id,
        String matchId,
        UUID userId,
        String name,
        String text,
        Instant createdAt
) {
    public static ChatMessageDto from(ChatMessage msg) {
        return new ChatMessageDto(
                msg.getId(),
                msg.getMatchId(),
                msg.getUserId(),
                msg.getName(),
                msg.getText(),
                msg.getCreatedAt()
        );
    }
}
