package com.kaung.uit_virtual_campus.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

public record MessageDeletedEvent(
        Long conversationId,
        Long messageId,
        UUID deletedBy,
        String lastMessagePreview,
        OffsetDateTime lastMessageAt,
        UUID lastSenderId
) {
}
