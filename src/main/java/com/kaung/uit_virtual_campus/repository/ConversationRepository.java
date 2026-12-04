package com.kaung.uit_virtual_campus.repository;

import com.kaung.uit_virtual_campus.entity.Conversation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ConversationRepository extends JpaRepository<Conversation, Long> {

    Optional<Conversation> findByDirectKey(String directKey);

    @Query("""
            SELECT c FROM Conversation c
            JOIN ConversationParticipant cp ON cp.conversation = c
            WHERE cp.id.userId = :userId
            ORDER BY CASE WHEN c.type = com.kaung.uit_virtual_campus.entity.ConversationType.SAVED THEN 0 ELSE 1 END ASC,
                     COALESCE(c.lastMessageAt, c.createdAt) DESC,
                     c.conversationId DESC
            """)
    List<Conversation> findUserConversationsOrderByActivity(@Param("userId") UUID userId);
}
