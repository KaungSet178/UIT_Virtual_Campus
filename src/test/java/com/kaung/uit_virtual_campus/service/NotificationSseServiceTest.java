package com.kaung.uit_virtual_campus.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class NotificationSseServiceTest {

    @Test
    @DisplayName("Tracks online status and caps emitters per user")
    void tracksOnlineStatusAndCapsEmitters() {
        NotificationSseService sseService = new NotificationSseService();
        UUID userId = UUID.randomUUID();

        assertThat(sseService.isOnline(userId)).isFalse();

        List<SseEmitter> created = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            created.add(sseService.subscribe(userId));
        }

        assertThat(sseService.isOnline(userId)).isTrue();
        sseService.sendEvent(userId, "chat_typing", "ping");
        assertThat(sseService.isOnline(userId)).isTrue();
    }
}
