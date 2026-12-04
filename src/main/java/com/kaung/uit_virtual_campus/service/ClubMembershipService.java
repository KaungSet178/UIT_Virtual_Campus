package com.kaung.uit_virtual_campus.service;

import com.kaung.uit_virtual_campus.dto.ClubMemberManagementResponse;
import com.kaung.uit_virtual_campus.dto.ClubMemberResponse;
import com.kaung.uit_virtual_campus.dto.MyClubResponse;
import com.kaung.uit_virtual_campus.entity.Club;
import com.kaung.uit_virtual_campus.entity.ClubMembership;
import com.kaung.uit_virtual_campus.entity.ClubMembershipStatus;
import com.kaung.uit_virtual_campus.entity.NotificationEntityType;
import com.kaung.uit_virtual_campus.entity.NotificationType;
import com.kaung.uit_virtual_campus.entity.StudentProfile;
import com.kaung.uit_virtual_campus.entity.User;
import com.kaung.uit_virtual_campus.exception.ConflictException;
import com.kaung.uit_virtual_campus.exception.ResourceNotFoundException;
import com.kaung.uit_virtual_campus.repository.ClubMembershipRepository;
import com.kaung.uit_virtual_campus.repository.StudentProfileRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

@Service
@Transactional(readOnly = true)
public class ClubMembershipService {

    private final ClubService clubService;
    private final ClubMembershipRepository clubMembershipRepository;
    private final StudentProfileRepository studentProfileRepository;
    private final CurrentUserService currentUserService;
    private final ClubAuthorizationService authorizationService;
    private final ClubMapper clubMapper;
    private final NotificationService notificationService;

    public ClubMembershipService(
            ClubService clubService,
            ClubMembershipRepository clubMembershipRepository,
            StudentProfileRepository studentProfileRepository,
            CurrentUserService currentUserService,
            ClubAuthorizationService authorizationService,
            ClubMapper clubMapper,
            NotificationService notificationService
    ) {
        this.clubService = clubService;
        this.clubMembershipRepository = clubMembershipRepository;
        this.studentProfileRepository = studentProfileRepository;
        this.currentUserService = currentUserService;
        this.authorizationService = authorizationService;
        this.clubMapper = clubMapper;
        this.notificationService = notificationService;
    }

    public List<ClubMemberResponse> getActiveMembers(Long clubId) {
        clubService.findClubWithLeader(clubId);
        return clubMembershipRepository.findByClubIdAndStatusWithDetails(clubId, ClubMembershipStatus.ACTIVE).stream()
                .map(clubMapper::toPublicMemberResponse)
                .toList();
    }

    /** Active members, then suspended ones, so the leader can reinstate them. */
    public List<ClubMemberManagementResponse> getMembersForManagement(Long clubId) {
        User currentUser = currentUserService.getCurrentUser();
        Club club = clubService.findClubWithLeader(clubId);
        authorizationService.requireClubManager(currentUser, club);
        return Stream.concat(
                        clubMembershipRepository.findByClubIdAndStatusWithDetails(clubId, ClubMembershipStatus.ACTIVE).stream(),
                        clubMembershipRepository.findByClubIdAndStatusWithDetails(clubId, ClubMembershipStatus.SUSPENDED).stream())
                .map(clubMapper::toManagementMemberResponse)
                .toList();
    }

    @Transactional
    public ClubMemberManagementResponse suspendMember(Long clubId, Long membershipId) {
        ClubMembership membership = getManagedMembership(clubId, membershipId);
        if (membership.getClub().getLeader().getUserId().equals(membership.getStudent().getUser().getUserId())) {
            throw new ConflictException("The club leader cannot be suspended.");
        }
        if (membership.getStatus() != ClubMembershipStatus.ACTIVE) {
            throw new ConflictException("Only active members can be suspended.");
        }
        membership.suspend();
        notifyStudent(membership, NotificationType.CLUB_MEMBER_SUSPENDED, "Club Membership Suspended",
                "Your membership in " + membership.getClub().getClubName() + " was suspended by the club leader.");
        return clubMapper.toManagementMemberResponse(membership);
    }

