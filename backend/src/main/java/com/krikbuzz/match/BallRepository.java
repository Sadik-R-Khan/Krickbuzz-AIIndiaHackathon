package com.krikbuzz.match;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface BallRepository extends JpaRepository<Ball, UUID> {

    List<Ball> findByMatchIdAndGameNumberOrderBySeqAsc(String matchId, int gameNumber);

    List<Ball> findByMatchIdAndSeqGreaterThanOrderBySeqAsc(String matchId, long sinceSeq);

    List<Ball> findByMatchIdAndSeqGreaterThanOrderBySeqAsc(String matchId, long sinceSeq, Pageable pageable);

    List<Ball> findByMatchIdAndGameNumberAndSeqGreaterThanOrderBySeqAsc(
            String matchId, int gameNumber, long sinceSeq, Pageable pageable
    );

    boolean existsByMatchIdAndGameNumberAndInningsAndOver(String matchId, int gameNumber, int innings, int over);

    Optional<Ball> findByMatchIdAndSeq(String matchId, long seq);

    @Modifying
    @Query("DELETE FROM Ball b WHERE b.matchId = :matchId AND b.gameNumber < :minGame")
    int deleteOldGames(@Param("matchId") String matchId, @Param("minGame") int minGame);
}
