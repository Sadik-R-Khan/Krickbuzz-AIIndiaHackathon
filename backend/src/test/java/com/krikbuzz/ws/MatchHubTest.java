package com.krikbuzz.ws;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.krikbuzz.config.AppProperties;
import com.krikbuzz.match.ExtraType;
import com.krikbuzz.match.dto.BallDto;
import com.krikbuzz.match.dto.CompactScorecardDto;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketExtension;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;

import java.net.InetSocketAddress;
import java.net.URI;
import java.security.Principal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class MatchHubTest {

    @Test
    void replaysFlatJsonBallsDrainsLiveBufferWithoutDuplicatesAndTransitionsToLive() throws Exception {
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        AppProperties props = new AppProperties(
                null, null, null, null, null, null,
                new AppProperties.Ws(2000, 65536, 100),
                null
        );
        MatchHub hub = new MatchHub(mapper, props);

        RecordingWebSocketSession rawSession = new RecordingWebSocketSession("sess-1");
        WebSocketSession safeSession = new ConcurrentWebSocketSessionDecorator(rawSession, 2000, 64 * 1024);

        MatchHub.ClientSession client = hub.registerSession(safeSession, "demo", 1L);
        assertThat(client.state()).isEqualTo(MatchHub.SessionState.REPLAYING);

        CompactScorecardDto card = new CompactScorecardDto(15, 0, "0.3", 30.0, 3, 1, null, null);
        BallDto b1 = sampleBall(1, 1);
        BallDto b2 = sampleBall(2, 4);
        BallDto b3 = sampleBall(3, 6);
        BallDto b4 = sampleBall(4, 2);
        BallDto b5 = sampleBall(5, 1);

        // Live balls arriving DURING replay (b3 overlaps with replay -> MUST be deduped!)
        hub.broadcastBall("demo", b3, card);
        hub.broadcastBall("demo", b4, card);
        hub.broadcastEvent("demo", WsMessages.CommentaryMessage.of("demo", 4, "Four!"));

        // Replay DB balls with since=1 (b1 filtered out, b2 and b3 replayed)
        hub.replayAndGoLive(client, List.of(b1, b2, b3), card);
        assertThat(client.state()).isEqualTo(MatchHub.SessionState.LIVE);
        assertThat(client.lastSentSeq()).isEqualTo(4L);

        // Now LIVE ball b5 arrives
        hub.broadcastBall("demo", b5, card);
        assertThat(client.lastSentSeq()).isEqualTo(5L);

        List<JsonNode> parsed = new ArrayList<>();
        for (TextMessage tm : rawSession.sentMessages) {
            parsed.add(mapper.readTree(tm.getPayload()));
        }

        // Verify flat JSON shape on every ball message
        List<Long> ballSeqs = new ArrayList<>();
        for (JsonNode n : parsed) {
            String type = n.get("type").asText();
            if ("ball".equals(type)) {
                assertThat(n.has("seq")).isTrue();
                assertThat(n.has("payload")).isFalse();
                assertThat(n.has("matchId")).isTrue();
                assertThat(n.has("isLegal")).isTrue();
                assertThat(n.has("isWicket")).isTrue();
                assertThat(n.has("scorecard")).isTrue();
                assertThat(n.get("matchId").asText()).isEqualTo("demo");
                ballSeqs.add(n.get("seq").asLong());
            }
        }

        // Exact order, zero duplicates, zero gaps
        assertThat(ballSeqs).containsExactly(2L, 3L, 4L, 5L);

        // Commentary event also uses exact lowercase top-level type
        assertThat(parsed.stream().map(n -> n.get("type").asText()).toList())
                .containsExactly("ball", "ball", "ball", "commentary", "ball");
    }

    private static BallDto sampleBall(long seq, int runs) {
        return new BallDto(
                UUID.randomUUID(), "demo", seq, 1, 1, (int) seq,
                runs, ExtraType.NONE, 0, runs, true, false, null,
                "R. Sharma", "Y. Jaiswal", "M. Starc", null, null, null, Instant.now()
        );
    }

    private static final class RecordingWebSocketSession implements WebSocketSession {
        private final String id;
        private final Map<String, Object> attributes = new HashMap<>();
        private final List<TextMessage> sentMessages = new ArrayList<>();
        private volatile boolean open = true;

        RecordingWebSocketSession(String id) { this.id = id; }

        @Override public String getId() { return id; }
        @Override public URI getUri() { return URI.create("ws://localhost:8080/ws?matchId=demo&since=1"); }
        @Override public HttpHeaders getHandshakeHeaders() { return HttpHeaders.EMPTY; }
        @Override public Map<String, Object> getAttributes() { return attributes; }
        @Override public Principal getPrincipal() { return null; }
        @Override public InetSocketAddress getLocalAddress() { return null; }
        @Override public InetSocketAddress getRemoteAddress() { return null; }
        @Override public String getAcceptedProtocol() { return null; }
        @Override public void setTextMessageSizeLimit(int messageSizeLimit) {}
        @Override public int getTextMessageSizeLimit() { return 65536; }
        @Override public void setBinaryMessageSizeLimit(int messageSizeLimit) {}
        @Override public int getBinaryMessageSizeLimit() { return 65536; }
        @Override public List<WebSocketExtension> getExtensions() { return List.of(); }

        @Override
        public void sendMessage(WebSocketMessage<?> message) {
            if (message instanceof TextMessage tm) {
                sentMessages.add(tm);
            }
        }

        @Override public boolean isOpen() { return open; }
        @Override public void close() { open = false; }
        @Override public void close(CloseStatus status) { open = false; }
    }
}
