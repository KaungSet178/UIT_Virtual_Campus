package com.kaung.uit_virtual_campus.repository;

import com.kaung.uit_virtual_campus.entity.ConversationParticipant;
import com.kaung.uit_virtual_campus.entity.ConversationParticipantId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ConversationParticipantRepository extends JpaRepository<ConversationParticipant, ConversationParticipantId> {

    Optional<ConversationParticipant> findByIdConversationIdAndIdUserId(Long conversationId, UUID userId);

    boolean existsByIdConversationIdAndIdUserId(Long conversationId, UUID userId);

    @Query("""
            SELECT cp.id.userId FROM ConversationParticipant cp
            WHERE cp.id.conversationId = :conversationId
            """)
    List<UUID> findUserIdsByConversationId(@Param("conversationId") Long conversationId);

    @Query("""
            SELECT cp FROM ConversationParticipant cp
            JOIN FETCH cp.user u
            LEFT JOIN FETCH u.studentProfile sp
            LEFT JOIN FETCH sp.academicGroup ag
            WHERE cp.id.conversationId IN :conversationIds
            """)
    List<ConversationParticipant> findByConversationIdsWithUser(
            @Param("conversationIds") Collection<Long> conversationIds
    );
}
