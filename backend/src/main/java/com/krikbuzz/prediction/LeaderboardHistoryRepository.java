package com.krikbuzz.prediction;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface LeaderboardHistoryRepository extends JpaRepository<LeaderboardHistory, Long> {

    List<LeaderboardHistory> findTop15ByMatchIdOrderByCompletedAtDescIdDesc(String matchId);

    @Query("SELECT COALESCE(MAX(h.matchNumber), 0) FROM LeaderboardHistory h WHERE h.matchId = :matchId")
    int findMaxMatchNumber(@Param("matchId") String matchId);

    @Modifying
    @Query(value = """
            DELETE FROM leaderboard_history
            WHERE match_id = :matchId
              AND id NOT IN (
                  SELECT id FROM leaderboard_history
                  WHERE match_id = :matchId
                  ORDER BY completed_at DESC, id DESC
                  LIMIT 15
              )
            """, nativeQuery = true)
    int pruneOlderThanLatest15(@Param("matchId") String matchId);
}