    @Transactional
    public ClubMemberManagementResponse reinstateMember(Long clubId, Long membershipId) {
        ClubMembership membership = getManagedMembership(clubId, membershipId);
        if (membership.getStatus() != ClubMembershipStatus.SUSPENDED) {
            throw new ConflictException("Only suspended members can be reinstated.");
        }
        membership.activate();
        notifyStudent(membership, NotificationType.CLUB_MEMBER_REINSTATED, "Club Membership Restored",
                "Your membership in " + membership.getClub().getClubName() + " is active again.");
        return clubMapper.toManagementMemberResponse(membership);
    }

    /** Students waiting for the leader's answer, oldest request first. */
    public List<ClubMemberManagementResponse> getJoinRequests(Long clubId) {
        User currentUser = currentUserService.getCurrentUser();
        Club club = clubService.findClubWithLeader(clubId);
        authorizationService.requireClubManager(currentUser, club);
        return clubMembershipRepository.findByClubIdAndStatusWithDetails(clubId, ClubMembershipStatus.PENDING).stream()
                .sorted(Comparator.comparing(ClubMembership::getJoinedAt,
                        Comparator.nullsLast(Comparator.naturalOrder())))
                .map(clubMapper::toManagementMemberResponse)
                .toList();
    }

    @Transactional
    public ClubMemberManagementResponse approveJoinRequest(Long clubId, Long membershipId) {
        ClubMembership membership = getPendingRequest(clubId, membershipId);
        membership.approve();
        Club club = membership.getClub();
        notifyStudent(membership, NotificationType.CLUB_JOIN_APPROVED, "Join Request Approved",
                "You're now a member of " + club.getClubName() + ".");
        return clubMapper.toManagementMemberResponse(membership);
    }

    @Transactional
    public ClubMemberManagementResponse rejectJoinRequest(Long clubId, Long membershipId) {
        ClubMembership membership = getPendingRequest(clubId, membershipId);
        membership.reject();
        Club club = membership.getClub();
        notifyStudent(membership, NotificationType.CLUB_JOIN_REJECTED, "Join Request Declined",
                "Your request to join " + club.getClubName() + " was declined.");
        return clubMapper.toManagementMemberResponse(membership);
    }

    public List<MyClubResponse> getMyClubs() {
        UUID currentUserId = currentUserService.getCurrentUserId();
        return clubMembershipRepository.findByStudentIdWithDetails(currentUserId).stream()
                .map(membership -> clubMapper.toMyClubResponse(membership, currentUserId))
                .toList();
    }

    @Transactional
    public MyClubResponse joinClub(Long clubId) {
        User currentUser = currentUserService.getCurrentUser();
        authorizationService.requireStudent(currentUser);
        StudentProfile studentProfile = getStudentProfile(currentUser.getUserId());
        Club club = clubService.findClubWithLeader(clubId);

        ClubMembership membership = clubMembershipRepository
                .findByClubIdAndStudentIdWithDetails(clubId, currentUser.getUserId())
                .map(existing -> requestAgain(existing, clubId))
                .orElseGet(() -> clubMembershipRepository.save(ClubMembership.joinRequest(club, studentProfile)));

        notifyLeader(club, NotificationType.CLUB_JOIN_REQUESTED, "New Join Request",
                displayName(currentUser) + " asked to join " + club.getClubName() + ".");
        return clubMapper.toMyClubResponse(membership, currentUser.getUserId());
    }

