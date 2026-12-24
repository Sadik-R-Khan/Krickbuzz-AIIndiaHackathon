package com.krikbuzz.ws;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.config.AppProperties;
import com.krikbuzz.match.MatchEvents;
import com.krikbuzz.match.dto.BallDto;
import com.krikbuzz.match.dto.CompactScorecardDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;

/**
 * Manages raw WebSocket subscriptions per match with a strict per-session
 * REPLAYING -> LIVE state machine guaranteeing zero duplicates and zero gaps.
 *
 * Cross-instance fan-out publishes once via Redis Pub/Sub ({@link MatchEventPublisher});
 * every instance's Redis subscriber invokes {@link #broadcastLocal(String, String)} so
 * zero double-delivery occurs on the publishing JVM.
 */
@Component
public class MatchHub {

    public static final String VIEWERS_KEY_PREFIX = "krikbuzz:viewers:";
    public static final Duration VIEWERS_TTL = Duration.ofSeconds(30);

    private static final Logger log = LoggerFactory.getLogger(MatchHub.class);

    public enum SessionState {
        REPLAYING,
        LIVE,
        CLOSED
    }

    private record QueuedFrame(boolean isBall, boolean isEphemeral, long seq, String json) {}

    private final ObjectMapper objectMapper;
    private final int maxPendingBufferEvents;
    private final MatchEventPublisher eventPublisher;
    private final StringRedisTemplate redisTemplate;

    private final Map<String, ClientSession> sessionsById = new ConcurrentHashMap<>();
    private final Map<String, Set<ClientSession>> sessionsByMatch = new ConcurrentHashMap<>();

    /**
     * Unit-test friendly constructor without Redis Pub/Sub (falls back to local delivery).
     */
    public MatchHub(ObjectMapper objectMapper, AppProperties properties) {
        this(objectMapper, properties, null, null);
    }

    public MatchHub(
            ObjectMapper objectMapper,
            AppProperties properties,
            MatchEventPublisher eventPublisher
    ) {
        this(objectMapper, properties, eventPublisher, null);
    }

    @Autowired
    public MatchHub(
            ObjectMapper objectMapper,
            AppProperties properties,
            MatchEventPublisher eventPublisher,
            StringRedisTemplate redisTemplate
    ) {
        this.objectMapper = objectMapper;
        this.maxPendingBufferEvents = properties.ws() != null && properties.ws().maxPendingBufferEvents() > 0
                ? properties.ws().maxPendingBufferEvents()
                : 2000;
        this.eventPublisher = eventPublisher;
        this.redisTemplate = redisTemplate;
    }

    public ClientSession registerSession(WebSocketSession decoratedSession, String matchId, long sinceSeq) {
        ClientSession client = new ClientSession(decoratedSession, matchId, sinceSeq);
        sessionsById.put(decoratedSession.getId(), client);
        sessionsByMatch.computeIfAbsent(matchId, k -> new CopyOnWriteArraySet<>()).add(client);
        markViewerActive(matchId);
        return client;
    }

    public boolean hasLocalSessions(String matchId) {
        return connectedCount(matchId) > 0;
    }

    public boolean hasActiveViewers(String matchId) {
        if (hasLocalSessions(matchId)) {
            return true;
        }
        if (redisTemplate == null) {
            return false;
        }
        try {
            return Boolean.TRUE.equals(redisTemplate.hasKey(VIEWERS_KEY_PREFIX + matchId));
        } catch (DataAccessException ex) {
            log.debug("Redis viewer check failed for {}: {}", matchId, ex.getMessage());
            return false;
        }
    }

    public void markViewerActive(String matchId) {
        if (redisTemplate == null) {
            return;
        }
        try {
            redisTemplate.opsForValue().set(VIEWERS_KEY_PREFIX + matchId, "1", VIEWERS_TTL);
        } catch (DataAccessException ex) {
            log.debug("Redis viewer heartbeat update skipped for {}: {}", matchId, ex.getMessage());
        }
    }

