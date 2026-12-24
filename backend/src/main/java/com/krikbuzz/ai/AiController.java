package com.krikbuzz.ai;

import com.krikbuzz.ai.dto.AskRequest;
import com.krikbuzz.ai.dto.AskResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/matches/{id}")
public class AiController {

    private final GeminiService geminiService;

    public AiController(GeminiService geminiService) {
        this.geminiService = geminiService;
    }

    @PostMapping("/ask")
    public AskResponse ask(
            @PathVariable String id,
            @Valid @RequestBody AskRequest request
    ) {
        return geminiService.askQuestion(id, request.question());
    }
}
