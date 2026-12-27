package com.krikbuzz;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.prediction.LeaderboardHistoryRepository;
import com.krikbuzz.prediction.PredictionService;
import com.krikbuzz.prediction.dto.LeaderboardEntryDto;
import com.krikbuzz.prediction.dto.LeaderboardHistoryDto;
import com.krikbuzz.prediction.dto.SubmitPredictionRequest;
import com.krikbuzz.auth.User;
import com.krikbuzz.auth.UserRepository;
import com.krikbuzz.auth.UserRole;
import com.krikbuzz.match.Match;
import com.krikbuzz.match.MatchRepository;
import com.krikbuzz.match.MatchService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class LeaderboardHistoryIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private PredictionService predictionService;

    @Autowired
    private LeaderboardHistoryRepository historyRepository;

    @Autowired
    private MatchService matchService;

    @Autowired
    private MatchRepository matchRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void rolloverArchivesResetsAllowsFreshOver1AndPrunesToLatest15() throws Exception {
        String testMatchId = "demo";
        Match demo = matchService.ensureDemoMatchExists();
        String fanEmail = "lbhist_" + UUID.randomUUID().toString().substring(0, 8) + "@test.com";
        User fan = userRepository.save(new User(UUID.randomUUID(), fanEmail, "History Fan", "hash", UserRole.FAN, Instant.now()));

        // Clean prior history rows for deterministic count assertions
        jdbcTemplate.update("DELETE FROM leaderboard_history WHERE match_id = ?", testMatchId);
        jdbcTemplate.update("DELETE FROM predictions WHERE match_id = ?", testMatchId);

        try {
            // Seed a settled prediction in current demo game and archive+reset it
            UUID predId = UUID.randomUUID();
            jdbcTemplate.update("""
                    INSERT INTO predictions (
                        id, match_id, user_id, game_number, innings, over_number, bucket,
                        actual_runs, actual_bucket, status, points_awarded, created_at, settled_at
                    ) VALUES (?, ?, ?, ?, 1, 1, '6-10', 8, '6-10', 'SETTLED', 10, NOW(), NOW())
                    """, predId, testMatchId, fan.getId(), demo.getGameNumber());

            List<LeaderboardEntryDto> beforeReset = predictionService.getLeaderboard(testMatchId);
            assertThat(beforeReset).hasSize(1);
            assertThat(beforeReset.get(0).totalPoints()).isEqualTo(10L);

            predictionService.archiveAndResetLeaderboard(testMatchId, "IND 182/6 vs AUS 178/8 • IND won by 4 runs");

            // Live leaderboard is now empty
            assertThat(predictionService.getLeaderboard(testMatchId)).isEmpty();
            // History contains the archived match #1
            List<LeaderboardHistoryDto> afterFirst = predictionService.getLeaderboardHistory(testMatchId);
            assertThat(afterFirst).hasSize(1);
            assertThat(afterFirst.get(0).matchNumber()).isEqualTo(1);
            assertThat(afterFirst.get(0).matchSummary()).contains("IND won by 4 runs");
            assertThat(afterFirst.get(0).entries()).hasSize(1);
            assertThat(afterFirst.get(0).entries().get(0).totalPoints()).isEqualTo(10L);

            // Simulate 16 more finished matches (total 17) -> must retain strictly the 15 most recent
            for (int m = 2; m <= 17; m++) {
                jdbcTemplate.update("""
                        INSERT INTO predictions (
                            id, match_id, user_id, game_number, innings, over_number, bucket,
                            actual_runs, actual_bucket, status, points_awarded, created_at, settled_at
                        ) VALUES (?, ?, ?, ?, 1, 1, '0-5', 4, '0-5', 'SETTLED', ?, NOW(), NOW())
                        """, UUID.randomUUID(), testMatchId, fan.getId(), demo.getGameNumber() + m, m);

                predictionService.archiveAndResetLeaderboard(testMatchId, "Match #" + m + " summary");
            }

            Integer dbCount = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM leaderboard_history WHERE match_id = ?", Integer.class, testMatchId);
            assertThat(dbCount).isEqualTo(15);

            // Verify public HTTP endpoint returns 200 OK newest-first (17 down to 3)
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create("http://127.0.0.1:" + port + "/api/matches/" + testMatchId + "/leaderboard/history"))
                    .GET()
                    .build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            assertThat(res.statusCode()).isEqualTo(200);

            JsonNode arr = objectMapper.readTree(res.body());
            assertThat(arr.isArray()).isTrue();
            assertThat(arr).hasSize(15);
            assertThat(arr.get(0).get("matchNumber").asInt()).isEqualTo(17);
            assertThat(arr.get(0).get("matchSummary").asText()).isEqualTo("Match #17 summary");
            assertThat(arr.get(14).get("matchNumber").asInt()).isEqualTo(3);

            // Same fan can submit a fresh Over 1 prediction on a brand-new innings 1 match without 409
            jdbcTemplate.update("DELETE FROM balls WHERE match_id = ? AND game_number = ?", testMatchId, demo.getGameNumber() + 99);
            jdbcTemplate.update("UPDATE matches SET game_number = ?, current_innings = 1, status = 'LIVE', target_runs = NULL WHERE id = ?",
                    demo.getGameNumber() + 99, testMatchId);
            var freshPred = predictionService.submitPrediction(
                    testMatchId, fan.getId(), new SubmitPredictionRequest(1, 1, "6-10"));
            assertThat(freshPred.over()).isEqualTo(1);
            assertThat(freshPred.innings()).isEqualTo(1);
        } finally {
            jdbcTemplate.update("DELETE FROM leaderboard_history WHERE match_id = ?", testMatchId);
            jdbcTemplate.update("DELETE FROM predictions WHERE match_id = ?", testMatchId);
            jdbcTemplate.update("UPDATE matches SET game_number = ?, current_innings = ?, status = ? WHERE id = ?",
                    demo.getGameNumber(), demo.getCurrentInnings(), demo.getStatus().name(), testMatchId);
            userRepository.deleteById(fan.getId());
        }
    }
}
