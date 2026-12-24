package com.krikbuzz.prediction;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface PredictionRepository extends JpaRepository<Prediction, UUID> {

    List<Prediction> findByMatchIdAndUserIdOrderByCreatedAtDesc(String matchId, UUID userId);

    List<Prediction> findByMatchIdAndGameNumberAndStatusAndInningsAndOver(
            String matchId, int gameNumber, PredictionStatus status, int innings, int over
    );

    boolean existsByMatchIdAndGameNumberAndUserIdAndInningsAndOver(
            String matchId, int gameNumber, UUID userId, int innings, int over
    );

    /**
     * Race-safe atomic insert using PostgreSQL ON CONFLICT DO NOTHING.
     * Returns 1 if inserted, 0 if duplicate (no noisy 23505 stack trace in logs).
     */
    @Modifying
    @Query(value = """
            INSERT INTO predictions (
                id, match_id, user_id, game_number, innings, over_number, bucket,
                status, points_awarded, created_at
            )
            VALUES (
                :id, :matchId, :userId, :gameNumber, :innings, :over, :bucket,
                'PENDING', 0, :createdAt
            )
            ON CONFLICT (match_id, game_number, user_id, innings, over_number) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(
            @Param("id") UUID id,
            @Param("matchId") String matchId,
            @Param("userId") UUID userId,
            @Param("gameNumber") int gameNumber,
            @Param("innings") int innings,
            @Param("over") int over,
            @Param("bucket") String bucket,
            @Param("createdAt") Instant createdAt
    );

    interface LeaderboardRow {
        UUID getUserId();
        String getName();
        long getTotalPoints();
        long getSettledCount();
        long getCorrectCount();
    }

    @Query("""
            SELECT p.userId AS userId,
                   u.name AS name,
                   SUM(p.pointsAwarded) AS totalPoints,
                   COUNT(p.id) AS settledCount,
                   SUM(CASE WHEN p.pointsAwarded = 10 THEN 1 ELSE 0 END) AS correctCount
            FROM Prediction p
            JOIN User u ON u.id = p.userId
            WHERE p.matchId = :matchId
              AND p.status = 'SETTLED'
            GROUP BY p.userId, u.name
            ORDER BY SUM(p.pointsAwarded) DESC, SUM(CASE WHEN p.pointsAwarded = 10 THEN 1 ELSE 0 END) DESC, u.name ASC
            """)
    List<LeaderboardRow> findLeaderboard(@Param("matchId") String matchId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM Prediction p WHERE p.matchId = :matchId")
    int deleteByMatchId(@Param("matchId") String matchId);
}
