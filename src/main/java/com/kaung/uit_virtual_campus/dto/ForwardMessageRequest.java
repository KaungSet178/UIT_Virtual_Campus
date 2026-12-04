package com.kaung.uit_virtual_campus.dto;

import jakarta.validation.constraints.NotNull;

import java.util.List;
import java.util.UUID;

public record ForwardMessageRequest(
        @NotNull(message = "Source conversation ID is required")
        Long sourceConversationId,
        @NotNull(message = "Source message ID is required")
        Long sourceMessageId,
        List<Long> targetConversationIds,
        List<UUID> targetRecipientUserIds
) {
}
