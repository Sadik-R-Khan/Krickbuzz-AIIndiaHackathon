package com.krikbuzz.match;

import com.krikbuzz.match.dto.BallDto;
import com.krikbuzz.match.dto.BallsResponse;
import com.krikbuzz.match.dto.MatchDetailDto;
import com.krikbuzz.match.dto.MatchSummaryDto;
import com.krikbuzz.match.dto.RecordBallRequest;
import com.krikbuzz.match.dto.ScorecardDto;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/matches")
public class MatchController {

    private final MatchService matchService;

    public MatchController(MatchService matchService) {
        this.matchService = matchService;
    }

    @GetMapping
    public List<MatchSummaryDto> listMatches() {
        return matchService.listMatches();
    }

    @GetMapping("/{id}")
    public MatchDetailDto getMatch(@PathVariable String id) {
        return matchService.getMatchDetail(id);
    }

    @GetMapping("/{id}/scorecard")
    public ScorecardDto getScorecard(@PathVariable String id) {
        return matchService.getScorecard(id);
    }

    @GetMapping("/{id}/balls")
    public BallsResponse getBalls(
            @PathVariable String id,
            @RequestParam(defaultValue = "0") long since
    ) {
        return matchService.getBallsSince(id, since);
    }

    @PostMapping("/{id}/balls")
    public ResponseEntity<BallDto> recordBall(
            @PathVariable String id,
            @Valid @RequestBody RecordBallRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED).body(matchService.recordBall(id, request));
    }

    @PostMapping("/{id}/simulate")
    public BallDto simulate(@PathVariable String id) {
        return matchService.simulateOneBall(id);
    }
}
