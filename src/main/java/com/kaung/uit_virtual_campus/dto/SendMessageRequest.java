package com.kaung.uit_virtual_campus.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record SendMessageRequest(
        @NotBlank(message = "Message body cannot be empty")
        @Size(max = 2000, message = "Message body cannot exceed 2000 characters")
        String body,
        Long replyToMessageId
) {
    public SendMessageRequest(String body) {
        this(body, null);
    }
}
