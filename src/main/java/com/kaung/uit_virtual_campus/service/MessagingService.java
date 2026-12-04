package com.kaung.uit_virtual_campus.service;

import com.kaung.uit_virtual_campus.dto.AcademicGroupResponse;
import com.kaung.uit_virtual_campus.dto.ConversationCreateRequest;
import com.kaung.uit_virtual_campus.dto.ConversationSummaryResponse;
import com.kaung.uit_virtual_campus.dto.EditMessageRequest;
import com.kaung.uit_virtual_campus.dto.ForwardMessageRequest;
import com.kaung.uit_virtual_campus.dto.MessageContactResponse;
import com.kaung.uit_virtual_campus.dto.MessageDeletedEvent;
import com.kaung.uit_virtual_campus.dto.MessagePageResponse;
import com.kaung.uit_virtual_campus.dto.MessageReadEvent;
import com.kaung.uit_virtual_campus.dto.MessageResponse;
import com.kaung.uit_virtual_campus.dto.MessageTypingEvent;
import com.kaung.uit_virtual_campus.dto.ReplyPreviewResponse;
import com.kaung.uit_virtual_campus.dto.SendMessageRequest;
import com.kaung.uit_virtual_campus.entity.AcademicGroup;
import com.kaung.uit_virtual_campus.entity.Conversation;
import com.kaung.uit_virtual_campus.entity.ConversationParticipant;
import com.kaung.uit_virtual_campus.entity.ConversationType;
import com.kaung.uit_virtual_campus.entity.Message;
import com.kaung.uit_virtual_campus.entity.StudentProfile;
import com.kaung.uit_virtual_campus.entity.User;
import com.kaung.uit_virtual_campus.exception.AuthenticatedUserNotFoundException;
import com.kaung.uit_virtual_campus.exception.ResourceNotFoundException;
import com.kaung.uit_virtual_campus.repository.ConversationParticipantRepository;
import com.kaung.uit_virtual_campus.repository.ConversationRepository;
import com.kaung.uit_virtual_campus.repository.MessageRepository;
import com.kaung.uit_virtual_campus.repository.UserRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class MessagingService {

    private static final int DEFAULT_PAGE_SIZE = 40;
    private static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_CONTACT_RESULTS = 25;
    private static final int MAX_FORWARD_TARGETS = 5;
    private static final int PREVIEW_MAX_LENGTH = 160;
    private static final int FORWARDED_NAME_MAX_LENGTH = 120;
    private static final int MAX_PARTICIPANT_CACHE_ENTRIES = 2_000;
    private static final int MAX_TYPING_COOLDOWN_ENTRIES = 5_000;
    private static final Duration TYPING_COOLDOWN = Duration.ofSeconds(2);
    private static final String SAVED_KEY_PREFIX = "SAVED:";

    private final ConversationRepository conversationRepository;
    private final ConversationParticipantRepository participantRepository;
    private final MessageRepository messageRepository;
    private final UserRepository userRepository;
    private final CurrentUserService currentUserService;
    private final NotificationSseService sseService;
    private final Clock clock;

    private final ConcurrentHashMap<Long, Set<UUID>> participantCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<TypingKey, Instant> typingCooldowns = new ConcurrentHashMap<>();

    public MessagingService(
            ConversationRepository conversationRepository,
            ConversationParticipantRepository participantRepository,
            MessageRepository messageRepository,
            UserRepository userRepository,
            CurrentUserService currentUserService,
            NotificationSseService sseService,
            Clock clock
    ) {
        this.conversationRepository = conversationRepository;
        this.participantRepository = participantRepository;
        this.messageRepository = messageRepository;
        this.userRepository = userRepository;
        this.currentUserService = currentUserService;
        this.sseService = sseService;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<MessageContactResponse> searchContacts(String query) {
        UUID currentUserId = currentUserService.getCurrentUserId();
        String normalized = StringUtils.hasText(query) ? query.trim() : "";
        return userRepository.findMessageContacts(currentUserId, normalized, PageRequest.of(0, MAX_CONTACT_RESULTS))
                .stream()
                .map(this::toContactResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<ConversationSummaryResponse> getConversations() {
        UUID currentUserId = currentUserService.getCurrentUserId();
        List<Conversation> conversations = conversationRepository.findUserConversationsOrderByActivity(currentUserId);
        if (conversations.isEmpty()) {
            return List.of();
        }

        List<Long> conversationIds = conversations.stream()
                .map(Conversation::getConversationId)
                .toList();
        Map<Long, List<ConversationParticipant>> participantsByConv = groupParticipants(conversationIds);
        Map<Long, Long> unreadByConv = loadUnreadCounts(currentUserId, conversationIds);

        List<ConversationSummaryResponse> summaries = new ArrayList<>(conversations.size());
        for (Conversation conversation : conversations) {
            List<ConversationParticipant> participants =
                    participantsByConv.getOrDefault(conversation.getConversationId(), List.of());
            cacheParticipants(conversation.getConversationId(), participants);
            ConversationParticipant peer = findPeerParticipant(participants, currentUserId);
            if (conversation.getType() == ConversationType.DIRECT && peer == null) {
                continue;
            }
            long unreadCount = unreadByConv.getOrDefault(conversation.getConversationId(), 0L);
            summaries.add(toSummaryResponse(conversation, peer, unreadCount));
        }
        return summaries;
    }

    @Transactional
    public ConversationSummaryResponse getOrCreateSavedConversation() {
        UUID currentUserId = currentUserService.getCurrentUserId();
        String savedKey = SAVED_KEY_PREFIX + currentUserId;
        Conversation existing = conversationRepository.findByDirectKey(savedKey).orElse(null);
        if (existing != null) {
            Map<Long, Long> unread = loadUnreadCounts(currentUserId, List.of(existing.getConversationId()));
            long unreadCount = unread.getOrDefault(existing.getConversationId(), 0L);
            return toSummaryResponse(existing, null, unreadCount);
        }

        User currentUser = userRepository.findWithRolesByUserId(currentUserId)
                .orElseThrow(() -> new AuthenticatedUserNotFoundException(currentUserId));
        if (!isStudentUser(currentUser)) {
            throw new IllegalArgumentException("Saved messages are available for students only.");
        }

        OffsetDateTime now = OffsetDateTime.now(clock);
        Conversation conversation = conversationRepository.save(
                new Conversation(ConversationType.SAVED, savedKey, now)
        );
        ConversationParticipant selfParticipant = participantRepository.save(
                new ConversationParticipant(conversation, currentUser, now)
        );
        cacheParticipants(conversation.getConversationId(), List.of(selfParticipant));
        return toSummaryResponse(conversation, null, 0L);
    }

    @Transactional
    public ConversationSummaryResponse getOrCreateDirectConversation(ConversationCreateRequest request) {
        UUID currentUserId = currentUserService.getCurrentUserId();
        UUID recipientId = request.recipientUserId();
        if (currentUserId.equals(recipientId)) {
            throw new IllegalArgumentException("You cannot start a conversation with yourself.");
        }

        User currentUser = userRepository.findWithRolesByUserId(currentUserId)
                .orElseThrow(() -> new AuthenticatedUserNotFoundException(currentUserId));
        User recipient = userRepository.findWithRolesByUserId(recipientId)
                .orElseThrow(() -> new ResourceNotFoundException("Student not found with id: " + recipientId));

        if (!isStudentUser(currentUser) || !isStudentUser(recipient)) {
            throw new IllegalArgumentException("Messages can only be exchanged between students.");
        }

        String directKey = buildDirectKey(currentUserId, recipientId);
        Conversation existing = conversationRepository.findByDirectKey(directKey).orElse(null);
        if (existing != null) {
            List<ConversationParticipant> participants =
                    participantRepository.findByConversationIdsWithUser(List.of(existing.getConversationId()));
            cacheParticipants(existing.getConversationId(), participants);
            ConversationParticipant peer = findPeerParticipant(participants, currentUserId);
            Map<Long, Long> unread = loadUnreadCounts(currentUserId, List.of(existing.getConversationId()));
            long unreadCount = unread.getOrDefault(existing.getConversationId(), 0L);
            return toSummaryResponse(existing, peer, unreadCount);
        }

        OffsetDateTime now = OffsetDateTime.now(clock);
        Conversation conversation = conversationRepository.save(
                new Conversation(ConversationType.DIRECT, directKey, now)
        );
        ConversationParticipant currentParticipant = participantRepository.save(
                new ConversationParticipant(conversation, currentUser, now)
        );
        ConversationParticipant peerParticipant = participantRepository.save(
                new ConversationParticipant(conversation, recipient, now)
        );
        cacheParticipants(conversation.getConversationId(), List.of(currentParticipant, peerParticipant));

        return toSummaryResponse(conversation, peerParticipant, 0L);
    }

    @Transactional(readOnly = true)
    public MessagePageResponse getMessages(Long conversationId, Long beforeId, Integer limit) {
        UUID currentUserId = currentUserService.getCurrentUserId();
        loadConversationParticipantsForMember(conversationId, currentUserId);

        int pageSize = clampPageSize(limit);
        List<Message> rows = messageRepository.findPageByConversationId(
                conversationId,
                beforeId,
                PageRequest.of(0, pageSize + 1)
        );

        boolean hasMore = rows.size() > pageSize;
        List<Message> trimmed = hasMore ? new ArrayList<>(rows.subList(0, pageSize)) : new ArrayList<>(rows);
        Collections.reverse(trimmed);

        List<MessageResponse> messages = trimmed.stream()
                .map(this::toMessageResponse)
                .toList();
        Long nextBeforeId = hasMore && !messages.isEmpty() ? messages.get(0).messageId() : null;
        return new MessagePageResponse(messages, hasMore, nextBeforeId);
    }

    @Transactional
    public MessageResponse sendMessage(Long conversationId, SendMessageRequest request) {
        UUID currentUserId = currentUserService.getCurrentUserId();
        String trimmedBody = request.body() == null ? "" : request.body().trim();
        if (trimmedBody.isEmpty()) {
            throw new IllegalArgumentException("Message body cannot be empty.");
        }

        List<ConversationParticipant> participants = loadConversationParticipantsForMember(conversationId, currentUserId);
        ConversationParticipant senderParticipant = findParticipant(participants, currentUserId);

        Message replyTo = null;
        if (request.replyToMessageId() != null) {
            replyTo = messageRepository.findByMessageIdAndConversationIdWithDetails(
                            request.replyToMessageId(), conversationId)
                    .orElseThrow(() -> new IllegalArgumentException(
                            "Replied message was not found in this conversation."));
        }

        Conversation conversation = senderParticipant.getConversation();
        User sender = senderParticipant.getUser();
        OffsetDateTime now = OffsetDateTime.now(clock);

        Message saved = messageRepository.save(
                new Message(conversation, sender, trimmedBody, replyTo, null, now)
        );
        conversation.recordLatestMessage(currentUserId, buildPreview(trimmedBody), now);
        senderParticipant.markReadUpTo(saved.getMessageId(), now);

        MessageResponse response = toMessageResponse(saved);
        List<UUID> recipientUserIds = participants.stream()
                .map(p -> p.getId().getUserId())
                .toList();
        sendEventAfterCommit(recipientUserIds, "chat_message", response);
        return response;
    }

    @Transactional
    public MessageResponse editMessage(Long conversationId, Long messageId, EditMessageRequest request) {
        UUID currentUserId = currentUserService.getCurrentUserId();
        String trimmedBody = request.body() == null ? "" : request.body().trim();
        if (trimmedBody.isEmpty()) {
            throw new IllegalArgumentException("Message body cannot be empty.");
        }

        List<ConversationParticipant> participants = loadConversationParticipantsForMember(conversationId, currentUserId);
        Message message = messageRepository.findByMessageIdAndConversationIdWithDetails(messageId, conversationId)
                .orElseThrow(() -> new ResourceNotFoundException("Message not found with id: " + messageId));

        if (!message.getSender().getUserId().equals(currentUserId)) {
            throw new AccessDeniedException("You can only edit your own messages.");
        }

        OffsetDateTime now = OffsetDateTime.now(clock);
        message.edit(trimmedBody, now);

        Conversation conversation = message.getConversation();
        Message latest = messageRepository.findTopByConversationConversationIdOrderByMessageIdDesc(conversationId)
                .orElse(null);
        if (latest != null && latest.getMessageId().equals(messageId)) {
            OffsetDateTime lastAt = conversation.getLastMessageAt() != null
                    ? conversation.getLastMessageAt()
                    : message.getCreatedAt();
            conversation.recordLatestMessage(conversation.getLastSenderId(), buildPreview(trimmedBody), lastAt);
        }

        MessageResponse response = toMessageResponse(message);
        List<UUID> recipientUserIds = participants.stream()
                .map(p -> p.getId().getUserId())
                .toList();
        sendEventAfterCommit(recipientUserIds, "chat_message_edited", response);
        return response;
    }

    @Transactional
    public void deleteMessage(Long conversationId, Long messageId) {
        UUID currentUserId = currentUserService.getCurrentUserId();
        List<ConversationParticipant> participants = loadConversationParticipantsForMember(conversationId, currentUserId);
        Message message = messageRepository.findByMessageIdAndConversationIdWithDetails(messageId, conversationId)
                .orElseThrow(() -> new ResourceNotFoundException("Message not found with id: " + messageId));

        if (!message.getSender().getUserId().equals(currentUserId)) {
            throw new AccessDeniedException("You can only delete your own messages.");
        }

        messageRepository.clearReplyReferences(messageId);
        messageRepository.deleteById(messageId);
        messageRepository.flush();

        Conversation conversation = conversationRepository.findById(conversationId)
                .orElseThrow(() -> new ResourceNotFoundException("Conversation not found with id: " + conversationId));
        Message newLatest = messageRepository.findTopByConversationConversationIdOrderByMessageIdDesc(conversationId)
                .orElse(null);
        if (newLatest == null) {
            conversation.recordLatestMessage(null, null, null);
        } else {
            conversation.recordLatestMessage(
                    newLatest.getSender().getUserId(),
                    buildPreview(newLatest.getBody()),
                    newLatest.getCreatedAt()
            );
        }

        MessageDeletedEvent event = new MessageDeletedEvent(
                conversationId,
                messageId,
                currentUserId,
                conversation.getLastMessagePreview(),
                conversation.getLastMessageAt(),
                conversation.getLastSenderId()
        );
        List<UUID> recipientUserIds = participants.stream()
                .map(p -> p.getId().getUserId())
                .toList();
        sendEventAfterCommit(recipientUserIds, "chat_message_deleted", event);
    }

    @Transactional
    public List<MessageResponse> forwardMessage(ForwardMessageRequest request) {
        UUID currentUserId = currentUserService.getCurrentUserId();
        Set<Long> targetConvIds = request.targetConversationIds() == null
                ? Set.of()
                : new LinkedHashSet<>(request.targetConversationIds());
        Set<UUID> targetRecipientIds = request.targetRecipientUserIds() == null
                ? Set.of()
                : new LinkedHashSet<>(request.targetRecipientUserIds());

        if (targetRecipientIds.contains(currentUserId)) {
            throw new IllegalArgumentException("Use Saved Messages to forward a message to yourself.");
        }
        int totalRequested = targetConvIds.size() + targetRecipientIds.size();
        if (totalRequested < 1) {
            throw new IllegalArgumentException("Select at least one chat to forward to.");
        }
        if (totalRequested > MAX_FORWARD_TARGETS) {
            throw new IllegalArgumentException(
                    "You can forward a message to at most " + MAX_FORWARD_TARGETS + " chats at once.");
        }

        loadConversationParticipantsForMember(request.sourceConversationId(), currentUserId);
        Message sourceMessage = messageRepository.findByMessageIdAndConversationIdWithDetails(
                        request.sourceMessageId(), request.sourceConversationId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Message not found with id: " + request.sourceMessageId()));

        String forwardedFromName = resolveForwardedFromName(sourceMessage);
        Map<Long, List<ConversationParticipant>> targets = new LinkedHashMap<>();

        for (Long targetConvId : targetConvIds) {
            targets.put(targetConvId, loadConversationParticipantsForMember(targetConvId, currentUserId));
        }

        for (UUID recipientId : targetRecipientIds) {
            ConversationSummaryResponse summary = getOrCreateDirectConversation(
                    new ConversationCreateRequest(recipientId));
            targets.computeIfAbsent(summary.conversationId(),
                    id -> participantRepository.findByConversationIdsWithUser(List.of(id)));
        }

        OffsetDateTime now = OffsetDateTime.now(clock);
        List<MessageResponse> created = new ArrayList<>(targets.size());
        String preview = buildPreview(sourceMessage.getBody());

        for (List<ConversationParticipant> participants : targets.values()) {
            ConversationParticipant senderParticipant = findParticipant(participants, currentUserId);
            Conversation targetConversation = senderParticipant.getConversation();
            User sender = senderParticipant.getUser();

            Message saved = messageRepository.save(
                    new Message(targetConversation, sender, sourceMessage.getBody(), null, forwardedFromName, now)
            );
            targetConversation.recordLatestMessage(currentUserId, preview, now);
            senderParticipant.markReadUpTo(saved.getMessageId(), now);

            MessageResponse response = toMessageResponse(saved);
            created.add(response);

            List<UUID> participantUserIds = participants.stream()
                    .map(p -> p.getId().getUserId())
                    .toList();
            sendEventAfterCommit(participantUserIds, "chat_message", response);
        }

        return created;
    }

    @Transactional
    public void markConversationRead(Long conversationId) {
        UUID currentUserId = currentUserService.getCurrentUserId();
        List<ConversationParticipant> participants = loadConversationParticipantsForMember(conversationId, currentUserId);
        ConversationParticipant caller = findParticipant(participants, currentUserId);

        Message latest = messageRepository.findTopByConversationConversationIdOrderByMessageIdDesc(conversationId)
                .orElse(null);
        if (latest == null) {
            return;
        }
        Long previousReadId = caller.getLastReadMessageId();
        if (previousReadId != null && latest.getMessageId() <= previousReadId) {
            return;
        }

        OffsetDateTime now = OffsetDateTime.now(clock);
        caller.markReadUpTo(latest.getMessageId(), now);

        List<UUID> peerIds = participants.stream()
                .map(p -> p.getId().getUserId())
                .filter(id -> !id.equals(currentUserId))
                .toList();
        if (peerIds.isEmpty()) {
            return;
        }

        MessageReadEvent event = new MessageReadEvent(conversationId, currentUserId, latest.getMessageId(), now);
        sendEventAfterCommit(peerIds, "chat_read", event);
    }

    /**
     * Intentionally non-transactional so typing indicator pings hit zero DB connections on cache hits.
     */
    public void notifyTyping(Long conversationId) {
        UUID currentUserId = currentUserService.getCurrentUserId();
        Set<UUID> participants = participantCache.get(conversationId);
        if (participants == null) {
            List<UUID> loaded = participantRepository.findUserIdsByConversationId(conversationId);
            if (loaded.isEmpty()) {
                throw new ResourceNotFoundException("Conversation not found with id: " + conversationId);
            }
            participants = Set.copyOf(loaded);
            putParticipantCache(conversationId, participants);
        }

        if (!participants.contains(currentUserId)) {
            throw new AccessDeniedException("You are not a participant in this conversation.");
        }

        Instant now = clock.instant();
        TypingKey key = new TypingKey(conversationId, currentUserId);
        Instant lastSent = typingCooldowns.get(key);
        if (lastSent != null && Duration.between(lastSent, now).compareTo(TYPING_COOLDOWN) < 0) {
            return;
        }
        if (typingCooldowns.size() >= MAX_TYPING_COOLDOWN_ENTRIES) {
            typingCooldowns.clear();
        }
        typingCooldowns.put(key, now);

        MessageTypingEvent event = new MessageTypingEvent(conversationId, currentUserId);
        for (UUID participantId : participants) {
            if (!participantId.equals(currentUserId) && sseService.isOnline(participantId)) {
                sseService.sendEvent(participantId, "chat_typing", event);
            }
        }
    }

    @Transactional(readOnly = true)
    public long getTotalUnreadCount() {
        return messageRepository.countTotalUnread(currentUserService.getCurrentUserId());
    }

    private List<ConversationParticipant> loadConversationParticipantsForMember(Long conversationId, UUID userId) {
        List<ConversationParticipant> participants =
                participantRepository.findByConversationIdsWithUser(List.of(conversationId));
        if (participants.isEmpty()) {
            throw new ResourceNotFoundException("Conversation not found with id: " + conversationId);
        }
        cacheParticipants(conversationId, participants);
        boolean isMember = participants.stream().anyMatch(p -> p.getId().getUserId().equals(userId));
        if (!isMember) {
            throw new AccessDeniedException("You are not a participant in this conversation.");
        }
        return participants;
    }

    private ConversationParticipant findParticipant(List<ConversationParticipant> participants, UUID userId) {
        return participants.stream()
                .filter(p -> p.getId().getUserId().equals(userId))
                .findFirst()
                .orElseThrow(() -> new AccessDeniedException("You are not a participant in this conversation."));
    }

    private Map<Long, List<ConversationParticipant>> groupParticipants(List<Long> conversationIds) {
        Map<Long, List<ConversationParticipant>> grouped = new HashMap<>();
        for (ConversationParticipant participant : participantRepository.findByConversationIdsWithUser(conversationIds)) {
            grouped.computeIfAbsent(participant.getId().getConversationId(), ignored -> new ArrayList<>())
                    .add(participant);
        }
        return grouped;
    }

    private Map<Long, Long> loadUnreadCounts(UUID userId, List<Long> conversationIds) {
        Map<Long, Long> counts = new HashMap<>();
        for (Object[] row : messageRepository.countUnreadByConversationIds(userId, conversationIds)) {
            Long convId = (Long) row[0];
            Long count = (Long) row[1];
            counts.put(convId, count);
        }
        return counts;
    }

    private ConversationParticipant findPeerParticipant(List<ConversationParticipant> participants, UUID currentUserId) {
        return participants.stream()
                .filter(p -> !p.getId().getUserId().equals(currentUserId))
                .findFirst()
                .orElse(null);
    }

    private void cacheParticipants(Long conversationId, List<ConversationParticipant> participants) {
        if (participants.isEmpty()) {
            return;
        }
        Set<UUID> userIds = participants.stream()
                .map(p -> p.getId().getUserId())
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        putParticipantCache(conversationId, userIds);
    }

    private void putParticipantCache(Long conversationId, Set<UUID> userIds) {
        if (participantCache.size() >= MAX_PARTICIPANT_CACHE_ENTRIES) {
            participantCache.clear();
        }
        participantCache.put(conversationId, userIds);
    }

    private void sendEventAfterCommit(List<UUID> recipientUserIds, String eventName, Object payload) {
        if (recipientUserIds.isEmpty()) {
            return;
        }
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            recipientUserIds.forEach(userId -> sseService.sendEvent(userId, eventName, payload));
            return;
        }
        List<UUID> targets = List.copyOf(recipientUserIds);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                targets.forEach(userId -> sseService.sendEvent(userId, eventName, payload));
            }
        });
    }

    private ConversationSummaryResponse toSummaryResponse(
            Conversation conversation,
            ConversationParticipant peer,
            long unreadCount
    ) {
        return new ConversationSummaryResponse(
                conversation.getConversationId(),
                conversation.getType(),
                peer == null ? null : toContactResponse(peer.getUser()),
                conversation.getLastMessagePreview(),
                conversation.getLastMessageAt(),
                conversation.getLastSenderId(),
                unreadCount,
                peer == null ? null : peer.getLastReadMessageId()
        );
    }

    private MessageContactResponse toContactResponse(User user) {
        StudentProfile profile = user.getStudentProfile();
        AcademicGroup group = profile == null ? null : profile.getAcademicGroup();
        return new MessageContactResponse(
                user.getUserId(),
                user.getFullName(),
                user.getProfileImage(),
                profile == null ? null : profile.getStudentNumber(),
                group == null ? null : new AcademicGroupResponse(
                        group.getGroupId(),
                        group.getYear(),
                        group.getGroupType(),
                        group.getSectionName(),
                        group.getDepartment(),
                        group.getMajor()
                )
        );
    }

    private MessageResponse toMessageResponse(Message message) {
        return new MessageResponse(
                message.getMessageId(),
                message.getConversation().getConversationId(),
                message.getSender().getUserId(),
                message.getBody(),
                toReplyPreview(message.getReplyToMessage()),
                message.getForwardedFromName(),
                message.getCreatedAt(),
                message.getEditedAt()
        );
    }

    private ReplyPreviewResponse toReplyPreview(Message replyTo) {
        if (replyTo == null) {
            return null;
        }
        return new ReplyPreviewResponse(
                replyTo.getMessageId(),
                replyTo.getSender().getUserId(),
                resolveDisplayName(replyTo.getSender()),
                buildPreview(replyTo.getBody())
        );
    }

  private String resolveForwardedFromName(Message sourceMessage) {
        String name = StringUtils.hasText(sourceMessage.getForwardedFromName())
                ? sourceMessage.getForwardedFromName().trim()
                : resolveDisplayName(sourceMessage.getSender());
        return truncateSafely(name, FORWARDED_NAME_MAX_LENGTH);
    }

    private String resolveDisplayName(User user) {
        if (StringUtils.hasText(user.getFullName())) {
            return user.getFullName().trim();
        }
        StudentProfile profile = user.getStudentProfile();
        if (profile != null && StringUtils.hasText(profile.getStudentNumber())) {
            return profile.getStudentNumber().trim();
        }
        return "UIT Student";
    }

    private boolean isStudentUser(User user) {
        boolean hasStudentRole = user.getRoles().stream()
                .map(role -> role.getRoleName().toUpperCase(Locale.ROOT))
                .anyMatch(name -> "STUDENT".equals(name) || "CLUB_LEADER".equals(name));
        boolean hasAdminRole = user.getRoles().stream()
                .anyMatch(role -> "ADMIN".equals(role.getRoleName().toUpperCase(Locale.ROOT)));
        return hasStudentRole && !hasAdminRole;
    }

    private String buildDirectKey(UUID first, UUID second) {
        String a = first.toString();
        String b = second.toString();
        return a.compareTo(b) <= 0 ? a + ":" + b : b + ":" + a;
    }

    private int clampPageSize(Integer limit) {
        if (limit == null) {
            return DEFAULT_PAGE_SIZE;
        }
        return Math.max(1, Math.min(limit, MAX_PAGE_SIZE));
    }

    private String buildPreview(String body) {
        String singleLine = body.replaceAll("\\s+", " ").trim();
        return truncateSafely(singleLine, PREVIEW_MAX_LENGTH);
    }

    private String truncateSafely(String text, int maxCodeUnits) {
        if (text.length() <= maxCodeUnits) {
            return text;
        }
        int end = maxCodeUnits - 1;
        if (end > 0 && Character.isHighSurrogate(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(0, end) + "…";
    }

    private record TypingKey(Long conversationId, UUID userId) {
    }
}
