package com.krikbuzz.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.ws.MatchEventPublisher;
import com.krikbuzz.ws.MatchHub;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

import java.nio.charset.StandardCharsets;

/**
 * Wires Redis Pub/Sub subscription on channel {@code krikbuzz:match:events}
 * to fan out every published WebSocket payload to local JVM sessions.
 */
@Configuration
public class RedisPubSubConfig {

    private static final Logger log = LoggerFactory.getLogger(RedisPubSubConfig.class);

    @Bean
    public ChannelTopic matchEventsTopic() {
        return new ChannelTopic(MatchEventPublisher.CHANNEL);
    }

    @Bean
    public RedisMessageListenerContainer redisMessageListenerContainer(
            RedisConnectionFactory connectionFactory,
            ChannelTopic matchEventsTopic,
            MatchHub matchHub,
            ObjectMapper objectMapper
    ) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);

        MessageListener listener = (message, pattern) -> {
            String raw = new String(message.getBody(), StandardCharsets.UTF_8);
            try {
                MatchEventPublisher.MatchEventEnvelope env =
                        objectMapper.readValue(raw, MatchEventPublisher.MatchEventEnvelope.class);
                if (env.matchId() != null && env.payloadJson() != null) {
                    matchHub.broadcastLocal(env.matchId(), env.payloadJson());
                }
            } catch (Exception ex) {
                log.warn("Failed to process Redis Pub/Sub message on {}: {}",
                        MatchEventPublisher.CHANNEL, ex.getMessage());
            }
        };

        container.addMessageListener(listener, matchEventsTopic);
        return container;
    }
}
