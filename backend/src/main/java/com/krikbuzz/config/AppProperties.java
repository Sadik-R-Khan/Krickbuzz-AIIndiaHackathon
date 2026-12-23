package com.krikbuzz.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

@ConfigurationProperties(prefix = "app")
public record AppProperties(
        Jwt jwt,
        Cors cors,
        SeedUser admin,
        SeedUser fan,
        Seed seed,
        Chat chat,
        Ws ws,
        Gemini gemini
) {
    public record Jwt(String secret, long expirationSeconds) {}

    public record Cors(List<String> allowedOrigins) {}

    public record SeedUser(String name, String email, String password) {}

    public record Seed(boolean enabled) {}

    public record Chat(RateLimit rateLimit) {
        public record RateLimit(int maxMessages, long windowSeconds) {}
    }

    public record Ws(int sendTimeLimitMs, int bufferSizeLimitBytes, int maxPendingBufferEvents) {}

    public record Gemini(String apiKey, String baseUrl, String model, int connectTimeoutMs, int readTimeoutMs) {
        public boolean hasApiKey() {
            return apiKey != null && !apiKey.isBlank();
        }
    }
}
