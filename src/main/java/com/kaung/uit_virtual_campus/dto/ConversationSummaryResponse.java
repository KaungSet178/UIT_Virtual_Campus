package com.kaung.uit_virtual_campus.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

public record ConversationSummaryResponse(
        Long conversationId,
        MessageContactResponse peer,
        String lastMessagePreview,
        OffsetDateTime lastMessageAt,
        UUID lastSenderId,
        long unreadCount,
        Long peerLastReadMessageId
) {
}
