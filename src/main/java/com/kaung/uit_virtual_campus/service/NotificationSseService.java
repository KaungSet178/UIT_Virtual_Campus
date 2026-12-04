package com.kaung.uit_virtual_campus.service;

import com.kaung.uit_virtual_campus.dto.NotificationResponse;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

@Service
public class NotificationSseService {

    private static final long TIMEOUT_MILLIS = 30L * 60L * 1000L;
    private static final int MAX_EMITTERS_PER_USER = 5;

    private final ConcurrentHashMap<UUID, CopyOnWriteArrayList<SseEmitter>> emitters = new ConcurrentHashMap<>();

    public SseEmitter subscribe(UUID userId) {
        SseEmitter emitter = new SseEmitter(TIMEOUT_MILLIS);
        CopyOnWriteArrayList<SseEmitter> userEmitters =
                emitters.computeIfAbsent(userId, ignored -> new CopyOnWriteArrayList<>());
        userEmitters.add(emitter);
        while (userEmitters.size() > MAX_EMITTERS_PER_USER) {
            SseEmitter oldest = userEmitters.remove(0);
            try {
                oldest.complete();
            } catch (IllegalStateException ignored) {
                // Already completed.
            }
        }

        emitter.onCompletion(() -> removeEmitter(userId, emitter));
        emitter.onTimeout(() -> removeEmitter(userId, emitter));
        emitter.onError(ignored -> removeEmitter(userId, emitter));

        sendRawEvent(userId, emitter, SseEmitter.event().name("connected").data("ok"));
        return emitter;
    }

    public boolean isOnline(UUID userId) {
        CopyOnWriteArrayList<SseEmitter> userEmitters = emitters.get(userId);
        return userEmitters != null && !userEmitters.isEmpty();
    }

    public void send(UUID userId, NotificationResponse notification) {
        sendEvent(userId, "notification", notification);
    }

    public void sendEvent(UUID userId, String eventName, Object payload) {
        CopyOnWriteArrayList<SseEmitter> userEmitters = emitters.get(userId);
        if (userEmitters == null) {
            return;
        }

        for (SseEmitter emitter : userEmitters) {
            sendRawEvent(userId, emitter, SseEmitter.event().name(eventName).data(payload));
        }
    }

    @Scheduled(fixedDelay = 25_000)
    public void heartbeat() {
        emitters.forEach((userId, userEmitters) -> {
            for (SseEmitter emitter : userEmitters) {
                sendRawEvent(userId, emitter, SseEmitter.event().name("heartbeat").data("keepalive"));
            }
        });
    }

    private void sendRawEvent(UUID userId, SseEmitter emitter, SseEmitter.SseEventBuilder event) {
        try {
            emitter.send(event);
        } catch (IOException | IllegalStateException exception) {
            removeEmitter(userId, emitter);
        }
    }

    private void removeEmitter(UUID userId, SseEmitter emitter) {
        CopyOnWriteArrayList<SseEmitter> userEmitters = emitters.get(userId);
        if (userEmitters == null) {
            return;
        }
        userEmitters.remove(emitter);
        if (userEmitters.isEmpty()) {
            emitters.remove(userId, userEmitters);
        }
    }
}
