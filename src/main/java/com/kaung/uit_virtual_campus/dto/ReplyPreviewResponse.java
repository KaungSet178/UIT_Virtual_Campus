package com.kaung.uit_virtual_campus.dto;

import java.util.UUID;

public record ReplyPreviewResponse(
        Long messageId,
        UUID senderId,
        String senderName,
        String bodyPreview
) {
}
