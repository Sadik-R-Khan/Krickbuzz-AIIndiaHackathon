package com.krikbuzz.ai;

import com.krikbuzz.ai.dto.AskRequest;
import com.krikbuzz.ai.dto.AskResponse;
import com.krikbuzz.match.dto.MatchSummaryResponse;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Optional;

@RestController
@RequestMapping("/api/matches/{id}")
public class AiController {

    private final GeminiService geminiService;
    private final TtsService ttsService;

    public AiController(GeminiService geminiService, TtsService ttsService) {
        this.geminiService = geminiService;
        this.ttsService = ttsService;
    }

    @PostMapping("/ask")
    public AskResponse ask(
            @PathVariable String id,
            @Valid @RequestBody AskRequest request
    ) {
        return geminiService.askQuestion(id, request.question(), request.history());
    }

    @GetMapping("/summary")
    public MatchSummaryResponse summary(
            @PathVariable String id,
            @RequestParam(defaultValue = "en") String lang
    ) {
        return geminiService.getInningsSummary(id, lang);
    }

    @GetMapping("/balls/{seq}/audio")
    public ResponseEntity<byte[]> ballAudio(
            @PathVariable String id,
            @PathVariable long seq,
            @RequestParam(defaultValue = "en") String lang
    ) {
        Optional<byte[]> wav = ttsService.getBallAudio(id, seq, lang);
        if (wav.isEmpty()) {
            return ResponseEntity.noContent().build();
        }
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("audio/wav"))
                .body(wav.get());
    }
}
