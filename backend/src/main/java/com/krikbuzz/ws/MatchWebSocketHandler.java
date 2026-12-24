package com.krikbuzz.ws;

import com.krikbuzz.config.AppProperties;
import com.krikbuzz.match.MatchService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;

@Component
public class MatchWebSocketHandler extends TextWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(MatchWebSocketHandler.class);

    private final MatchHub matchHub;
    private final MatchService matchService;
    private final int sendTimeLimitMs;
    private final int bufferSizeLimitBytes;

    public MatchWebSocketHandler(
            MatchHub matchHub,
            MatchService matchService,
            AppProperties properties
    ) {
        this.matchHub = matchHub;
        this.matchService = matchService;
        this.sendTimeLimitMs = properties.ws() != null && properties.ws().sendTimeLimitMs() > 0
                ? properties.ws().sendTimeLimitMs()
                : 2000;
        this.bufferSizeLimitBytes = properties.ws() != null && properties.ws().bufferSizeLimitBytes() > 0
                ? properties.ws().bufferSizeLimitBytes()
                : 64 * 1024;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession rawSession) throws Exception {
        // STRICT RULE: Wrap EVERY incoming WebSocketSession immediately before storing or writing.
        WebSocketSession safeSession = new ConcurrentWebSocketSessionDecorator(
                rawSession, sendTimeLimitMs, bufferSizeLimitBytes
        );

        String matchId = (String) rawSession.getAttributes().get(WsAuthHandshakeInterceptor.ATTR_MATCH_ID);
        Long sinceAttr = (Long) rawSession.getAttributes().get(WsAuthHandshakeInterceptor.ATTR_SINCE);
        long since = sinceAttr != null ? sinceAttr : 0L;

        if (matchId == null || matchId.isBlank()) {
            safeSession.close(CloseStatus.BAD_DATA.withReason("matchId query parameter is required"));
            return;
        }

        // Verify match exists before registering
        try {
            matchService.findMatch(matchId);
        } catch (Exception ex) {
            safeSession.close(CloseStatus.BAD_DATA.withReason("Match not found"));
            return;
        }

        // Step 1: Register in REPLAYING BEFORE querying DB so zero live balls are missed
        MatchHub.ClientSession client = matchHub.registerSession(safeSession, matchId, since);

        // Step 2: Load replay balls & exact per-game scorecards
        // (since <= 0 returns ONLY active game; since > 0 returns retained balls with seq > since)
        MatchService.ReplayData replayData = matchService.getReplayData(matchId, since);

        // Step 3: Replay DB balls, drain liveBuffer filtering seq > lastSentSeq, transition to LIVE
        matchHub.replayAndGoLive(client, replayData.balls(), replayData.scorecardsBySeq(), replayData.activeScorecard());
        log.debug("WS session {} joined match {} (since={}, replayed={})",
                safeSession.getId(), matchId, since, replayData.balls().size());
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        // Raw public match feed; ignore client frames gracefully
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        matchHub.removeSession(session.getId());
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        log.debug("WS transport error on session {}: {}", session.getId(), exception.getMessage());
        matchHub.removeSession(session.getId());
    }
}
