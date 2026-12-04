package com.kaung.uit_virtual_campus.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "conversations", schema = "public")
public class Conversation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "conversation_id", nullable = false)
    private Long conversationId;

    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false, length = 16)
    private ConversationType type;

    @Column(name = "direct_key", unique = true, length = 80)
    private String directKey;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "last_message_at")
    private OffsetDateTime lastMessageAt;

    @Column(name = "last_message_preview", length = 160)
    private String lastMessagePreview;

    @Column(name = "last_sender_id")
    private UUID lastSenderId;

    protected Conversation() {
    }

    public Conversation(ConversationType type, String directKey, OffsetDateTime createdAt) {
        this.type = type;
        this.directKey = directKey;
        this.createdAt = createdAt;
    }

    public Long getConversationId() {
        return conversationId;
    }

    public ConversationType getType() {
        return type;
    }

    public String getDirectKey() {
        return directKey;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public OffsetDateTime getLastMessageAt() {
        return lastMessageAt;
    }

    public String getLastMessagePreview() {
        return lastMessagePreview;
    }

    public UUID getLastSenderId() {
        return lastSenderId;
    }

    public void recordLatestMessage(UUID senderId, String preview, OffsetDateTime sentAt) {
        this.lastSenderId = senderId;
        this.lastMessagePreview = preview;
        this.lastMessageAt = sentAt;
    }

    @PrePersist
    void prePersist() {
        if (createdAt == null) {
            createdAt = OffsetDateTime.now();
        }
        if (type == null) {
            type = ConversationType.DIRECT;
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof Conversation that)) {
            return false;
        }
        return conversationId != null && Objects.equals(conversationId, that.conversationId);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
