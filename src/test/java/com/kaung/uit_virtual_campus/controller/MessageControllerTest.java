package com.kaung.uit_virtual_campus.controller;

import com.kaung.uit_virtual_campus.dto.ConversationSummaryResponse;
import com.kaung.uit_virtual_campus.dto.MessageContactResponse;
import com.kaung.uit_virtual_campus.dto.MessagePageResponse;
import com.kaung.uit_virtual_campus.dto.MessageResponse;
import com.kaung.uit_virtual_campus.entity.ConversationType;
import com.kaung.uit_virtual_campus.service.MessagingService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class MessageControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private MessagingService messagingService;

    @Test
    @DisplayName("Unauthenticated requests to /api/messages/** return 401")
    void requiresAuthentication() throws Exception {
        mockMvc.perform(get("/api/messages/conversations"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("Admins cannot access student-to-student messaging endpoints")
    void forbidsAdminRole() throws Exception {
        mockMvc.perform(get("/api/messages/conversations"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403));
    }

    @Test
    @WithMockUser(roles = "STUDENT")
    @DisplayName("Students can list contacts, start conversations, send/read messages, and ping typing")
    void studentMessagingEndpointsWork() throws Exception {
        UUID peerId = UUID.fromString("22222222-2222-2222-2222-222222222222");
        UUID senderId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        MessageContactResponse peer = new MessageContactResponse(peerId, "Bob", null, "TNT-1002", null);
        OffsetDateTime ts = OffsetDateTime.of(2026, 12, 4, 10, 0, 0, 0, ZoneOffset.UTC);

        when(messagingService.searchContacts("Bob")).thenReturn(List.of(peer));
        when(messagingService.getConversations()).thenReturn(List.of(
                new ConversationSummaryResponse(10L, peer, "Hi", ts, senderId, 1L, null)));
        when(messagingService.getMessages(10L, null, null))
                .thenReturn(new MessagePageResponse(
                        List.of(new MessageResponse(1L, 10L, senderId, "Hi", ts)), false, null));
        when(messagingService.sendMessage(eq(10L), any()))
                .thenReturn(new MessageResponse(2L, 10L, senderId, "Hello!", ts));
        when(messagingService.getTotalUnreadCount()).thenReturn(3L);

        mockMvc.perform(get("/api/messages/contacts").param("query", "Bob"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].fullName").value("Bob"));

        mockMvc.perform(get("/api/messages/conversations"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].conversationId").value(10))
                .andExpect(jsonPath("$[0].unreadCount").value(1));

        mockMvc.perform(get("/api/messages/conversations/10/messages"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.messages[0].body").value("Hi"));

        mockMvc.perform(post("/api/messages/conversations/10/messages")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"Hello!\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.messageId").value(2));

        mockMvc.perform(post("/api/messages/conversations/10/messages")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"   \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.body").exists());

        mockMvc.perform(patch("/api/messages/conversations/10/read"))
                .andExpect(status().isNoContent());
        verify(messagingService).markConversationRead(10L);

        mockMvc.perform(post("/api/messages/conversations/10/typing"))
                .andExpect(status().isNoContent());
        verify(messagingService).notifyTyping(10L);

        mockMvc.perform(get("/api/messages/unread-count"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(3));

        when(messagingService.getOrCreateSavedConversation()).thenReturn(
                new ConversationSummaryResponse(99L, ConversationType.SAVED, null, null, ts, null, 0L, null));
        mockMvc.perform(post("/api/messages/saved"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("SAVED"));

        when(messagingService.editMessage(eq(10L), eq(2L), any()))
                .thenReturn(new MessageResponse(2L, 10L, senderId, "Edited!", null, null, ts, ts));
        mockMvc.perform(patch("/api/messages/conversations/10/messages/2")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"Edited!\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.body").value("Edited!"))
                .andExpect(jsonPath("$.editedAt").exists());

        when(messagingService.forwardMessage(any()))
                .thenReturn(List.of(new MessageResponse(3L, 99L, senderId, "Hi", null, "Bob", ts, null)));
        mockMvc.perform(post("/api/messages/forward")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "sourceConversationId": 10,
                                  "sourceMessageId": 1,
                                  "targetConversationIds": [99]
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$[0].forwardedFromName").value("Bob"));

        mockMvc.perform(delete("/api/messages/conversations/10/messages/2"))
                .andExpect(status().isNoContent());
        verify(messagingService).deleteMessage(10L, 2L);
    }
}