    @Transactional
    public MyClubResponse leaveClub(Long clubId) {
        User currentUser = currentUserService.getCurrentUser();
        authorizationService.requireStudent(currentUser);
        Club club = clubService.findClubWithLeader(clubId);
        if (club.getLeader().getUserId().equals(currentUser.getUserId())) {
            throw new ConflictException("A club leader cannot leave their own club while they remain leader.");
        }

        ClubMembership membership = clubMembershipRepository
                .findByClubIdAndStudentIdWithDetails(clubId, currentUser.getUserId())
                .orElseThrow(() -> new ResourceNotFoundException("Club membership not found for current user."));

        if (membership.getStatus() == ClubMembershipStatus.LEFT
                || membership.getStatus() == ClubMembershipStatus.REJECTED) {
            throw new ConflictException("User has already left this club.");
        }
        if (membership.getStatus() == ClubMembershipStatus.SUSPENDED) {
            throw new ConflictException("Suspended memberships cannot be left by the student.");
        }

        boolean cancellingRequest = membership.getStatus() == ClubMembershipStatus.PENDING;
        membership.leave();
        if (cancellingRequest) {
            // The request simply disappears from the leader's list; no notification needed.
            return clubMapper.toMyClubResponse(membership, currentUser.getUserId());
        }
        notifyLeader(club, NotificationType.CLUB_MEMBER_LEFT, "Club Member Left",
                displayName(currentUser) + " left " + club.getClubName() + ".");
        return clubMapper.toMyClubResponse(membership, currentUser.getUserId());
    }

    private ClubMembership requestAgain(ClubMembership membership, Long clubId) {
        if (membership.getStatus() == ClubMembershipStatus.ACTIVE) {
            throw new ConflictException("User is already an active member of club id: " + clubId);
        }
        if (membership.getStatus() == ClubMembershipStatus.PENDING) {
            throw new ConflictException("A join request for this club is already pending.");
        }
        if (membership.getStatus() == ClubMembershipStatus.SUSPENDED) {
            throw new ConflictException("Suspended memberships cannot be reactivated by the student.");
        }
        membership.requestToJoin();
        return membership;
    }

    private ClubMembership getManagedMembership(Long clubId, Long membershipId) {
        User currentUser = currentUserService.getCurrentUser();
        Club club = clubService.findClubWithLeader(clubId);
        authorizationService.requireClubManager(currentUser, club);
        return clubMembershipRepository.findByIdWithDetails(membershipId)
                .filter(found -> found.getClub().getClubId().equals(clubId))
                .orElseThrow(() -> new ResourceNotFoundException("Club membership not found with id: " + membershipId));
    }

    private ClubMembership getPendingRequest(Long clubId, Long membershipId) {
        User currentUser = currentUserService.getCurrentUser();
        Club club = clubService.findClubWithLeader(clubId);
        authorizationService.requireClubManager(currentUser, club);
        ClubMembership membership = clubMembershipRepository.findByIdWithDetails(membershipId)
                .filter(found -> found.getClub().getClubId().equals(clubId))
                .orElseThrow(() -> new ResourceNotFoundException("Join request not found with id: " + membershipId));
        if (membership.getStatus() != ClubMembershipStatus.PENDING) {
            throw new ConflictException("This join request has already been answered.");
        }
        return membership;
    }

    private void notifyStudent(ClubMembership membership, NotificationType type, String title, String message) {
        notificationService.notifyUser(
                membership.getStudent().getUser().getUserId(),
                type,
                title,
                message,
                NotificationEntityType.CLUB,
                membership.getClub().getClubId()
        );
    }

    private StudentProfile getStudentProfile(UUID studentId) {
        return studentProfileRepository.findWithUserByStudentId(studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Student profile not found for current user."));
    }

    private void notifyLeader(Club club, NotificationType type, String title, String message) {
        notificationService.notifyUser(
                club.getLeader().getUserId(),
                type,
                title,
                message,
                NotificationEntityType.CLUB,
                club.getClubId()
        );
    }

    private String displayName(User user) {
        return user.getFullName() == null || user.getFullName().isBlank() ? user.getEmail() : user.getFullName();
    }
}
