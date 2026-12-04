package com.kaung.uit_virtual_campus.controller;

import com.kaung.uit_virtual_campus.dto.ConversationCreateRequest;
import com.kaung.uit_virtual_campus.dto.ConversationSummaryResponse;
import com.kaung.uit_virtual_campus.dto.EditMessageRequest;
import com.kaung.uit_virtual_campus.dto.ForwardMessageRequest;
import com.kaung.uit_virtual_campus.dto.MessageContactResponse;
import com.kaung.uit_virtual_campus.dto.MessagePageResponse;
import com.kaung.uit_virtual_campus.dto.MessageResponse;
import com.kaung.uit_virtual_campus.dto.SendMessageRequest;
import com.kaung.uit_virtual_campus.dto.UnreadMessageCountResponse;
import com.kaung.uit_virtual_campus.service.MessagingService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/messages")
@PreAuthorize("hasAnyRole('STUDENT', 'CLUB_LEADER')")
public class MessageController {

    private final MessagingService messagingService;

    public MessageController(MessagingService messagingService) {
        this.messagingService = messagingService;
    }

    @GetMapping("/contacts")
    public List<MessageContactResponse> searchContacts(@RequestParam(required = false) String query) {
        return messagingService.searchContacts(query);
    }

    @GetMapping("/conversations")
    public List<ConversationSummaryResponse> getConversations() {
        return messagingService.getConversations();
    }

    @PostMapping("/saved")
    public ConversationSummaryResponse getOrCreateSavedConversation() {
        return messagingService.getOrCreateSavedConversation();
    }

    @PostMapping("/conversations")
    public ConversationSummaryResponse createOrGetDirectConversation(
            @Valid @RequestBody ConversationCreateRequest request
    ) {
        return messagingService.getOrCreateDirectConversation(request);
    }

    @GetMapping("/conversations/{conversationId}/messages")
    public MessagePageResponse getMessages(
            @PathVariable Long conversationId,
            @RequestParam(required = false) Long beforeId,
            @RequestParam(required = false) Integer limit
    ) {
        return messagingService.getMessages(conversationId, beforeId, limit);
    }

    @PostMapping("/conversations/{conversationId}/messages")
    @ResponseStatus(HttpStatus.CREATED)
    public MessageResponse sendMessage(
            @PathVariable Long conversationId,
            @Valid @RequestBody SendMessageRequest request
    ) {
        return messagingService.sendMessage(conversationId, request);
    }

    @PatchMapping("/conversations/{conversationId}/messages/{messageId}")
    public MessageResponse editMessage(
            @PathVariable Long conversationId,
            @PathVariable Long messageId,
            @Valid @RequestBody EditMessageRequest request
    ) {
        return messagingService.editMessage(conversationId, messageId, request);
    }

    @DeleteMapping("/conversations/{conversationId}/messages/{messageId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteMessage(
            @PathVariable Long conversationId,
            @PathVariable Long messageId
    ) {
        messagingService.deleteMessage(conversationId, messageId);
    }

    @PostMapping("/forward")
    @ResponseStatus(HttpStatus.CREATED)
    public List<MessageResponse> forwardMessage(@Valid @RequestBody ForwardMessageRequest request) {
        return messagingService.forwardMessage(request);
    }

    @PatchMapping("/conversations/{conversationId}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void markRead(@PathVariable Long conversationId) {
        messagingService.markConversationRead(conversationId);
    }

    @PostMapping("/conversations/{conversationId}/typing")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void notifyTyping(@PathVariable Long conversationId) {
        messagingService.notifyTyping(conversationId);
    }

    @GetMapping("/unread-count")
    public UnreadMessageCountResponse getUnreadCount() {
        return new UnreadMessageCountResponse(messagingService.getTotalUnreadCount());
    }
}
