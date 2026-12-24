package com.krikbuzz.ws;

import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.Map;

/**
 * Public handshake interceptor for /ws?matchId={id}&since={seq}.
 * No JWT required to connect.
 */
@Component
public class WsAuthHandshakeInterceptor implements HandshakeInterceptor {

    public static final String ATTR_MATCH_ID = "matchId";
    public static final String ATTR_SINCE = "since";

    @Override
    public boolean beforeHandshake(
            ServerHttpRequest request,
            ServerHttpResponse response,
            WebSocketHandler wsHandler,
            Map<String, Object> attributes
    ) {
        var params = UriComponentsBuilder.fromUri(request.getURI()).build().getQueryParams();
        String matchIdParam = params.getFirst("matchId");
        if (matchIdParam == null || matchIdParam.isBlank()) {
            response.setStatusCode(HttpStatus.BAD_REQUEST);
            return false;
        }

        long since = 0L;
        String sinceParam = params.getFirst("since");
        if (sinceParam != null && !sinceParam.isBlank()) {
            try {
                since = Math.max(0L, Long.parseLong(sinceParam.trim()));
            } catch (NumberFormatException ex) {
                response.setStatusCode(HttpStatus.BAD_REQUEST);
                return false;
            }
        }

        attributes.put(ATTR_MATCH_ID, matchIdParam.trim());
        attributes.put(ATTR_SINCE, since);
        return true;
    }

    @Override
    public void afterHandshake(
            ServerHttpRequest request,
            ServerHttpResponse response,
            WebSocketHandler wsHandler,
            Exception exception
    ) {
        // no-op
    }
}
