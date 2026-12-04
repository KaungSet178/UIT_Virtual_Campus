package com.kaung.uit_virtual_campus.dto;

import jakarta.validation.constraints.NotNull;

import java.util.UUID;

public record ConversationCreateRequest(
        @NotNull(message = "Recipient user ID is required")
        UUID recipientUserId
) {
}
