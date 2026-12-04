package com.kaung.uit_virtual_campus.service;

import com.kaung.uit_virtual_campus.dto.ReservationCreateRequest;
import com.kaung.uit_virtual_campus.dto.ReservationQuotaResponse;
import com.kaung.uit_virtual_campus.dto.ReservationResponse;
import com.kaung.uit_virtual_campus.entity.NotificationEntityType;
import com.kaung.uit_virtual_campus.entity.NotificationType;
import com.kaung.uit_virtual_campus.entity.Reservation;
import com.kaung.uit_virtual_campus.entity.ReservationStatus;
import com.kaung.uit_virtual_campus.entity.Room;
import com.kaung.uit_virtual_campus.entity.User;
import com.kaung.uit_virtual_campus.exception.ConflictException;
import com.kaung.uit_virtual_campus.exception.ResourceNotFoundException;
import com.kaung.uit_virtual_campus.repository.ReservationRepository;
import com.kaung.uit_virtual_campus.repository.RoomRepository;
import com.kaung.uit_virtual_campus.repository.UserRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;

@Service
@Transactional(readOnly = true)
public class ReservationService {

    private final ReservationRepository reservationRepository;
    private final RoomRepository roomRepository;
    private final CurrentUserService currentUserService;
    private final RoomAvailabilityService availabilityService;
    private final NotificationService notificationService;
    private final UserRepository userRepository;
    private final Clock clock;
    /** Requests a student may make per day (Myanmar time); cancelled requests don't count. */
    private final int dailyRequestLimit;

    public ReservationService(
            ReservationRepository reservationRepository,
            RoomRepository roomRepository,
            CurrentUserService currentUserService,
            RoomAvailabilityService availabilityService,
            NotificationService notificationService,
            UserRepository userRepository,
            Clock clock,
            @Value("${app.reservations.daily-request-limit:3}") int dailyRequestLimit
    ) {
        this.reservationRepository = reservationRepository;
        this.roomRepository = roomRepository;
        this.currentUserService = currentUserService;
        this.availabilityService = availabilityService;
        this.notificationService = notificationService;
        this.userRepository = userRepository;
        this.clock = clock;
        this.dailyRequestLimit = dailyRequestLimit;
    }

    @Transactional
    public ReservationResponse createReservation(ReservationCreateRequest request) {
        User user = currentUserService.getCurrentUser();
        boolean limited = isLimited(user);
        if (limited) {
            lockUser(user);
            assertUnderDailyLimit(user);
        }
        Room room = lockRoom(request.roomId());
        availabilityService.validateDateTime(request.reservationDate(), request.startTime(), request.endTime());
        if (limited) {
            assertNoOwnOverlap(user, request);
        }
        availabilityService.assertAvailableForReservation(
                room.getRoomId(),
                request.reservationDate(),
                request.startTime(),
                request.endTime(),
                null
        );

        Reservation saved = reservationRepository.save(new Reservation(
                user,
                room,
                request.reservationDate(),
                request.startTime(),
                request.endTime(),
                request.purpose().trim()
        ));
        notifyAdmins(
                NotificationType.RESERVATION_SUBMITTED,
                "New Reservation Request",
                displayName(user) + " requested " + roomLabel(room) + " for " + reservationSlot(saved) + ".",
                saved.getReservationId()
        );
        return getReservationByIdForCurrentUser(saved.getReservationId());
    }

    public ReservationQuotaResponse getCurrentUserQuota() {
        User user = currentUserService.getCurrentUser();
        long used = requestsMadeToday(user);
        if (!isLimited(user)) {
            return new ReservationQuotaResponse(null, used, null);
        }
        return new ReservationQuotaResponse(dailyRequestLimit, used, (int) Math.max(0, dailyRequestLimit - used));
    }

    public List<ReservationResponse> getCurrentUserReservations() {
        UUID userId = currentUserService.getCurrentUserId();
        return reservationRepository.findByUserIdWithDetails(userId).stream()
                .map(this::toResponse)
                .toList();
    }

