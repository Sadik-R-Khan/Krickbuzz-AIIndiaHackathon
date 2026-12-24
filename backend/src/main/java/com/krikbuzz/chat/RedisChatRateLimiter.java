package com.krikbuzz.chat;

import com.krikbuzz.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/**
 * Atomic Redis ZSET sliding-window rate limiter for live chat.
 */
@Component
public class RedisChatRateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RedisChatRateLimiter.class);

    public record RateLimitResult(boolean allowed, long remaining, long retryAfterMs) {
    }

    private final StringRedisTemplate redisTemplate;
    @SuppressWarnings("rawtypes")
    private final DefaultRedisScript<List> rateLimitScript;
    private final int maxMessages;
    private final long windowMillis;

    public RedisChatRateLimiter(
            StringRedisTemplate redisTemplate,
            @SuppressWarnings("rawtypes") DefaultRedisScript<List> rateLimitScript,
            AppProperties properties
    ) {
        this.redisTemplate = redisTemplate;
        this.rateLimitScript = rateLimitScript;
        this.maxMessages = properties.chat().rateLimit().maxMessages();
        this.windowMillis = properties.chat().rateLimit().windowSeconds() * 1000L;
    }

    public RateLimitResult check(UUID userId) {
        String key = "chat:rl:" + userId;
        long now = System.currentTimeMillis();
        String member = now + "-" + UUID.randomUUID();
        try {
            @SuppressWarnings("unchecked")
            List<Object> result = redisTemplate.execute(
                    rateLimitScript,
                    List.of(key),
                    String.valueOf(now),
                    String.valueOf(windowMillis),
                    String.valueOf(maxMessages),
                    member
            );
            if (result == null || result.size() < 3) {
                return new RateLimitResult(true, maxMessages - 1, 0L);
            }
            long allowed = toLong(result.get(0));
            long remaining = toLong(result.get(1));
            long retryAfterMs = toLong(result.get(2));
            return new RateLimitResult(allowed == 1L, remaining, retryAfterMs);
        } catch (DataAccessException ex) {
            log.warn("Redis rate limiter unavailable, allowing chat message temporarily: {}", ex.getMessage());
            return new RateLimitResult(true, 1L, 0L);
        }
    }

    private long toLong(Object val) {
        if (val instanceof Number n) {
            return n.longValue();
        }
        return Long.parseLong(String.valueOf(val));
    }
}
