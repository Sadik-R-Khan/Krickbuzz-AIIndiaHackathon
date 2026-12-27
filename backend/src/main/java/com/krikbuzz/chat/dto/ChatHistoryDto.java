package com.krikbuzz.chat.dto;

import java.time.Instant;
import java.util.List;

public record ChatHistoryDto(
        long id,
        int matchNumber,
        String matchSummary,
        Instant completedAt,
        int messageCount,
        List<ChatMessageDto> messages
) {
}
