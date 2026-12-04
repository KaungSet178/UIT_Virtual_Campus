package com.kaung.uit_virtual_campus.service;

import com.kaung.uit_virtual_campus.dto.ReservationCreateRequest;
import com.kaung.uit_virtual_campus.dto.ReservationQuotaResponse;
import com.kaung.uit_virtual_campus.dto.ReservationResponse;
import com.kaung.uit_virtual_campus.entity.Building;
import com.kaung.uit_virtual_campus.entity.Floor;
import com.kaung.uit_virtual_campus.entity.Reservation;
import com.kaung.uit_virtual_campus.entity.ReservationStatus;
import com.kaung.uit_virtual_campus.entity.Role;
import com.kaung.uit_virtual_campus.entity.Room;
import com.kaung.uit_virtual_campus.entity.User;
import com.kaung.uit_virtual_campus.exception.ConflictException;
import com.kaung.uit_virtual_campus.repository.ReservationRepository;
import com.kaung.uit_virtual_campus.repository.RoomRepository;
import com.kaung.uit_virtual_campus.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ReservationServiceTest {

    @Mock
    private ReservationRepository reservationRepository;

    @Mock
    private RoomRepository roomRepository;

    @Mock
    private CurrentUserService currentUserService;

    @Mock
    private RoomAvailabilityService availabilityService;

    @Mock
    private NotificationService notificationService;

    @Mock
    private UserRepository userRepository;

    private ReservationService reservationService;
    private User user;
    private User admin;
    private Room room;
    private Reservation reservation;

    @BeforeEach
    void setUp() {
        reservationService = new ReservationService(
                reservationRepository,
                roomRepository,
                currentUserService,
                availabilityService,
                notificationService,
                userRepository,
                // 2026-08-20 09:30 in Yangon.
                Clock.fixed(Instant.parse("2026-08-20T03:00:00Z"), ZoneId.of("Asia/Yangon")),
                3
        );
        user = new User(UUID.randomUUID(), "user@example.com", "User", null, LocalDateTime.now(), LocalDateTime.now(), Set.of());
        admin = new User(UUID.randomUUID(), "admin@example.com", "Admin", null, LocalDateTime.now(), LocalDateTime.now(), Set.of(new Role((short) 3, "ADMIN")));
        Building building = new Building(1L, "Building 1", "Main");
        Floor floor = new Floor(101L, building, 1);
        room = new Room(10L, floor, "111", "Room 111", "CLASSROOM", "Room", "room_111");
        reservation = new Reservation(30L, user, room, LocalDate.of(2026, 8, 24),
                LocalTime.of(9, 0), LocalTime.of(10, 0), "Meeting", ReservationStatus.PENDING,
                null, null, null);
    }

    private ReservationCreateRequest meetingRequest() {
        return new ReservationCreateRequest(
                10L,
                LocalDate.of(2026, 8, 24),
                LocalTime.of(9, 0),
                LocalTime.of(10, 0),
                " Meeting "
        );
    }

    @Test
    @DisplayName("Fourth request of the day is refused, counted over the Myanmar calendar day")
    void createReservationRefusesOverDailyLimit() {
        when(currentUserService.getCurrentUser()).thenReturn(user);
        when(userRepository.findByIdForUpdate(user.getUserId())).thenReturn(Optional.of(user));
        OffsetDateTime startOfDay = OffsetDateTime.of(2026, 8, 20, 0, 0, 0, 0, ZoneOffset.ofHoursMinutes(6, 30));
        when(reservationRepository.countRequestsMadeBetween(user.getUserId(), startOfDay, startOfDay.plusDays(1)))
                .thenReturn(3L);

        assertThatThrownBy(() -> reservationService.createReservation(meetingRequest()))
                .isInstanceOf(ConflictException.class)
                .hasMessage("You've reached today's limit of 3 reservation requests. Try again tomorrow.");
        verify(userRepository).findByIdForUpdate(user.getUserId());
        verify(reservationRepository, never()).save(any(Reservation.class));
        verify(roomRepository, never()).findByIdForUpdate(any());
    }

    @Test
    @DisplayName("A request overlapping the user's own active booking in another room is refused")
    void createReservationRefusesOwnOverlap() {
        Room otherRoom = new Room(11L, room.getFloor(), "122", "Room 122", "CLASSROOM", "Room", "room_122");
        Reservation existing = new Reservation(31L, user, otherRoom, LocalDate.of(2026, 8, 24),
                LocalTime.of(9, 30), LocalTime.of(11, 0), "Study", ReservationStatus.APPROVED,
                null, null, null);
        when(currentUserService.getCurrentUser()).thenReturn(user);
        when(userRepository.findByIdForUpdate(user.getUserId())).thenReturn(Optional.of(user));
        when(roomRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(room));
        when(reservationRepository.findOwnActiveOverlapping(
                user.getUserId(), LocalDate.of(2026, 8, 24), LocalTime.of(9, 0), LocalTime.of(10, 0)))
                .thenReturn(List.of(existing));

        assertThatThrownBy(() -> reservationService.createReservation(meetingRequest()))
                .isInstanceOf(ConflictException.class)
                .hasMessage("You already have a reservation for Room 122 on Aug 24, 09:30-11:00. "
                        + "Cancel it or pick a different time.");
        verify(reservationRepository, never()).save(any(Reservation.class));
    }

    @Test
    @DisplayName("Admins are not held to the daily limit or the overlap rule")
    void adminSkipsLimitAndOverlap() {
        when(currentUserService.getCurrentUser()).thenReturn(admin);
        when(roomRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(room));
        when(reservationRepository.save(any(Reservation.class))).thenReturn(reservation);
        when(reservationRepository.findByIdWithDetails(30L)).thenReturn(Optional.of(reservation));

        reservationService.createReservation(meetingRequest());

        verify(reservationRepository, never()).countRequestsMadeBetween(any(), any(), any());
        verify(reservationRepository, never()).findOwnActiveOverlapping(any(), any(), any(), any());
        verify(userRepository, never()).findByIdForUpdate(any());
    }

    @Test
    @DisplayName("Quota shows requests left today; admins have no limit")
    void quotaReportsRemainingRequests() {
        when(currentUserService.getCurrentUser()).thenReturn(user, admin);
        when(reservationRepository.countRequestsMadeBetween(any(), any(), any())).thenReturn(1L, 7L);

        assertThat(reservationService.getCurrentUserQuota()).isEqualTo(new ReservationQuotaResponse(3, 1, 2));
        assertThat(reservationService.getCurrentUserQuota()).isEqualTo(new ReservationQuotaResponse(null, 7, null));
    }

    @Test
    @DisplayName("Creates pending reservation with room lock")
    void createReservationUsesRoomLock() {
        ReservationCreateRequest request = new ReservationCreateRequest(
                10L,
                LocalDate.of(2026, 8, 24),
                LocalTime.of(9, 0),
                LocalTime.of(10, 0),
                " Meeting "
        );
        when(currentUserService.getCurrentUser()).thenReturn(user);
        when(userRepository.findByIdForUpdate(user.getUserId())).thenReturn(Optional.of(user));
        when(roomRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(room));
        when(reservationRepository.save(any(Reservation.class))).thenReturn(reservation);
        when(reservationRepository.findByIdWithDetails(30L)).thenReturn(Optional.of(reservation));

        ReservationResponse response = reservationService.createReservation(request);

        assertThat(response.status()).isEqualTo(ReservationStatus.PENDING);
        verify(roomRepository).findByIdForUpdate(10L);
        verify(availabilityService).assertAvailableForReservation(
                10L,
                LocalDate.of(2026, 8, 24),
                LocalTime.of(9, 0),
                LocalTime.of(10, 0),
                null
        );
    }

    @Test
    @DisplayName("Create reservation rejects the same scheduled slot that availability rejects")
    void createReservationRejectsUnavailableScheduledSlot() {
        ReservationCreateRequest request = new ReservationCreateRequest(
                10L,
                LocalDate.of(2026, 9, 7),
                LocalTime.of(8, 30),
                LocalTime.of(9, 30),
                " Meeting "
        );
        when(currentUserService.getCurrentUser()).thenReturn(user);
        when(userRepository.findByIdForUpdate(user.getUserId())).thenReturn(Optional.of(user));
        when(roomRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(room));
        org.mockito.Mockito.doThrow(new ConflictException("Room is occupied by an official schedule during the requested time."))
                .when(availabilityService)
                .assertAvailableForReservation(
                        10L,
                        LocalDate.of(2026, 9, 7),
                        LocalTime.of(8, 30),
                        LocalTime.of(9, 30),
                        null
                );

        assertThatThrownBy(() -> reservationService.createReservation(request))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("official schedule");
    }

    @Test
    @DisplayName("Approves pending reservation with room lock and approver retained")
    void approveReservation() {
        when(currentUserService.getCurrentUser()).thenReturn(admin);
        when(reservationRepository.findByIdWithDetails(30L)).thenReturn(Optional.of(reservation));
        when(roomRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(room));

        ReservationResponse response = reservationService.approveReservation(30L);

        assertThat(response.status()).isEqualTo(ReservationStatus.APPROVED);
        assertThat(response.approvedByUserId()).isEqualTo(admin.getUserId());
        verify(roomRepository).findByIdForUpdate(10L);
    }

    @Test
    @DisplayName("Rejects invalid approve transition")
    void rejectInvalidApproveTransition() {
        reservation.cancel();
        when(currentUserService.getCurrentUser()).thenReturn(admin);
        when(reservationRepository.findByIdWithDetails(30L)).thenReturn(Optional.of(reservation));

        assertThatThrownBy(() -> reservationService.approveReservation(30L))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("Only pending reservations can be approved");
    }

    @Test
    @DisplayName("Cancelling approved reservation keeps approvedBy history")
    void cancelApprovedKeepsApprover() {
        reservation.approve(admin);
        when(currentUserService.getCurrentUser()).thenReturn(user);
        when(reservationRepository.findByIdWithDetails(30L)).thenReturn(Optional.of(reservation));
        when(roomRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(room));

        ReservationResponse response = reservationService.cancelReservation(30L);

        assertThat(response.status()).isEqualTo(ReservationStatus.CANCELLED);
        assertThat(response.approvedByUserId()).isEqualTo(admin.getUserId());
    }

    @Test
    @DisplayName("Rejects access to another user's reservation")
    void rejectsOtherUserAccess() {
        User other = new User(UUID.randomUUID(), "other@example.com", "Other", null, LocalDateTime.now(), LocalDateTime.now(), Set.of());
        when(currentUserService.getCurrentUser()).thenReturn(other);
        when(reservationRepository.findByIdWithDetails(30L)).thenReturn(Optional.of(reservation));

        assertThatThrownBy(() -> reservationService.getReservationByIdForCurrentUser(30L))
                .isInstanceOf(AccessDeniedException.class);
    }
}
