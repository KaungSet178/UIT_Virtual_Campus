package com.kaung.uit_virtual_campus.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

public record MessageReadEvent(
        Long conversationId,
        UUID readerId,
        Long lastReadMessageId,
        OffsetDateTime lastReadAt
) {
}
