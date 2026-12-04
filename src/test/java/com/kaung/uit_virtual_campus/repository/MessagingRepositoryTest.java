package com.kaung.uit_virtual_campus.repository;

import com.kaung.uit_virtual_campus.entity.Conversation;
import com.kaung.uit_virtual_campus.entity.ConversationParticipant;
import com.kaung.uit_virtual_campus.entity.ConversationType;
import com.kaung.uit_virtual_campus.entity.Message;
import com.kaung.uit_virtual_campus.entity.Role;
import com.kaung.uit_virtual_campus.entity.StudentProfile;
import com.kaung.uit_virtual_campus.entity.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.data.domain.PageRequest;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
class MessagingRepositoryTest {

    @Autowired
    private TestEntityManager entityManager;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ConversationRepository conversationRepository;

    @Autowired
    private ConversationParticipantRepository participantRepository;

    @Autowired
    private MessageRepository messageRepository;

    private User alice;
    private User bob;
    private User admin;
    private Conversation conversation;

    @BeforeEach
    void setUp() {
        Role studentRole = entityManager.persist(new Role((short) 1, "STUDENT"));
        Role adminRole = entityManager.persist(new Role((short) 2, "ADMIN"));

        LocalDateTime now = LocalDateTime.now();
        alice = entityManager.persist(new User(
                UUID.randomUUID(), "alice@uit.edu.mm", "Alice", null, now, now, Set.of(studentRole)));
        bob = entityManager.persist(new User(
                UUID.randomUUID(), "bob@uit.edu.mm", "Bob", null, now, now, Set.of(studentRole)));
        admin = entityManager.persist(new User(
                UUID.randomUUID(), "admin@uit.edu.mm", "Admin", null, now, now, Set.of(adminRole)));

        entityManager.persist(new StudentProfile(alice, "TNT-1001", "CS", (short) 3));
        entityManager.persist(new StudentProfile(bob, "TNT-1002", "CT", (short) 3));

        OffsetDateTime t0 = OffsetDateTime.of(2026, 12, 4, 10, 0, 0, 0, ZoneOffset.UTC);
        conversation = entityManager.persist(new Conversation(ConversationType.DIRECT, "k1", t0));
        entityManager.persist(new ConversationParticipant(conversation, alice, t0));
        entityManager.persist(new ConversationParticipant(conversation, bob, t0));

        entityManager.persist(new Message(conversation, bob, "First", t0.plusMinutes(1)));
        entityManager.persist(new Message(conversation, bob, "Second", t0.plusMinutes(2)));
        entityManager.persist(new Message(conversation, alice, "Third", t0.plusMinutes(3)));

        entityManager.flush();
        entityManager.clear();
    }

    @Test
    @DisplayName("findMessageContacts excludes self and admins and filters by name or student number")
    void findMessageContactsFiltersSafely() {
        List<User> allForAlice = userRepository.findMessageContacts(alice.getUserId(), "", PageRequest.of(0, 25));
        assertThat(allForAlice).extracting(User::getUserId).containsExactly(bob.getUserId());
        assertThat(allForAlice).extracting(User::getUserId).doesNotContain(alice.getUserId(), admin.getUserId());

        List<User> byNumber = userRepository.findMessageContacts(alice.getUserId(), "1002", PageRequest.of(0, 25));
        assertThat(byNumber).extracting(User::getFullName).containsExactly("Bob");

        // Should not match email to keep emails private.
        List<User> byEmail = userRepository.findMessageContacts(alice.getUserId(), "bob@uit.edu.mm", PageRequest.of(0, 25));
        assertThat(byEmail).isEmpty();
    }

    @Test
    @DisplayName("MessageRepository counts unread messages and paginates with cursor")
    void countsUnreadAndPaginates() {
        assertThat(messageRepository.countTotalUnread(alice.getUserId())).isEqualTo(2L);
        assertThat(messageRepository.countTotalUnread(bob.getUserId())).isEqualTo(1L);

        List<Message> latestTwo = messageRepository.findPageByConversationId(
                conversation.getConversationId(), null, PageRequest.of(0, 2));
        assertThat(latestTwo).extracting(Message::getBody).containsExactly("Third", "Second");

        Long cursor = latestTwo.get(1).getMessageId();
        List<Message> older = messageRepository.findPageByConversationId(
                conversation.getConversationId(), cursor, PageRequest.of(0, 2));
        assertThat(older).extracting(Message::getBody).containsExactly("First");
    }

    @Test
    @DisplayName("Orders SAVED conversation first and loads replyToMessage details")
    void ordersSavedFirstAndLoadsReply() {
        User managedAlice = entityManager.find(User.class, alice.getUserId());
        User managedBob = entityManager.find(User.class, bob.getUserId());
        Conversation managedConv = entityManager.find(Conversation.class, conversation.getConversationId());

        OffsetDateTime t1 = OffsetDateTime.of(2026, 12, 4, 11, 0, 0, 0, ZoneOffset.UTC);
        Conversation saved = entityManager.persist(
                new Conversation(ConversationType.SAVED, "SAVED:" + managedAlice.getUserId(), t1.minusHours(2)));
        entityManager.persist(new ConversationParticipant(saved, managedAlice, t1));

        Message parent = messageRepository.findTopByConversationConversationIdOrderByMessageIdDesc(
                managedConv.getConversationId()).orElseThrow();
        entityManager.persist(new Message(managedConv, managedBob, "Reply body", parent, null, t1));
        entityManager.flush();
        entityManager.clear();

        List<Conversation> ordered = conversationRepository.findUserConversationsOrderByActivity(alice.getUserId());
        assertThat(ordered).hasSize(2);
        assertThat(ordered.get(0).getType()).isEqualTo(ConversationType.SAVED);

        List<Message> page = messageRepository.findPageByConversationId(
                conversation.getConversationId(), null, PageRequest.of(0, 1));
        assertThat(page.get(0).getReplyToMessage()).isNotNull();
        assertThat(page.get(0).getReplyToMessage().getSender().getFullName()).isEqualTo("Alice");

        messageRepository.clearReplyReferences(parent.getMessageId());
        messageRepository.deleteById(parent.getMessageId());
        entityManager.flush();
        entityManager.clear();

        List<Message> afterDelete = messageRepository.findPageByConversationId(
                conversation.getConversationId(), null, PageRequest.of(0, 1));
        assertThat(afterDelete.get(0).getReplyToMessage()).isNull();
    }
}
