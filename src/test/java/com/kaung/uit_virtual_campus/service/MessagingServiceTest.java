package com.kaung.uit_virtual_campus.service;

import com.kaung.uit_virtual_campus.dto.ConversationCreateRequest;
import com.kaung.uit_virtual_campus.dto.ConversationSummaryResponse;
import com.kaung.uit_virtual_campus.dto.MessagePageResponse;
import com.kaung.uit_virtual_campus.dto.MessageResponse;
import com.kaung.uit_virtual_campus.dto.SendMessageRequest;
import com.kaung.uit_virtual_campus.entity.Conversation;
import com.kaung.uit_virtual_campus.entity.ConversationParticipant;
import com.kaung.uit_virtual_campus.entity.ConversationType;
import com.kaung.uit_virtual_campus.entity.Message;
import com.kaung.uit_virtual_campus.entity.Role;
import com.kaung.uit_virtual_campus.entity.StudentProfile;
import com.kaung.uit_virtual_campus.entity.User;
import com.kaung.uit_virtual_campus.repository.ConversationParticipantRepository;
import com.kaung.uit_virtual_campus.repository.ConversationRepository;
import com.kaung.uit_virtual_campus.repository.MessageRepository;
import com.kaung.uit_virtual_campus.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MessagingServiceTest {

    @Mock
    private ConversationRepository conversationRepository;

    @Mock
    private ConversationParticipantRepository participantRepository;

    @Mock
    private MessageRepository messageRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private CurrentUserService currentUserService;

    @Mock
    private NotificationSseService sseService;

    private MessagingService messagingService;
    private Clock clock;
    private User alice;
    private User bob;
    private User admin;

    @BeforeEach
    void setUp() {
        clock = Clock.fixed(Instant.parse("2026-12-04T10:00:00Z"), ZoneOffset.UTC);
        messagingService = new MessagingService(
                conversationRepository,
                participantRepository,
                messageRepository,
                userRepository,
                currentUserService,
                sseService,
                clock
        );

        Role studentRole = new Role((short) 1, "STUDENT");
        Role adminRole = new Role((short) 2, "ADMIN");
        LocalDateTime now = LocalDateTime.now();

        alice = new User(UUID.fromString("11111111-1111-1111-1111-111111111111"),
                "alice@uit.edu.mm", "Alice", null, now, now, Set.of(studentRole));
        ReflectionTestUtils.setField(alice, "studentProfile",
                new StudentProfile(alice, "TNT-1001", "CS", (short) 3));

        bob = new User(UUID.fromString("22222222-2222-2222-2222-222222222222"),
                "bob@uit.edu.mm", "Bob", null, now, now, Set.of(studentRole));
        ReflectionTestUtils.setField(bob, "studentProfile",
                new StudentProfile(bob, "TNT-1002", "CT", (short) 3));

        admin = new User(UUID.fromString("33333333-3333-3333-3333-333333333333"),
                "admin@uit.edu.mm", "Admin", null, now, now, Set.of(adminRole));
    }

    @Test
    @DisplayName("Rejects self conversation and non-student targets")
    void validatesDirectConversationParticipants() {
        when(currentUserService.getCurrentUserId()).thenReturn(alice.getUserId());

        assertThatThrownBy(() -> messagingService.getOrCreateDirectConversation(
                new ConversationCreateRequest(alice.getUserId())))
                .isInstanceOf(IllegalArgumentException.class);

        when(userRepository.findWithRolesByUserId(alice.getUserId())).thenReturn(Optional.of(alice));
        when(userRepository.findWithRolesByUserId(admin.getUserId())).thenReturn(Optional.of(admin));

        assertThatThrownBy(() -> messagingService.getOrCreateDirectConversation(
                new ConversationCreateRequest(admin.getUserId())))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("Creates direct conversation idempotently using canonical direct key")
    void createsDirectConversation() {
        when(currentUserService.getCurrentUserId()).thenReturn(alice.getUserId());
        when(userRepository.findWithRolesByUserId(alice.getUserId())).thenReturn(Optional.of(alice));
        when(userRepository.findWithRolesByUserId(bob.getUserId())).thenReturn(Optional.of(bob));
        when(conversationRepository.findByDirectKey(alice.getUserId() + ":" + bob.getUserId()))
                .thenReturn(Optional.empty());
        when(conversationRepository.save(any(Conversation.class))).thenAnswer(invocation -> {
            Conversation saved = invocation.getArgument(0);
            ReflectionTestUtils.setField(saved, "conversationId", 10L);
            return saved;
        });
        when(participantRepository.save(any(ConversationParticipant.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        ConversationSummaryResponse response = messagingService.getOrCreateDirectConversation(
                new ConversationCreateRequest(bob.getUserId()));

        assertThat(response.conversationId()).isEqualTo(10L);
        assertThat(response.peer().userId()).isEqualTo(bob.getUserId());
        assertThat(response.peer().studentNumber()).isEqualTo("TNT-1002");
    }

    @Test
    @DisplayName("Rejects non-participants from reading or sending messages")
    void rejectsNonParticipants() {
        OffsetDateTime t0 = OffsetDateTime.now(clock);
        Conversation conv = new Conversation(ConversationType.DIRECT, "k", t0);
        ReflectionTestUtils.setField(conv, "conversationId", 10L);
        ConversationParticipant p1 = new ConversationParticipant(conv, alice, t0);
        ConversationParticipant p2 = new ConversationParticipant(conv, bob, t0);

        UUID outsiderId = UUID.randomUUID();
        when(currentUserService.getCurrentUserId()).thenReturn(outsiderId);
        when(participantRepository.findByConversationIdsWithUser(List.of(10L))).thenReturn(List.of(p1, p2));

        assertThatThrownBy(() -> messagingService.getMessages(10L, null, 40))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> messagingService.sendMessage(10L, new SendMessageRequest("Hello")))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    @DisplayName("Sends message and emits SSE chat_message to both participants")
    void sendsMessageAndPushesSse() {
        OffsetDateTime t0 = OffsetDateTime.now(clock);
        Conversation conv = new Conversation(ConversationType.DIRECT, "k", t0);
        ReflectionTestUtils.setField(conv, "conversationId", 10L);
        ConversationParticipant p1 = new ConversationParticipant(conv, alice, t0);
        ConversationParticipant p2 = new ConversationParticipant(conv, bob, t0);

        when(currentUserService.getCurrentUserId()).thenReturn(alice.getUserId());
        when(participantRepository.findByConversationIdsWithUser(List.of(10L))).thenReturn(List.of(p1, p2));
        when(messageRepository.save(any(Message.class))).thenAnswer(invocation -> {
            Message m = invocation.getArgument(0);
            ReflectionTestUtils.setField(m, "messageId", 55L);
            return m;
        });

        MessageResponse response = messagingService.sendMessage(10L, new SendMessageRequest("  Hello Bob!  "));

        assertThat(response.messageId()).isEqualTo(55L);
        assertThat(response.body()).isEqualTo("Hello Bob!");
        assertThat(conv.getLastMessagePreview()).isEqualTo("Hello Bob!");
        assertThat(p1.getLastReadMessageId()).isEqualTo(55L);
        verify(sseService).sendEvent(eq(alice.getUserId()), eq("chat_message"), eq(response));
        verify(sseService).sendEvent(eq(bob.getUserId()), eq("chat_message"), eq(response));
    }

    @Test
    @DisplayName("Paginates messages oldest-first with nextBeforeId cursor")
    void paginatesMessagesChronologically() {
        OffsetDateTime t0 = OffsetDateTime.now(clock);
        Conversation conv = new Conversation(ConversationType.DIRECT, "k", t0);
        ReflectionTestUtils.setField(conv, "conversationId", 10L);
        ConversationParticipant p1 = new ConversationParticipant(conv, alice, t0);
        ConversationParticipant p2 = new ConversationParticipant(conv, bob, t0);

        Message m1 = new Message(conv, alice, "m1", t0);
        ReflectionTestUtils.setField(m1, "messageId", 1L);
        Message m2 = new Message(conv, bob, "m2", t0.plusSeconds(5));
        ReflectionTestUtils.setField(m2, "messageId", 2L);
        Message m3 = new Message(conv, alice, "m3", t0.plusSeconds(10));
        ReflectionTestUtils.setField(m3, "messageId", 3L);

        when(currentUserService.getCurrentUserId()).thenReturn(alice.getUserId());
        when(participantRepository.findByConversationIdsWithUser(List.of(10L))).thenReturn(List.of(p1, p2));
        when(messageRepository.findPageByConversationId(eq(10L), eq(null), any()))
                .thenReturn(List.of(m3, m2, m1));

        MessagePageResponse page = messagingService.getMessages(10L, null, 2);

        assertThat(page.hasMore()).isTrue();
        assertThat(page.nextBeforeId()).isEqualTo(2L);
        assertThat(page.messages()).extracting(MessageResponse::messageId).containsExactly(2L, 3L);
    }

    @Test
    @DisplayName("Typing indicator uses participant cache, rate limits, and skips offline peers")
    void typingIndicatorRateLimitsAndSkipsOffline() {
        when(currentUserService.getCurrentUserId()).thenReturn(alice.getUserId());
        when(participantRepository.findUserIdsByConversationId(10L))
                .thenReturn(List.of(alice.getUserId(), bob.getUserId()));
        when(sseService.isOnline(bob.getUserId())).thenReturn(true);

        messagingService.notifyTyping(10L);
        messagingService.notifyTyping(10L);

        // Cache hit on second call; rate limit suppresses second SSE send.
        verify(participantRepository, times(1)).findUserIdsByConversationId(10L);
        verify(sseService, times(1)).sendEvent(eq(bob.getUserId()), eq("chat_typing"), any());

        // Offline peer skips SSE send altogether.
        when(participantRepository.findUserIdsByConversationId(20L))
                .thenReturn(List.of(alice.getUserId(), bob.getUserId()));
        when(sseService.isOnline(bob.getUserId())).thenReturn(false);
        messagingService.notifyTyping(20L);
        verifyNoInteractions(messageRepository);
    }

    @Test
    @DisplayName("Empty contact search passes blank string rather than untyped null")
    void searchContactsNormalizesBlankQuery() {
        when(currentUserService.getCurrentUserId()).thenReturn(alice.getUserId());
        when(userRepository.findMessageContacts(eq(alice.getUserId()), eq(""), any()))
                .thenReturn(List.of(bob));

        assertThat(messagingService.searchContacts(null)).hasSize(1);
        assertThat(messagingService.searchContacts("   ")).hasSize(1);
        verify(userRepository, times(2)).findMessageContacts(eq(alice.getUserId()), eq(""), any());
    }
}
