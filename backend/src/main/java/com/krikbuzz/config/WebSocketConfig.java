package com.krikbuzz.config;

import com.krikbuzz.ws.MatchWebSocketHandler;
import com.krikbuzz.ws.WsAuthHandshakeInterceptor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

import java.util.List;

/**
 * Raw RFC 6455 WebSocket configuration using TextWebSocketHandler at /ws.
 * Intentionally no STOMP, SockJS, or message broker.
 */
@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {

    private final MatchWebSocketHandler matchWebSocketHandler;
    private final WsAuthHandshakeInterceptor handshakeInterceptor;
    private final AppProperties properties;

    public WebSocketConfig(
            MatchWebSocketHandler matchWebSocketHandler,
            WsAuthHandshakeInterceptor handshakeInterceptor,
            AppProperties properties
    ) {
        this.matchWebSocketHandler = matchWebSocketHandler;
        this.handshakeInterceptor = handshakeInterceptor;
        this.properties = properties;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        List<String> origins = properties.cors() != null && properties.cors().allowedOrigins() != null
                ? properties.cors().allowedOrigins()
                : List.of("http://localhost:3000", "http://localhost:5173");

        registry.addHandler(matchWebSocketHandler, "/ws")
                .addInterceptors(handshakeInterceptor)
                .setAllowedOrigins(origins.toArray(String[]::new));
    }
}
