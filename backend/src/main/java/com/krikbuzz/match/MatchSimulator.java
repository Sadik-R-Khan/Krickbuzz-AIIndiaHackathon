package com.krikbuzz.match;

import com.krikbuzz.ws.MatchHub;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.UUID;

/**
 * Always-live background simulator driving match "demo" on a configurable interval.
 * Guarded by a Redis distributed leader lock sized strictly below the tick interval
 * so multiple backend instances never collide or double-bowl.
 *
 * Skips LLM commentary generation when no active viewer is connected to the match.
 * Toggleable via {@code app.simulator.enabled} (or legacy {@code krikbuzz.simulator.enabled}).
 */
@Component
@ConditionalOnExpression("${app.simulator.enabled:true} and ${krikbuzz.simulator.enabled:true}")
public class MatchSimulator {

    public static final String DEMO_LOCK_KEY = "krikbuzz:lock:simulator:demo";
    public static final Duration LOCK_TTL = Duration.ofMillis(2500);

    private static final Logger log = LoggerFactory.getLogger(MatchSimulator.class);

    private final MatchService matchService;
    private final MatchHub matchHub;
    private final StringRedisTemplate redisTemplate;
    private final Duration lockTtl;
    private final String instanceId = UUID.randomUUID().toString();

    public MatchSimulator(
            MatchService matchService,
            MatchHub matchHub,
            StringRedisTemplate redisTemplate,
            @Value("${app.simulator.interval-ms:3000}") long intervalMs
    ) {
        this.matchService = matchService;
        this.matchHub = matchHub;
        this.redisTemplate = redisTemplate;
        this.lockTtl = Duration.ofMillis(Math.max(1500L, intervalMs - 500L));
    }

    /**
     * Atomically acquires the simulator leader lock via Redis {@code SET key instanceId NX PX <ttl>}.
     */
    public static boolean tryAcquireLeaderLock(StringRedisTemplate redisTemplate, String lockKey, String instanceId) {
        return tryAcquireLeaderLock(redisTemplate, lockKey, instanceId, LOCK_TTL);
    }

    public static boolean tryAcquireLeaderLock(
            StringRedisTemplate redisTemplate,
            String lockKey,
            String instanceId,
            Duration ttl
    ) {
        Boolean acquired = redisTemplate.opsForValue().setIfAbsent(lockKey, instanceId, ttl);
        return Boolean.TRUE.equals(acquired);
    }

    @Scheduled(fixedDelayString = "${app.simulator.interval-ms:3000}")
    public void tickDemoMatch() {
        try {
            if (!tryAcquireLeaderLock(redisTemplate, DEMO_LOCK_KEY, instanceId, lockTtl)) {
                log.debug("Simulator leader lock held by another instance; skipping tick ({})", instanceId);
                return;
            }
            boolean hasViewers = matchHub.hasActiveViewers(MatchService.DEMO_MATCH_ID);
            matchService.simulateOneBall(MatchService.DEMO_MATCH_ID, hasViewers);
        } catch (Exception ex) {
            log.warn("Scheduled demo simulator tick skipped: {}", ex.getMessage());
        }
    }
}
