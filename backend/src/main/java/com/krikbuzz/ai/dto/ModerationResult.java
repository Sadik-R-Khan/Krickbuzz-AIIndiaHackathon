package com.krikbuzz.ai.dto;

public record ModerationResult(
        boolean allowed,
        String reason
) {
    public static ModerationResult allow() {
        return new ModerationResult(true, null);
    }

    public static ModerationResult reject(String reason) {
        return new ModerationResult(false, reason);
    }
}
