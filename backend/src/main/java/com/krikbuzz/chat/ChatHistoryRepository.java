package com.krikbuzz.chat;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface ChatHistoryRepository extends JpaRepository<ChatHistory, Long> {

    List<ChatHistory> findTop5ByMatchIdOrderByCompletedAtDescIdDesc(String matchId);

    @Query("SELECT COALESCE(MAX(h.matchNumber), 0) FROM ChatHistory h WHERE h.matchId = :matchId")
    int findMaxMatchNumber(@Param("matchId") String matchId);

    @Modifying
    @Query(value = """
            DELETE FROM chat_history
            WHERE match_id = :matchId
              AND id NOT IN (
                  SELECT id FROM chat_history
                  WHERE match_id = :matchId
                  ORDER BY completed_at DESC, id DESC
                  LIMIT 5
              )
            """, nativeQuery = true)
    int pruneOlderThanLatest5(@Param("matchId") String matchId);
}