    public void replayAndGoLive(ClientSession client, List<BallDto> replayBalls, CompactScorecardDto scorecard) {
        replayAndGoLive(client, replayBalls, Map.of(), scorecard);
    }

    public void replayAndGoLive(
            ClientSession client,
            List<BallDto> replayBalls,
            Map<Long, CompactScorecardDto> scorecardsBySeq,
            CompactScorecardDto fallbackScorecard
    ) {
        for (BallDto ball : replayBalls) {
            if (ball.seq() <= client.sinceSeq) {
                continue;
            }
            CompactScorecardDto card = scorecardsBySeq.getOrDefault(ball.seq(), fallbackScorecard);
            WsBallMessage msg = WsBallMessage.from(ball, card);
            String json = serialize(msg);
            if (json == null) {
                continue;
            }
            synchronized (client.lock) {
                if (client.state == SessionState.CLOSED) {
                    return;
                }
                if (ball.seq() <= client.lastSentSeq) {
                    continue;
                }
                if (!sendRawLocked(client, json)) {
                    return;
                }
                client.lastSentSeq = ball.seq();
            }
        }

        // Atomically drain liveBuffer (filtering seq > lastSentSeq) and switch to LIVE
        synchronized (client.lock) {
            if (client.state == SessionState.CLOSED) {
                return;
            }
            while (!client.liveBuffer.isEmpty()) {
                QueuedFrame frame = client.liveBuffer.pollFirst();
                if (frame.isBall() && frame.seq() <= client.lastSentSeq) {
                    continue;
                }
                if (!sendRawLocked(client, frame.json())) {
                    return;
                }
                if (frame.isBall() && frame.seq() > client.lastSentSeq) {
                    client.lastSentSeq = frame.seq();
                }
            }
            client.state = SessionState.LIVE;
        }
    }

    /**
     * Publishes a raw serialized WS JSON frame cluster-wide via Redis Pub/Sub.
     * Falls back to {@link #broadcastLocal(String, String)} only when no publisher bean
     * is wired (e.g., pure unit tests).
     */
    public void broadcast(String matchId, String payloadJson) {
        if (payloadJson == null) {
            return;
        }
        if (eventPublisher != null) {
            eventPublisher.publish(matchId, payloadJson);
        } else {
            broadcastLocal(matchId, payloadJson);
        }
    }

    /**
     * Delivers a raw serialized WS JSON frame strictly to sessions connected to this JVM.
     */
    public void broadcastLocal(String matchId, String payloadJson) {
        if (payloadJson == null) {
            return;
        }
        Set<ClientSession> clients = sessionsByMatch.get(matchId);
        if (clients == null || clients.isEmpty()) {
            return;
        }
        // Keep cluster-wide viewer heartbeat warm while local clients remain subscribed
        markViewerActive(matchId);
        QueuedFrame frame = parseFrame(payloadJson);
        for (ClientSession client : clients) {
            deliverFrame(client, frame);
        }
    }

    public void broadcastBall(String matchId, BallDto ball, CompactScorecardDto scorecard) {
        // Never short-circuit on local connected count — remote instances may hold WS clients
        String json = serialize(WsBallMessage.from(ball, scorecard));
        if (json == null) {
            return;
        }
        broadcast(matchId, json);
    }

    public void broadcastEvent(String matchId, Object message) {
        // Never short-circuit on local connected count — remote instances may hold WS clients
        String json = serialize(message);
        if (json == null) {
            return;
        }
        broadcast(matchId, json);
    }

    public void removeSession(String sessionId) {
        ClientSession client = sessionsById.remove(sessionId);
        if (client == null) {
            return;
        }
        synchronized (client.lock) {
            client.state = SessionState.CLOSED;
            client.liveBuffer.clear();
        }
        Set<ClientSession> matchSessions = sessionsByMatch.get(client.matchId);
        if (matchSessions != null) {
            matchSessions.remove(client);
            if (matchSessions.isEmpty()) {
                sessionsByMatch.remove(client.matchId, matchSessions);
            }
        }
    }

