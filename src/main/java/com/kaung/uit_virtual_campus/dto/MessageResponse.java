package com.kaung.uit_virtual_campus.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

public record MessageResponse(
        Long messageId,
        Long conversationId,
        UUID senderId,
        String body,
        OffsetDateTime createdAt
) {
}
