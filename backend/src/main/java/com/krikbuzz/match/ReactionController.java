package com.krikbuzz.match;

import com.krikbuzz.auth.UserPrincipal;
import com.krikbuzz.common.ApiException;
import com.krikbuzz.ws.MatchHub;
import com.krikbuzz.ws.WsMessages;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Ephemeral live crowd reaction wave endpoint.
 * Writes ZERO Postgres rows, NEVER advances {@code next_seq}, rate-limits via Redis Lua
 * (6 reactions / 5s per user or IP), and fans out over Redis Pub/Sub.
 */
@RestController
@RequestMapping("/api/matches/{id}/reactions")
public class ReactionController {

    public static final Set<String> ALLOWED_EMOJIS = Set.of("fire", "shock", "clap", "bat");
    private static final int MAX_REACTIONS = 6;
    private static final long WINDOW_MILLIS = 5_000L;

    private static final Logger log = LoggerFactory.getLogger(ReactionController.class);

    public record ReactionRequest(String emoji) {}

    public record ReactionResponse(String type, String matchId, String emoji, String id, long ts) {}

    private final MatchService matchService;
    private final MatchHub matchHub;
    private final StringRedisTemplate redisTemplate;
    @SuppressWarnings("rawtypes")
    private final DefaultRedisScript<List> rateLimitScript;

    public ReactionController(
            MatchService matchService,
            MatchHub matchHub,
            StringRedisTemplate redisTemplate,
            @SuppressWarnings("rawtypes") DefaultRedisScript<List> rateLimitScript
    ) {
        this.matchService = matchService;
        this.matchHub = matchHub;
        this.redisTemplate = redisTemplate;
        this.rateLimitScript = rateLimitScript;
    }

    @PostMapping
    public ResponseEntity<ReactionResponse> react(
            @PathVariable String id,
            @RequestBody(required = false) ReactionRequest request,
            @AuthenticationPrincipal UserPrincipal principal,
            HttpServletRequest servletRequest
    ) {
        matchService.findMatch(id);

        String emoji = request == null || request.emoji() == null
                ? ""
                : request.emoji().trim().toLowerCase(Locale.ROOT);
        if (!ALLOWED_EMOJIS.contains(emoji)) {
            throw ApiException.badRequest("emoji must be one of: fire, shock, clap, bat");
        }

        String actorKey = principal != null
                ? "reaction:rl:u:" + principal.id()
                : "reaction:rl:ip:" + resolveClientIp(servletRequest);
        checkRateLimit(actorKey);

        String eventId = UUID.randomUUID().toString();
        long ts = System.currentTimeMillis();
        WsMessages.ReactionWsMessage msg = WsMessages.ReactionWsMessage.of(id, emoji, eventId, ts);
        matchHub.broadcastEvent(id, msg);

        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(new ReactionResponse("reaction", id, emoji, eventId, ts));
    }

    private void checkRateLimit(String key) {
        long now = System.currentTimeMillis();
        String member = now + "-" + UUID.randomUUID();
        try {
            @SuppressWarnings("unchecked")
            List<Object> result = redisTemplate.execute(
                    rateLimitScript,
                    List.of(key),
                    String.valueOf(now),
                    String.valueOf(WINDOW_MILLIS),
                    String.valueOf(MAX_REACTIONS),
                    member
            );
            if (result != null && !result.isEmpty()) {
                long allowed = result.get(0) instanceof Number n
                        ? n.longValue()
                        : Long.parseLong(String.valueOf(result.get(0)));
                if (allowed != 1L) {
                    long retryAfter = result.size() >= 3
                            ? (result.get(2) instanceof Number n ? n.longValue() : Long.parseLong(String.valueOf(result.get(2))))
                            : WINDOW_MILLIS;
                    throw ApiException.rateLimited("Too many reactions — max 6 per 5 seconds", retryAfter);
                }
            }
        } catch (DataAccessException ex) {
            log.warn("Redis unavailable for reaction rate limit, allowing temporarily: {}", ex.getMessage());
        }
    }

    private static String resolveClientIp(HttpServletRequest req) {
        String fwd = req.getHeader("X-Forwarded-For");
        if (fwd != null && !fwd.isBlank()) {
            return fwd.split(",")[0].trim();
        }
        return req.getRemoteAddr() == null ? "unknown" : req.getRemoteAddr();
    }
}
