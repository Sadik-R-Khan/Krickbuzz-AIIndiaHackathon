package com.krikbuzz.chat;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface ChatMessageRepository extends JpaRepository<ChatMessage, UUID> {

    Page<ChatMessage> findByMatchIdOrderByCreatedAtDesc(String matchId, Pageable pageable);

    List<ChatMessage> findTop200ByMatchIdOrderByCreatedAtDesc(String matchId);

    long countByMatchId(String matchId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM ChatMessage c WHERE c.matchId = :matchId")
    int deleteByMatchId(@Param("matchId") String matchId);
}
