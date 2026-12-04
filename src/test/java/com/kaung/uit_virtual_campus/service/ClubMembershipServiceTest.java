package com.kaung.uit_virtual_campus.service;

import com.kaung.uit_virtual_campus.dto.MyClubResponse;
import com.kaung.uit_virtual_campus.entity.Club;
import com.kaung.uit_virtual_campus.entity.ClubMembership;
import com.kaung.uit_virtual_campus.entity.ClubMembershipStatus;
import com.kaung.uit_virtual_campus.entity.NotificationEntityType;
import com.kaung.uit_virtual_campus.entity.NotificationType;
import com.kaung.uit_virtual_campus.entity.Role;
import com.kaung.uit_virtual_campus.entity.StudentProfile;
import com.kaung.uit_virtual_campus.entity.User;
import com.kaung.uit_virtual_campus.exception.ConflictException;
import com.kaung.uit_virtual_campus.exception.ResourceNotFoundException;
import com.kaung.uit_virtual_campus.repository.ClubMembershipRepository;
import com.kaung.uit_virtual_campus.repository.StudentProfileRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ClubMembershipServiceTest {

    @Mock
    private ClubService clubService;

    @Mock
    private ClubMembershipRepository clubMembershipRepository;

    @Mock
    private StudentProfileRepository studentProfileRepository;

    @Mock
    private CurrentUserService currentUserService;

    @Mock
    private NotificationService notificationService;

    private ClubMembershipService membershipService;
    private User student;
    private User leader;
    private StudentProfile studentProfile;
    private Club club;

    @BeforeEach
    void setUp() {
        ClubAuthorizationService auth = new ClubAuthorizationService();
        ClubMapper mapper = new ClubMapper();
        membershipService = new ClubMembershipService(
                clubService,
                clubMembershipRepository,
                studentProfileRepository,
                currentUserService,
                auth,
                mapper,
                notificationService
        );
        Role studentRole = new Role((short) 1, "STUDENT");
        Role leaderRole = new Role((short) 2, "CLUB_LEADER");
        student = new User(UUID.randomUUID(), "student@example.com", "Student", null,
                LocalDateTime.now(), LocalDateTime.now(), Set.of(studentRole));
        leader = new User(UUID.randomUUID(), "leader@example.com", "Leader", null,
                LocalDateTime.now(), LocalDateTime.now(), Set.of(studentRole, leaderRole));
        studentProfile = new StudentProfile(student, "S001", "CS", (short) 1);
        club = new Club(10L, leader, "Programming Club", "Desc", null, null, null, null, null);
    }

    @Test
    @DisplayName("Joining a club sends a pending request and notifies the leader")
    void studentJoinCreatesPendingRequest() {
        when(currentUserService.getCurrentUser()).thenReturn(student);
        when(studentProfileRepository.findWithUserByStudentId(student.getUserId())).thenReturn(Optional.of(studentProfile));
        when(clubService.findClubWithLeader(10L)).thenReturn(club);
        when(clubMembershipRepository.findByClubIdAndStudentIdWithDetails(10L, student.getUserId())).thenReturn(Optional.empty());
        when(clubMembershipRepository.save(any(ClubMembership.class))).thenAnswer(invocation -> invocation.getArgument(0));

        MyClubResponse response = membershipService.joinClub(10L);

        assertThat(response.membershipStatus()).isEqualTo(ClubMembershipStatus.PENDING);
        verify(notificationService).notifyUser(eq(leader.getUserId()), eq(NotificationType.CLUB_JOIN_REQUESTED),
                any(), any(), eq(NotificationEntityType.CLUB), eq(10L));
    }

    @Test
    @DisplayName("A pending request cannot be sent twice")
    void pendingRequestCannotBeSentAgain() {
        ClubMembership membership = new ClubMembership(100L, club, studentProfile, null, ClubMembershipStatus.PENDING);
        when(currentUserService.getCurrentUser()).thenReturn(student);
        when(studentProfileRepository.findWithUserByStudentId(student.getUserId())).thenReturn(Optional.of(studentProfile));
        when(clubService.findClubWithLeader(10L)).thenReturn(club);
        when(clubMembershipRepository.findByClubIdAndStudentIdWithDetails(10L, student.getUserId()))
                .thenReturn(Optional.of(membership));

        assertThatThrownBy(() -> membershipService.joinClub(10L))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("already pending");
        verify(notificationService, never()).notifyUser(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("A turned-down student can ask again")
    void rejectedStudentCanRequestAgain() {
        ClubMembership membership = new ClubMembership(100L, club, studentProfile, null, ClubMembershipStatus.REJECTED);
        when(currentUserService.getCurrentUser()).thenReturn(student);
        when(studentProfileRepository.findWithUserByStudentId(student.getUserId())).thenReturn(Optional.of(studentProfile));
        when(clubService.findClubWithLeader(10L)).thenReturn(club);
        when(clubMembershipRepository.findByClubIdAndStudentIdWithDetails(10L, student.getUserId()))
                .thenReturn(Optional.of(membership));

        assertThat(membershipService.joinClub(10L).membershipStatus()).isEqualTo(ClubMembershipStatus.PENDING);
    }

    @Test
    @DisplayName("A student can cancel a pending request without notifying the leader")
    void studentCanCancelPendingRequest() {
        ClubMembership membership = new ClubMembership(100L, club, studentProfile, null, ClubMembershipStatus.PENDING);
        when(currentUserService.getCurrentUser()).thenReturn(student);
        when(clubService.findClubWithLeader(10L)).thenReturn(club);
        when(clubMembershipRepository.findByClubIdAndStudentIdWithDetails(10L, student.getUserId()))
                .thenReturn(Optional.of(membership));

        assertThat(membershipService.leaveClub(10L).membershipStatus()).isEqualTo(ClubMembershipStatus.LEFT);
        verify(notificationService, never()).notifyUser(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("The leader can approve a request, and the student is told")
    void leaderApprovesRequest() {
        ClubMembership membership = new ClubMembership(100L, club, studentProfile, null, ClubMembershipStatus.PENDING);
        when(currentUserService.getCurrentUser()).thenReturn(leader);
        when(clubService.findClubWithLeader(10L)).thenReturn(club);
        when(clubMembershipRepository.findByIdWithDetails(100L)).thenReturn(Optional.of(membership));

        membershipService.approveJoinRequest(10L, 100L);

        assertThat(membership.getStatus()).isEqualTo(ClubMembershipStatus.ACTIVE);
        assertThat(membership.getJoinedAt()).isNotNull();
        verify(notificationService).notifyUser(eq(student.getUserId()), eq(NotificationType.CLUB_JOIN_APPROVED),
                any(), any(), eq(NotificationEntityType.CLUB), eq(10L));
    }

    @Test
    @DisplayName("The leader can reject a request, and the student is told")
    void leaderRejectsRequest() {
        ClubMembership membership = new ClubMembership(100L, club, studentProfile, null, ClubMembershipStatus.PENDING);
        when(currentUserService.getCurrentUser()).thenReturn(leader);
        when(clubService.findClubWithLeader(10L)).thenReturn(club);
        when(clubMembershipRepository.findByIdWithDetails(100L)).thenReturn(Optional.of(membership));

        membershipService.rejectJoinRequest(10L, 100L);

        assertThat(membership.getStatus()).isEqualTo(ClubMembershipStatus.REJECTED);
        verify(notificationService).notifyUser(eq(student.getUserId()), eq(NotificationType.CLUB_JOIN_REJECTED),
                any(), any(), eq(NotificationEntityType.CLUB), eq(10L));
    }

    @Test
    @DisplayName("The leader can suspend an active member, and the student is told")
    void leaderSuspendsMember() {
        ClubMembership membership = new ClubMembership(100L, club, studentProfile, null, ClubMembershipStatus.ACTIVE);
        when(currentUserService.getCurrentUser()).thenReturn(leader);
        when(clubService.findClubWithLeader(10L)).thenReturn(club);
        when(clubMembershipRepository.findByIdWithDetails(100L)).thenReturn(Optional.of(membership));

        membershipService.suspendMember(10L, 100L);

        assertThat(membership.getStatus()).isEqualTo(ClubMembershipStatus.SUSPENDED);
        verify(notificationService).notifyUser(eq(student.getUserId()), eq(NotificationType.CLUB_MEMBER_SUSPENDED),
                any(), any(), eq(NotificationEntityType.CLUB), eq(10L));
    }

    @Test
    @DisplayName("The leader can reinstate a suspended member, and the student is told")
    void leaderReinstatesMember() {
        ClubMembership membership = new ClubMembership(100L, club, studentProfile, null, ClubMembershipStatus.SUSPENDED);
        when(currentUserService.getCurrentUser()).thenReturn(leader);
        when(clubService.findClubWithLeader(10L)).thenReturn(club);
        when(clubMembershipRepository.findByIdWithDetails(100L)).thenReturn(Optional.of(membership));

        membershipService.reinstateMember(10L, 100L);

        assertThat(membership.getStatus()).isEqualTo(ClubMembershipStatus.ACTIVE);
        verify(notificationService).notifyUser(eq(student.getUserId()), eq(NotificationType.CLUB_MEMBER_REINSTATED),
                any(), any(), eq(NotificationEntityType.CLUB), eq(10L));
    }

    @Test
    @DisplayName("The leader cannot suspend themselves")
    void leaderCannotSuspendSelf() {
        StudentProfile leaderProfile = new StudentProfile(leader, "S002", "CS", (short) 1);
        ClubMembership membership = new ClubMembership(100L, club, leaderProfile, null, ClubMembershipStatus.ACTIVE);
        when(currentUserService.getCurrentUser()).thenReturn(leader);
        when(clubService.findClubWithLeader(10L)).thenReturn(club);
        when(clubMembershipRepository.findByIdWithDetails(100L)).thenReturn(Optional.of(membership));

        assertThatThrownBy(() -> membershipService.suspendMember(10L, 100L))
                .isInstanceOf(ConflictException.class);
        assertThat(membership.getStatus()).isEqualTo(ClubMembershipStatus.ACTIVE);
    }

    @Test
    @DisplayName("Only active members can be suspended, and only suspended ones reinstated")
    void suspendAndReinstateNeedTheRightStatus() {
        ClubMembership pending = new ClubMembership(100L, club, studentProfile, null, ClubMembershipStatus.PENDING);
        when(currentUserService.getCurrentUser()).thenReturn(leader);
        when(clubService.findClubWithLeader(10L)).thenReturn(club);
        when(clubMembershipRepository.findByIdWithDetails(100L)).thenReturn(Optional.of(pending));

        assertThatThrownBy(() -> membershipService.suspendMember(10L, 100L))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> membershipService.reinstateMember(10L, 100L))
                .isInstanceOf(ConflictException.class);
        assertThat(pending.getStatus()).isEqualTo(ClubMembershipStatus.PENDING);
        verify(notificationService, never()).notifyUser(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("Other students cannot suspend members")
    void otherStudentCannotSuspend() {
        when(currentUserService.getCurrentUser()).thenReturn(student);
        when(clubService.findClubWithLeader(10L)).thenReturn(club);

        assertThatThrownBy(() -> membershipService.suspendMember(10L, 100L))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    @DisplayName("Only the club's leader can answer requests")
    void otherStudentCannotApprove() {
        when(currentUserService.getCurrentUser()).thenReturn(student);
        when(clubService.findClubWithLeader(10L)).thenReturn(club);

        assertThatThrownBy(() -> membershipService.approveJoinRequest(10L, 100L))
                .isInstanceOf(AccessDeniedException.class);
        verify(notificationService, never()).notifyUser(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("A request that was already answered cannot be answered again")
    void answeredRequestCannotBeAnsweredAgain() {
        ClubMembership membership = new ClubMembership(100L, club, studentProfile, null, ClubMembershipStatus.ACTIVE);
        when(currentUserService.getCurrentUser()).thenReturn(leader);
        when(clubService.findClubWithLeader(10L)).thenReturn(club);
        when(clubMembershipRepository.findByIdWithDetails(100L)).thenReturn(Optional.of(membership));

        assertThatThrownBy(() -> membershipService.rejectJoinRequest(10L, 100L))
                .isInstanceOf(ConflictException.class);
        assertThat(membership.getStatus()).isEqualTo(ClubMembershipStatus.ACTIVE);
    }

    @Test
    @DisplayName("A request from another club is not found")
    void requestFromAnotherClubIsNotFound() {
        Club otherClub = new Club(11L, leader, "Art Club", "Desc", null, null, null, null, null);
        ClubMembership membership = new ClubMembership(100L, otherClub, studentProfile, null, ClubMembershipStatus.PENDING);
        when(currentUserService.getCurrentUser()).thenReturn(leader);
        when(clubService.findClubWithLeader(10L)).thenReturn(club);
        when(clubMembershipRepository.findByIdWithDetails(100L)).thenReturn(Optional.of(membership));

        assertThatThrownBy(() -> membershipService.approveJoinRequest(10L, 100L))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThat(membership.getStatus()).isEqualTo(ClubMembershipStatus.PENDING);
    }

    @Test
    @DisplayName("Non-student cannot join club")
    void nonStudentCannotJoinClub() {
        User nonStudent = new User(UUID.randomUUID(), "user@example.com", "User", null,
                LocalDateTime.now(), LocalDateTime.now(), Set.of());
        when(currentUserService.getCurrentUser()).thenReturn(nonStudent);

        assertThatThrownBy(() -> membershipService.joinClub(10L))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    @DisplayName("Left membership can ask to rejoin")
    void leftMembershipCanRejoin() {
        ClubMembership membership = new ClubMembership(100L, club, studentProfile, null, ClubMembershipStatus.LEFT);
        when(currentUserService.getCurrentUser()).thenReturn(student);
        when(studentProfileRepository.findWithUserByStudentId(student.getUserId())).thenReturn(Optional.of(studentProfile));
        when(clubService.findClubWithLeader(10L)).thenReturn(club);
        when(clubMembershipRepository.findByClubIdAndStudentIdWithDetails(10L, student.getUserId()))
                .thenReturn(Optional.of(membership));

        MyClubResponse response = membershipService.joinClub(10L);

        assertThat(response.membershipStatus()).isEqualTo(ClubMembershipStatus.PENDING);
    }

    @Test
    @DisplayName("Active membership cannot join again")
    void activeMembershipCannotJoinAgain() {
        ClubMembership membership = new ClubMembership(100L, club, studentProfile, null, ClubMembershipStatus.ACTIVE);
        when(currentUserService.getCurrentUser()).thenReturn(student);
        when(studentProfileRepository.findWithUserByStudentId(student.getUserId())).thenReturn(Optional.of(studentProfile));
        when(clubService.findClubWithLeader(10L)).thenReturn(club);
        when(clubMembershipRepository.findByClubIdAndStudentIdWithDetails(10L, student.getUserId()))
                .thenReturn(Optional.of(membership));

        assertThatThrownBy(() -> membershipService.joinClub(10L))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("already an active member");
    }

    @Test
    @DisplayName("Suspended membership cannot self-reactivate")
    void suspendedMembershipCannotRejoin() {
        ClubMembership membership = new ClubMembership(100L, club, studentProfile, null, ClubMembershipStatus.SUSPENDED);
        when(currentUserService.getCurrentUser()).thenReturn(student);
        when(studentProfileRepository.findWithUserByStudentId(student.getUserId())).thenReturn(Optional.of(studentProfile));
        when(clubService.findClubWithLeader(10L)).thenReturn(club);
        when(clubMembershipRepository.findByClubIdAndStudentIdWithDetails(10L, student.getUserId()))
                .thenReturn(Optional.of(membership));

        assertThatThrownBy(() -> membershipService.joinClub(10L))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("Suspended memberships cannot be reactivated");
    }

    @Test
    @DisplayName("Active member can leave club")
    void activeMemberCanLeaveClub() {
        ClubMembership membership = new ClubMembership(100L, club, studentProfile, null, ClubMembershipStatus.ACTIVE);
        when(currentUserService.getCurrentUser()).thenReturn(student);
        when(clubService.findClubWithLeader(10L)).thenReturn(club);
        when(clubMembershipRepository.findByClubIdAndStudentIdWithDetails(10L, student.getUserId()))
                .thenReturn(Optional.of(membership));

        MyClubResponse response = membershipService.leaveClub(10L);

        assertThat(response.membershipStatus()).isEqualTo(ClubMembershipStatus.LEFT);
    }

    @Test
    @DisplayName("Left membership cannot leave again")
    void leftMembershipCannotLeaveAgain() {
        ClubMembership membership = new ClubMembership(100L, club, studentProfile, null, ClubMembershipStatus.LEFT);
        when(currentUserService.getCurrentUser()).thenReturn(student);
        when(clubService.findClubWithLeader(10L)).thenReturn(club);
        when(clubMembershipRepository.findByClubIdAndStudentIdWithDetails(10L, student.getUserId()))
                .thenReturn(Optional.of(membership));

        assertThatThrownBy(() -> membershipService.leaveClub(10L))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("already left");
    }

    @Test
    @DisplayName("Suspended membership cannot be left by student")
    void suspendedMembershipCannotLeave() {
        ClubMembership membership = new ClubMembership(100L, club, studentProfile, null, ClubMembershipStatus.SUSPENDED);
        when(currentUserService.getCurrentUser()).thenReturn(student);
        when(clubService.findClubWithLeader(10L)).thenReturn(club);
        when(clubMembershipRepository.findByClubIdAndStudentIdWithDetails(10L, student.getUserId()))
                .thenReturn(Optional.of(membership));

        assertThatThrownBy(() -> membershipService.leaveClub(10L))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("Suspended memberships cannot be left");
    }

    @Test
    @DisplayName("Leader cannot leave own club")
    void leaderCannotLeaveOwnClub() {
        when(currentUserService.getCurrentUser()).thenReturn(leader);
        when(clubService.findClubWithLeader(10L)).thenReturn(club);

        assertThatThrownBy(() -> membershipService.leaveClub(10L))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("leader cannot leave");
    }
}
