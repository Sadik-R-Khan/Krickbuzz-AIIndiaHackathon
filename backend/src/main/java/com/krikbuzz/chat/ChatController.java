package com.krikbuzz.chat;

import com.krikbuzz.auth.UserPrincipal;
import com.krikbuzz.chat.dto.ChatHistoryDto;
import com.krikbuzz.chat.dto.ChatMessageDto;
import com.krikbuzz.chat.dto.SendChatRequest;
import com.krikbuzz.common.PageResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/matches/{id}/chat")
public class ChatController {

    private final ChatService chatService;

    public ChatController(ChatService chatService) {
        this.chatService = chatService;
    }

    @GetMapping
    public PageResponse<ChatMessageDto> history(
            @PathVariable String id,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size
    ) {
        return chatService.getMessages(id, page, size);
    }

    @GetMapping("/history")
    public List<ChatHistoryDto> archivedHistory(@PathVariable String id) {
        return chatService.getChatHistory(id);
    }

    @PostMapping
    public ResponseEntity<ChatMessageDto> send(
            @PathVariable String id,
            @AuthenticationPrincipal UserPrincipal principal,
            @Valid @RequestBody SendChatRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(chatService.postMessage(id, principal, request.text()));
    }
}
