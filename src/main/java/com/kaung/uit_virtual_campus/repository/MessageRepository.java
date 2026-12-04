package com.kaung.uit_virtual_campus.repository;

import com.kaung.uit_virtual_campus.entity.Message;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MessageRepository extends JpaRepository<Message, Long> {

    @Query("""
            SELECT m FROM Message m
            JOIN FETCH m.sender s
            LEFT JOIN FETCH m.replyToMessage r
            LEFT JOIN FETCH r.sender rs
            WHERE m.conversation.conversationId = :conversationId
              AND (:beforeId IS NULL OR m.messageId < :beforeId)
            ORDER BY m.messageId DESC
            """)
    List<Message> findPageByConversationId(
            @Param("conversationId") Long conversationId,
            @Param("beforeId") Long beforeId,
            Pageable pageable
    );

    @Query("""
            SELECT m FROM Message m
            JOIN FETCH m.sender s
            LEFT JOIN FETCH m.replyToMessage r
            LEFT JOIN FETCH r.sender rs
            WHERE m.messageId = :messageId
              AND m.conversation.conversationId = :conversationId
            """)
    Optional<Message> findByMessageIdAndConversationIdWithDetails(
            @Param("messageId") Long messageId,
            @Param("conversationId") Long conversationId
    );

    Optional<Message> findTopByConversationConversationIdOrderByMessageIdDesc(Long conversationId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Message m SET m.replyToMessage = null WHERE m.replyToMessage.messageId = :messageId")
    int clearReplyReferences(@Param("messageId") Long messageId);

    @Query("""
            SELECT m.conversation.conversationId, COUNT(m)
            FROM Message m
            JOIN ConversationParticipant cp
              ON cp.conversation = m.conversation
             AND cp.id.userId = :userId
            WHERE m.conversation.conversationId IN :conversationIds
              AND m.sender.userId <> :userId
              AND (cp.lastReadMessageId IS NULL OR m.messageId > cp.lastReadMessageId)
            GROUP BY m.conversation.conversationId
            """)
    List<Object[]> countUnreadByConversationIds(
            @Param("userId") UUID userId,
            @Param("conversationIds") Collection<Long> conversationIds
    );

    @Query("""
            SELECT COUNT(m)
            FROM Message m
            JOIN ConversationParticipant cp
              ON cp.conversation = m.conversation
             AND cp.id.userId = :userId
            WHERE m.sender.userId <> :userId
              AND (cp.lastReadMessageId IS NULL OR m.messageId > cp.lastReadMessageId)
            """)
    long countTotalUnread(@Param("userId") UUID userId);
}
