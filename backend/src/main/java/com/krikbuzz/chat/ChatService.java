package com.krikbuzz.chat;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.ai.dto.ModerationResult;
import com.krikbuzz.auth.UserPrincipal;
import com.krikbuzz.chat.dto.ChatHistoryDto;
import com.krikbuzz.chat.dto.ChatMessageDto;
import com.krikbuzz.common.ApiException;
import com.krikbuzz.common.PageResponse;
import com.krikbuzz.match.MatchEvents;
import com.krikbuzz.match.MatchService;
import com.krikbuzz.ws.MatchHub;
import com.krikbuzz.ws.WsMessages;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

@Service
public class ChatService {

    private static final Logger log = LoggerFactory.getLogger(ChatService.class);
    private static final TypeReference<List<ChatMessageDto>> MESSAGES_TYPE = new TypeReference<>() {};

    private final ChatMessageRepository chatMessageRepository;
    private final ChatHistoryRepository chatHistoryRepository;
    private final RedisChatRateLimiter rateLimiter;
    private final ChatModerationService moderationService;
    private final MatchService matchService;
    private final MatchHub matchHub;
    private final ObjectMapper objectMapper;

    public ChatService(
            ChatMessageRepository chatMessageRepository,
            ChatHistoryRepository chatHistoryRepository,
            RedisChatRateLimiter rateLimiter,
            ChatModerationService moderationService,
            MatchService matchService,
            MatchHub matchHub,
            ObjectMapper objectMapper
    ) {
        this.chatMessageRepository = chatMessageRepository;
        this.chatHistoryRepository = chatHistoryRepository;
        this.rateLimiter = rateLimiter;
        this.moderationService = moderationService;
        this.matchService = matchService;
        this.matchHub = matchHub;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public PageResponse<ChatMessageDto> getMessages(String matchId, int page, int size) {
        matchService.findMatch(matchId);
        int safePage = Math.max(0, page);
        int safeSize = Math.max(1, Math.min(size, 100));
        Page<ChatMessage> result = chatMessageRepository
                .findByMatchIdOrderByCreatedAtDesc(matchId, PageRequest.of(safePage, safeSize));
        List<ChatMessageDto> items = result.getContent().stream()
                .map(ChatMessageDto::from)
                .toList();
        return new PageResponse<>(items, safePage, safeSize, result.getTotalElements(), result.getTotalPages());
    }

    @Transactional(readOnly = true)
    public List<ChatHistoryDto> getChatHistory(String matchId) {
        matchService.findMatch(matchId);
        List<ChatHistory> rows = chatHistoryRepository.findTop5ByMatchIdOrderByCompletedAtDescIdDesc(matchId);
        List<ChatHistoryDto> result = new ArrayList<>(rows.size());
        for (ChatHistory row : rows) {
            List<ChatMessageDto> messages = parseMessages(row.getMessagesJson());
            result.add(new ChatHistoryDto(
                    row.getId(),
                    row.getMatchNumber(),
                    row.getMatchSummary(),
                    row.getCompletedAt(),
                    row.getMessageCount(),
                    messages
            ));
        }
        return result;
    }

    /**
     * Archives up to the latest 200 chat messages of the finished match (chronologically),
     * enforces the 5-match retention cap, deletes live chat rows for matchId so the new match
     * starts clean, and broadcasts a chat_reset WebSocket event over Redis Pub/Sub.
     */
    @Transactional
    public void archiveAndResetChat(String matchId, String matchSummary) {
        List<ChatMessage> recentDesc = new ArrayList<>(
                chatMessageRepository.findTop200ByMatchIdOrderByCreatedAtDesc(matchId)
        );
        Collections.reverse(recentDesc);
        List<ChatMessageDto> dtos = recentDesc.stream().map(ChatMessageDto::from).toList();

        if (!dtos.isEmpty()) {
            try {
                int nextMatchNumber = chatHistoryRepository.findMaxMatchNumber(matchId) + 1;
                String safeSummary = (matchSummary == null || matchSummary.isBlank())
                        ? "Completed match #" + nextMatchNumber
                        : (matchSummary.length() > 255 ? matchSummary.substring(0, 255) : matchSummary);
                String messagesJson = objectMapper.writeValueAsString(dtos);
                chatHistoryRepository.save(new ChatHistory(
                        matchId, nextMatchNumber, safeSummary, Instant.now(), dtos.size(), messagesJson
                ));
                chatHistoryRepository.flush();
                chatHistoryRepository.pruneOlderThanLatest5(matchId);
            } catch (Exception ex) {
                log.error("Failed to archive chat history for match {}: {}", matchId, ex.getMessage());
            }
        }

        chatMessageRepository.deleteByMatchId(matchId);
        matchHub.broadcastEvent(matchId, WsMessages.ChatResetWsMessage.of(matchId));
    }

    @Order(30)
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onMatchRolledOver(MatchEvents.MatchRolledOverEvent event) {
        archiveAndResetChat(event.matchId(), event.matchSummary());
    }

    @Transactional
    public ChatMessageDto postMessage(String matchId, UserPrincipal principal, String rawText) {
        matchService.findMatch(matchId);

        String trimmed = rawText == null ? "" : rawText.trim();
        if (trimmed.isEmpty() || trimmed.length() > 500) {
            throw ApiException.badRequest("text must be between 1 and 500 characters");
        }

        // 1. Moderation check -> 422 Unprocessable Entity (NOT saved, NOT broadcast, does not consume clean chat quota)
        ModerationResult mod = moderationService.moderate(trimmed);
        if (!mod.allowed()) {
            throw ApiException.unprocessableEntity("Message rejected by moderation: " + mod.reason());
        }

        // 2. Redis sliding-window rate limit (max 5 messages per 10 seconds per user) -> 429
        RedisChatRateLimiter.RateLimitResult rl = rateLimiter.check(principal.id());
        if (!rl.allowed()) {
            throw ApiException.rateLimited("Rate limit exceeded: max 5 messages per 10 seconds", rl.retryAfterMs());
        }

        // 3. Persist & broadcast clean message
        ChatMessage saved = new ChatMessage(
                UUID.randomUUID(),
                matchId,
                principal.id(),
                principal.name(),
                trimmed,
                Instant.now()
        );
        chatMessageRepository.save(saved);

        ChatMessageDto dto = ChatMessageDto.from(saved);
        matchHub.broadcastEvent(matchId, WsMessages.ChatWsMessage.of(matchId, dto));
        return dto;
    }

    private List<ChatMessageDto> parseMessages(String json) {
        try {
            return objectMapper.readValue(json, MESSAGES_TYPE);
        } catch (Exception ex) {
            log.warn("Failed to parse archived chat messages JSON: {}", ex.getMessage());
            return List.of();
        }
    }
}
