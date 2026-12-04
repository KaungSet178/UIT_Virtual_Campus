package com.kaung.uit_virtual_campus.dto;

import java.util.List;

public record MessagePageResponse(
        List<MessageResponse> messages,
        boolean hasMore,
        Long nextBeforeId
) {
}
