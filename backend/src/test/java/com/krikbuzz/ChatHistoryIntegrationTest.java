package com.krikbuzz;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.auth.User;
import com.krikbuzz.auth.UserPrincipal;
import com.krikbuzz.auth.UserRepository;
import com.krikbuzz.auth.UserRole;
import com.krikbuzz.chat.ChatService;
import com.krikbuzz.chat.dto.ChatHistoryDto;
import com.krikbuzz.chat.dto.ChatMessageDto;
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
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class ChatHistoryIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private ChatService chatService;

    @Autowired
    private MatchService matchService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void rolloverArchivesResetsAllowsFreshMessagesAndPrunesToLatest5() throws Exception {
        String matchId = "demo";
        matchService.ensureDemoMatchExists();
        String fanEmail = "chathist_" + UUID.randomUUID().toString().substring(0, 8) + "@test.com";
        User fan = userRepository.save(new User(UUID.randomUUID(), fanEmail, "Chat Fan", "hash", UserRole.FAN, Instant.now()));
        UserPrincipal principal = new UserPrincipal(fan.getId(), fan.getEmail(), fan.getName(), fan.getRole());

        jdbcTemplate.update("DELETE FROM chat_history WHERE match_id = ?", matchId);
        jdbcTemplate.update("DELETE FROM chat_messages WHERE match_id = ?", matchId);

        try {
            // 1. Seed 2 messages in Match #1 and archive+reset
            jdbcTemplate.update(
                    "INSERT INTO chat_messages (id, match_id, user_id, name, text, created_at) VALUES (?, ?, ?, ?, ?, ?)",
                    UUID.randomUUID(), matchId, fan.getId(), fan.getName(), "First cheer!", Timestamp.from(Instant.now().minusSeconds(5))
            );
            jdbcTemplate.update(
                    "INSERT INTO chat_messages (id, match_id, user_id, name, text, created_at) VALUES (?, ?, ?, ?, ?, ?)",
                    UUID.randomUUID(), matchId, fan.getId(), fan.getName(), "What a six!", Timestamp.from(Instant.now())
            );

            chatService.archiveAndResetChat(matchId, "IND 176/5 vs AUS 172/8 • IND won by 4 runs");

            // Live chat is now empty
            assertThat(chatService.getMessages(matchId, 0, 50).items()).isEmpty();
            // Archived history contains match #1 with 2 messages in chronological order
            List<ChatHistoryDto> afterFirst = chatService.getChatHistory(matchId);
            assertThat(afterFirst).hasSize(1);
            assertThat(afterFirst.get(0).matchNumber()).isEqualTo(1);
            assertThat(afterFirst.get(0).messageCount()).isEqualTo(2);
            assertThat(afterFirst.get(0).matchSummary()).contains("IND won by 4 runs");
            assertThat(afterFirst.get(0).messages()).extracting(ChatMessageDto::text)
                    .containsExactly("First cheer!", "What a six!");

            // Fresh message can be posted immediately in the new match
            ChatMessageDto fresh = chatService.postMessage(matchId, principal, "Fresh match cheer!");
            assertThat(fresh.text()).isEqualTo("Fresh match cheer!");
            assertThat(chatService.getMessages(matchId, 0, 50).items()).hasSize(1);

            // 2. Archive 6 more matches (total 7) -> must retain strictly the 5 most recent (7 down to 3)
            for (int m = 2; m <= 7; m++) {
                if (m > 2) {
                    jdbcTemplate.update(
                            "INSERT INTO chat_messages (id, match_id, user_id, name, text, created_at) VALUES (?, ?, ?, ?, ?, NOW())",
                            UUID.randomUUID(), matchId, fan.getId(), fan.getName(), "Match " + m + " cheer!"
                    );
                }
                chatService.archiveAndResetChat(matchId, "Match #" + m + " chat summary");
            }

            Integer dbCount = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM chat_history WHERE match_id = ?", Integer.class, matchId);
            assertThat(dbCount).isEqualTo(5);

            // 3. Verify public HTTP endpoint GET /api/matches/demo/chat/history returns 200 OK newest-first
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create("http://127.0.0.1:" + port + "/api/matches/" + matchId + "/chat/history"))
                    .GET()
                    .build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            assertThat(res.statusCode()).isEqualTo(200);

            JsonNode arr = objectMapper.readTree(res.body());
            assertThat(arr.isArray()).isTrue();
            assertThat(arr).hasSize(5);
            assertThat(arr.get(0).get("matchNumber").asInt()).isEqualTo(7);
            assertThat(arr.get(0).get("matchSummary").asText()).isEqualTo("Match #7 chat summary");
            assertThat(arr.get(0).get("messageCount").asInt()).isEqualTo(1);
            assertThat(arr.get(0).get("messages").get(0).get("text").asText()).isEqualTo("Match 7 cheer!");
            assertThat(arr.get(4).get("matchNumber").asInt()).isEqualTo(3);

            // Live GET /api/matches/demo/chat returns empty items array
            HttpResponse<String> liveRes = http.send(
                    HttpRequest.newBuilder()
                            .uri(URI.create("http://127.0.0.1:" + port + "/api/matches/" + matchId + "/chat"))
                            .GET()
                            .build(),
                    HttpResponse.BodyHandlers.ofString()
            );
            assertThat(liveRes.statusCode()).isEqualTo(200);
            assertThat(objectMapper.readTree(liveRes.body()).get("items")).isEmpty();
        } finally {
            jdbcTemplate.update("DELETE FROM chat_history WHERE match_id = ?", matchId);
            jdbcTemplate.update("DELETE FROM chat_messages WHERE match_id = ?", matchId);
            userRepository.deleteById(fan.getId());
        }
    }
}