    public ReservationResponse getReservationByIdForCurrentUser(Long reservationId) {
        User currentUser = currentUserService.getCurrentUser();
        Reservation reservation = findWithDetails(reservationId);
        if (!isOwner(reservation, currentUser) && !hasRole(currentUser, "ADMIN")) {
            throw new AccessDeniedException("Access denied");
        }
        return toResponse(reservation);
    }

    public List<ReservationResponse> getReservationsForAdmin(
            ReservationStatus status,
            Long roomId,
            UUID userId,
            LocalDate reservationDate
    ) {
        return reservationRepository.findForAdmin(status, roomId, userId, reservationDate).stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional
    public ReservationResponse approveReservation(Long reservationId) {
        User admin = currentUserService.getCurrentUser();
        Reservation reservation = findWithDetails(reservationId);
        if (reservation.getStatus() != ReservationStatus.PENDING) {
            throw new ConflictException("Only pending reservations can be approved.");
        }

        lockRoom(reservation.getRoom().getRoomId());
        availabilityService.assertAvailableForReservation(
                reservation.getRoom().getRoomId(),
                reservation.getReservationDate(),
                reservation.getStartTime(),
                reservation.getEndTime(),
                reservation.getReservationId()
        );
        reservation.approve(admin);
        notificationService.notifyUser(
                reservation.getUser().getUserId(),
                NotificationType.RESERVATION_APPROVED,
                "Reservation Approved",
                "Your reservation for " + roomLabel(reservation.getRoom()) + " on " + reservationSlot(reservation)
                        + " has been approved.",
                NotificationEntityType.RESERVATION,
                reservation.getReservationId()
        );
        return toResponse(reservation);
    }

    @Transactional
    public ReservationResponse rejectReservation(Long reservationId) {
        Reservation reservation = findWithDetails(reservationId);
        if (reservation.getStatus() != ReservationStatus.PENDING) {
            throw new ConflictException("Only pending reservations can be rejected.");
        }
        reservation.reject();
        notificationService.notifyUser(
                reservation.getUser().getUserId(),
                NotificationType.RESERVATION_REJECTED,
                "Reservation Rejected",
                "Your reservation for " + roomLabel(reservation.getRoom()) + " on " + reservationSlot(reservation)
                        + " has been rejected.",
                NotificationEntityType.RESERVATION,
                reservation.getReservationId()
        );
        return toResponse(reservation);
    }

    @Transactional
    public ReservationResponse cancelReservation(Long reservationId) {
        User currentUser = currentUserService.getCurrentUser();
        Reservation reservation = findWithDetails(reservationId);
        if (!isOwner(reservation, currentUser) && !hasRole(currentUser, "ADMIN")) {
            throw new AccessDeniedException("Access denied");
        }
        if (reservation.getStatus() != ReservationStatus.PENDING
                && reservation.getStatus() != ReservationStatus.APPROVED) {
            throw new ConflictException("Reservation cannot be cancelled from status: " + reservation.getStatus() + ".");
        }
        if (reservation.getStatus() == ReservationStatus.APPROVED) {
            lockRoom(reservation.getRoom().getRoomId());
        }
        reservation.cancel();
        notifyAdmins(
                NotificationType.RESERVATION_CANCELLED,
                "Reservation Cancelled",
                displayName(reservation.getUser()) + " cancelled " + roomLabel(reservation.getRoom())
                        + " for " + reservationSlot(reservation) + ".",
                reservation.getReservationId()
        );
        return toResponse(reservation);
    }

    private Reservation findWithDetails(Long reservationId) {
        return reservationRepository.findByIdWithDetails(reservationId)
                .orElseThrow(() -> new ResourceNotFoundException("Reservation not found with id: " + reservationId));
    }

    private Room lockRoom(Long roomId) {
        return roomRepository.findByIdForUpdate(roomId)
                .orElseThrow(() -> new ResourceNotFoundException("Room not found with id: " + roomId));
    }

    /** Admins book on the university's behalf, so the daily limit and overlap rule are for everyone else. */
    private boolean isLimited(User user) {
        return !hasRole(user, "ADMIN");
    }

    private void lockUser(User user) {
        userRepository.findByIdForUpdate(user.getUserId())
                .orElseThrow(() -> new ResourceNotFoundException("User not found with id: " + user.getUserId()));
    }

    private long requestsMadeToday(User user) {
        ZonedDateTime startOfToday = LocalDate.now(clock).atStartOfDay(clock.getZone());
        return reservationRepository.countRequestsMadeBetween(
                user.getUserId(),
                startOfToday.toOffsetDateTime(),
                startOfToday.plusDays(1).toOffsetDateTime()
        );
    }

    private void assertUnderDailyLimit(User user) {
        if (requestsMadeToday(user) >= dailyRequestLimit) {
            throw new ConflictException("You've reached today's limit of " + dailyRequestLimit + " reservation "
                    + (dailyRequestLimit == 1 ? "request" : "requests") + ". Try again tomorrow.");
        }
    }

    /** Nobody can be in two rooms at once: block a request that overlaps one of the user's own active bookings. */
    private void assertNoOwnOverlap(User user, ReservationCreateRequest request) {
        List<Reservation> overlapping = reservationRepository.findOwnActiveOverlapping(
                user.getUserId(),
                request.reservationDate(),
                request.startTime(),
                request.endTime()
        );
        if (!overlapping.isEmpty()) {
            Reservation existing = overlapping.get(0);
            throw new ConflictException("You already have a reservation for " + roomLabel(existing.getRoom())
                    + " on " + reservationSlot(existing) + ". Cancel it or pick a different time.");
        }
    }

    private boolean isOwner(Reservation reservation, User currentUser) {
        return reservation.getUser().getUserId().equals(currentUser.getUserId());
    }

    private boolean hasRole(User user, String roleName) {
        return user.getRoles().stream()
                .anyMatch(role -> role.getRoleName().equalsIgnoreCase(roleName));
    }

    private void notifyAdmins(NotificationType type, String title, String message, Long reservationId) {
        notificationService.notifyUsers(
                userRepository.findUserIdsByRoleName("ADMIN"),
                type,
                title,
                message,
                NotificationEntityType.RESERVATION,
                reservationId
        );
    }

    private String reservationSlot(Reservation reservation) {
        DateTimeFormatter dateFormatter = DateTimeFormatter.ofPattern("MMM d");
        DateTimeFormatter timeFormatter = DateTimeFormatter.ofPattern("HH:mm");
        return reservation.getReservationDate().format(dateFormatter) + ", "
                + reservation.getStartTime().format(timeFormatter) + "-"
                + reservation.getEndTime().format(timeFormatter);
    }

    private String roomLabel(Room room) {
        if (room.getRoomName() == null || room.getRoomName().isBlank()) {
            return "Room " + room.getRoomNumber();
        }
        return room.getRoomName();
    }

    private String displayName(User user) {
        return user.getFullName() == null || user.getFullName().isBlank() ? user.getEmail() : user.getFullName();
    }

    private ReservationResponse toResponse(Reservation reservation) {
        User approver = reservation.getApprovedBy();
        return new ReservationResponse(
                reservation.getReservationId(),
                reservation.getUser().getUserId(),
                reservation.getUser().getEmail(),
                reservation.getUser().getFullName(),
                reservation.getRoom().getRoomId(),
                reservation.getRoom().getRoomNumber(),
                reservation.getRoom().getRoomName(),
                reservation.getRoom().getFloor().getBuilding().getBuildingId(),
                reservation.getRoom().getFloor().getBuilding().getBuildingName(),
                reservation.getRoom().getFloor().getFloorId(),
                reservation.getRoom().getFloor().getFloorNumber(),
                reservation.getReservationDate(),
                reservation.getStartTime(),
                reservation.getEndTime(),
                reservation.getPurpose(),
                reservation.getStatus(),
                approver == null ? null : approver.getUserId(),
                approver == null ? null : approver.getEmail(),
                approver == null ? null : approver.getFullName(),
                reservation.getCreatedAt(),
                reservation.getUpdatedAt()
        );
    }
}
