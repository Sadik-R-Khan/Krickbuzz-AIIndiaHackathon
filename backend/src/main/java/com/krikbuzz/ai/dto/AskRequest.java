package com.krikbuzz.ai.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

public record AskRequest(
        @NotBlank(message = "question is required")
        @Size(max = 500, message = "question must be at most 500 characters")
        String question,
        List<AskHistoryTurn> history
) {
    public AskRequest(String question) {
        this(question, List.of());
    }

    public AskRequest {
        history = history == null ? List.of() : List.copyOf(history);
    }
}
