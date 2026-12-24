package com.krikbuzz.prediction;

import com.krikbuzz.auth.UserPrincipal;
import com.krikbuzz.prediction.dto.LeaderboardEntryDto;
import com.krikbuzz.prediction.dto.LeaderboardHistoryDto;
import com.krikbuzz.prediction.dto.PredictionDto;
import com.krikbuzz.prediction.dto.SubmitPredictionRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/matches/{id}")
public class PredictionController {

    private final PredictionService predictionService;

    public PredictionController(PredictionService predictionService) {
        this.predictionService = predictionService;
    }

    @PostMapping("/predictions")
    public ResponseEntity<PredictionDto> submitPrediction(
            @PathVariable String id,
            @AuthenticationPrincipal UserPrincipal principal,
            @Valid @RequestBody SubmitPredictionRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(predictionService.submitPrediction(id, principal.id(), request));
    }

    @GetMapping("/predictions/me")
    public List<PredictionDto> myPredictions(
            @PathVariable String id,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        return predictionService.getUserPredictions(id, principal.id());
    }

    @GetMapping("/leaderboard")
    public List<LeaderboardEntryDto> leaderboard(@PathVariable String id) {
        return predictionService.getLeaderboard(id);
    }

    @GetMapping("/leaderboard/history")
    public List<LeaderboardHistoryDto> leaderboardHistory(@PathVariable String id) {
        return predictionService.getLeaderboardHistory(id);
    }
}
