package com.kaung.uit_virtual_campus.dto;

import java.util.UUID;

public record MessageTypingEvent(
        Long conversationId,
        UUID senderId
) {
}