    public int connectedCount(String matchId) {
        Set<ClientSession> clients = sessionsByMatch.get(matchId);
        return clients == null ? 0 : clients.size();
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onBallRecorded(MatchEvents.BallRecordedEvent event) {
        broadcastBall(event.matchId(), event.ball(), event.scorecard());
    }

    private QueuedFrame parseFrame(String payloadJson) {
        try {
            JsonNode root = objectMapper.readTree(payloadJson);
            String type = root.path("type").asText();
            boolean isBall = "ball".equals(type);
            boolean isEphemeral = "reaction".equals(type);
            long seq = isBall ? root.path("seq").asLong(0L) : 0L;
            return new QueuedFrame(isBall, isEphemeral, seq, payloadJson);
        } catch (IOException ex) {
            return new QueuedFrame(false, false, 0L, payloadJson);
        }
    }

    private void deliverFrame(ClientSession client, QueuedFrame frame) {
        boolean overflowed = false;
        synchronized (client.lock) {
            if (client.state == SessionState.CLOSED) {
                return;
            }
            if (client.state == SessionState.REPLAYING) {
                if (frame.isEphemeral()) {
                    return;
                }
                if (client.liveBuffer.size() >= maxPendingBufferEvents) {
                    client.state = SessionState.CLOSED;
                    client.liveBuffer.clear();
                    overflowed = true;
                } else {
                    client.liveBuffer.addLast(frame);
                }
            } else {
                if (frame.isBall() && frame.seq() <= client.lastSentSeq) {
                    return;
                }
                if (sendRawLocked(client, frame.json()) && frame.isBall() && frame.seq() > client.lastSentSeq) {
                    client.lastSentSeq = frame.seq();
                }
            }
        }
        if (overflowed) {
            log.warn("Closing slow WS session {} for match {} due to liveBuffer overflow", client.id, client.matchId);
            closeQuietly(client.session, CloseStatus.SESSION_NOT_RELIABLE);
            removeSession(client.id);
        }
    }

    private boolean sendRawLocked(ClientSession client, String json) {
        if (client.state == SessionState.CLOSED || !client.session.isOpen()) {
            client.state = SessionState.CLOSED;
            return false;
        }
        try {
            client.session.sendMessage(new TextMessage(json));
            return true;
        } catch (IOException | IllegalStateException ex) {
            log.debug("WS send failed on session {}: {}", client.id, ex.getMessage());
            client.state = SessionState.CLOSED;
            closeQuietly(client.session, CloseStatus.SESSION_NOT_RELIABLE);
            removeSession(client.id);
            return false;
        }
    }

    private String serialize(Object payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (IOException ex) {
            log.error("Failed to serialize WS payload {}", payload.getClass().getSimpleName(), ex);
            return null;
        }
    }

    private void closeQuietly(WebSocketSession session, CloseStatus status) {
        try {
            if (session.isOpen()) {
                session.close(status);
            }
        } catch (IOException ignored) {
        }
    }

    public static final class ClientSession {
        final String id;
        final WebSocketSession session;
        final String matchId;
        final long sinceSeq;
        final Object lock = new Object();
        final Deque<QueuedFrame> liveBuffer = new ArrayDeque<>();
        volatile SessionState state = SessionState.REPLAYING;
        long lastSentSeq;

        ClientSession(WebSocketSession session, String matchId, long sinceSeq) {
            this.id = session.getId();
            this.session = session;
            this.matchId = matchId;
            this.sinceSeq = sinceSeq;
            this.lastSentSeq = sinceSeq;
        }

        public String id() { return id; }
        public String matchId() { return matchId; }
        public SessionState state() { return state; }
        public long lastSentSeq() { return lastSentSeq; }
    }
}
