package com.kaung.uit_virtual_campus.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.OffsetDateTime;
import java.util.Objects;

@Entity
@Table(name = "messages", schema = "public")
public class Message {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "message_id", nullable = false)
    private Long messageId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "conversation_id", nullable = false)
    private Conversation conversation;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "sender_id", nullable = false)
    private User sender;

    @Column(name = "body", nullable = false)
    private String body;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "reply_to_message_id")
    private Message replyToMessage;

    @Column(name = "forwarded_from_name", length = 120)
    private String forwardedFromName;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "edited_at")
    private OffsetDateTime editedAt;

    protected Message() {
    }

    public Message(Conversation conversation, User sender, String body, OffsetDateTime createdAt) {
        this(conversation, sender, body, null, null, createdAt);
    }

    public Message(
            Conversation conversation,
            User sender,
            String body,
            Message replyToMessage,
            String forwardedFromName,
            OffsetDateTime createdAt
    ) {
        this.conversation = conversation;
        this.sender = sender;
        this.body = body;
        this.replyToMessage = replyToMessage;
        this.forwardedFromName = forwardedFromName;
        this.createdAt = createdAt;
    }

    public Long getMessageId() {
        return messageId;
    }

    public Conversation getConversation() {
        return conversation;
    }

    public User getSender() {
        return sender;
    }

    public String getBody() {
        return body;
    }

    public Message getReplyToMessage() {
        return replyToMessage;
    }

    public String getForwardedFromName() {
        return forwardedFromName;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public OffsetDateTime getEditedAt() {
        return editedAt;
    }

    public void edit(String newBody, OffsetDateTime editedAt) {
        this.body = newBody;
        this.editedAt = editedAt;
    }

    @PrePersist
    void prePersist() {
        if (createdAt == null) {
            createdAt = OffsetDateTime.now();
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof Message that)) {
            return false;
        }
        return messageId != null && Objects.equals(messageId, that.messageId);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
