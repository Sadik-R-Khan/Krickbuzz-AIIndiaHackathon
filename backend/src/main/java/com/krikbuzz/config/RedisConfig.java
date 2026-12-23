package com.krikbuzz.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.util.List;

@Configuration
public class RedisConfig {

    /**
     * Atomic sliding-window rate limiter using Redis ZSET.
     * KEYS[1] = rate limit key (e.g. chat:rl:{userId})
     * ARGV[1] = now epoch millis
     * ARGV[2] = window millis
     * ARGV[3] = max allowed requests
     * ARGV[4] = unique member id
     *
     * Returns array: { allowed (1 or 0), remaining, retryAfterMs }
     */
    private static final String SLIDING_WINDOW_LUA = """
            local key = KEYS[1]
            local now = tonumber(ARGV[1])
            local window = tonumber(ARGV[2])
            local limit = tonumber(ARGV[3])
            local member = ARGV[4]

            local minScore = now - window
            redis.call('ZREMRANGEBYSCORE', key, '-inf', minScore)

            local count = redis.call('ZCARD', key)
            if count < limit then
                redis.call('ZADD', key, now, member)
                redis.call('PEXPIRE', key, window)
                return {1, limit - count - 1, 0}
            end

            local oldest = redis.call('ZRANGE', key, 0, 0, 'WITHSCORES')
            local retryAfter = window
            if oldest[2] then
                retryAfter = math.max(1, math.floor((tonumber(oldest[2]) + window) - now))
            end
            return {0, 0, retryAfter}
            """;

    @Bean
    public StringRedisTemplate stringRedisTemplate(RedisConnectionFactory connectionFactory) {
        return new StringRedisTemplate(connectionFactory);
    }

    @Bean
    @SuppressWarnings("rawtypes")
    public DefaultRedisScript<List> slidingWindowRateLimitScript() {
        DefaultRedisScript<List> script = new DefaultRedisScript<>();
        script.setScriptText(SLIDING_WINDOW_LUA);
        script.setResultType(List.class);
        return script;
    }
}
