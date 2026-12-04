package com.kaung.uit_virtual_campus.dto;

import com.kaung.uit_virtual_campus.entity.ConversationType;

import java.time.OffsetDateTime;
import java.util.UUID;

public record ConversationSummaryResponse(
        Long conversationId,
        ConversationType type,
        MessageContactResponse peer,
        String lastMessagePreview,
        OffsetDateTime lastMessageAt,
        UUID lastSenderId,
        long unreadCount,
        Long peerLastReadMessageId
) {
    public ConversationSummaryResponse(
            Long conversationId,
            MessageContactResponse peer,
            String lastMessagePreview,
            OffsetDateTime lastMessageAt,
            UUID lastSenderId,
            long unreadCount,
            Long peerLastReadMessageId
    ) {
        this(conversationId, ConversationType.DIRECT, peer, lastMessagePreview, lastMessageAt, lastSenderId,
                unreadCount, peerLastReadMessageId);
    }
}
