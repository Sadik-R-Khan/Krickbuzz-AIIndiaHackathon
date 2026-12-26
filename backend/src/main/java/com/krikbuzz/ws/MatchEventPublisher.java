package com.krikbuzz.ws;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Publishes serialized WebSocket event payloads to the shared Redis Pub/Sub channel
 * so every backend instance fans out identically to its local WebSocket sessions.
 */
@Component
public class MatchEventPublisher {

    public static final String CHANNEL = "krikbuzz:match:events";

    private static final Logger log = LoggerFactory.getLogger(MatchEventPublisher.class);

    public record MatchEventEnvelope(String matchId, String payloadJson) {}

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public MatchEventPublisher(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    public void publish(String matchId, String payloadJson) {
        try {
            String envelope = objectMapper.writeValueAsString(new MatchEventEnvelope(matchId, payloadJson));
            redisTemplate.convertAndSend(CHANNEL, envelope);
        } catch (JsonProcessingException ex) {
            log.error("Failed to serialize Redis Pub/Sub envelope for match {}: {}", matchId, ex.getMessage());
        }
    }
}
