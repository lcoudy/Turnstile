package com.turnstile.backend.domain.reservation;

import com.turnstile.backend.domain.concert.dto.SeatBookingDetailDto;
import com.turnstile.backend.domain.concert.entity.SeatStatus;
import com.turnstile.backend.domain.concert.repository.SeatRepository;
import com.turnstile.backend.domain.queue.repository.QueueRedisRepository;
import com.turnstile.backend.domain.reservation.dto.ReservationRequest;
import com.turnstile.backend.domain.reservation.entity.ReservationStatus;
import com.turnstile.backend.domain.reservation.repository.ReservationRepository;
import com.turnstile.backend.domain.reservation.service.ReservationService;
import com.turnstile.backend.domain.user.entity.User;
import com.turnstile.backend.domain.user.repository.UserRepository;
import com.turnstile.backend.global.exception.ErrorCode;
import com.turnstile.backend.global.exception.TurnstileException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.BDDMockito.given;

@ExtendWith(MockitoExtension.class)
class ReservationServiceTest {

    @InjectMocks private ReservationService reservationService;

    @Mock private ReservationRepository reservationRepository;
    @Mock private QueueRedisRepository queueRedisRepository;
    @Mock private UserRepository userRepository;
    @Mock private SeatRepository seatRepository;
    @Mock private ApplicationEventPublisher eventPublisher;

    @BeforeEach
    void setUp() {
        given(userRepository.findByIdForUpdate(1L)).willReturn(Optional.of(User.builder().id(1L).build()));

        ReflectionTestUtils.setField(reservationService, "maxSeatsPerUser", 4);
        ReflectionTestUtils.setField(reservationService, "holdTimeSeconds", 300L);
        ReflectionTestUtils.setField(reservationService, "paymentExpirySeconds", 330L);
    }

    private SeatBookingDetailDto seatDetail(Long seatId, Long scheduleId, Long concertId) {
        return new SeatBookingDetailDto(
                seatId,
                scheduleId,
                concertId,
                1,
                150000L,
                SeatStatus.AVAILABLE,
                LocalDateTime.now().minusDays(1),
                LocalDateTime.now().plusDays(1)
        );
    }

    @Test
    @DisplayName("이미 결제 대기(PENDING) 중인 예약이 있는 유저가 예약 시도 시 ALREADY_HAS_PENDING_RESERVATION 예외가 발생해야 한다")
    void should_throw_exception_when_user_already_has_pending_reservation() {
        Long userId = 1L;
        ReservationRequest request = new ReservationRequest(100L, List.of(10L));

        given(reservationRepository.existsByUserIdAndConcertIdAndStatus(userId, request.concertId(), ReservationStatus.PENDING)).willReturn(true);

        TurnstileException exception = assertThrows(TurnstileException.class, () -> reservationService.reserveSeats(userId, request));
        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.ALREADY_HAS_PENDING_RESERVATION);
    }

    @Test
    @DisplayName("대기열을 통과하지 않은(인가되지 않은) 유저가 예약 시도 시 QUEUE_NOT_ACTIVE 예외가 발생해야 한다")
    void should_throw_exception_when_user_is_not_active_in_queue() {
        Long userId = 1L;
        Long concertId = 100L;
        ReservationRequest request = new ReservationRequest(concertId, List.of(10L, 11L));

        given(reservationRepository.existsByUserIdAndConcertIdAndStatus(userId, request.concertId(), ReservationStatus.PENDING)).willReturn(false);
        given(queueRedisRepository.isActiveUser(String.valueOf(concertId), String.valueOf(userId))).willReturn(false);

        TurnstileException exception = assertThrows(TurnstileException.class, () -> reservationService.reserveSeats(userId, request));
        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.QUEUE_NOT_ACTIVE);
    }

    @Test
    @DisplayName("1인당 예매 가능 좌석 수(4개)를 초과하여 요청 시 INVALID_INPUT_VALUE 예외가 발생해야 한다")
    void should_throw_exception_when_exceeding_max_seat_limit() {
        Long userId = 1L;
        Long concertId = 100L;
        ReservationRequest request = new ReservationRequest(concertId, List.of(1L, 2L, 3L, 4L, 5L));

        given(reservationRepository.existsByUserIdAndConcertIdAndStatus(userId, request.concertId(), ReservationStatus.PENDING)).willReturn(false);
        given(queueRedisRepository.isActiveUser(String.valueOf(concertId), String.valueOf(userId))).willReturn(true);

        TurnstileException exception = assertThrows(TurnstileException.class, () -> reservationService.reserveSeats(userId, request));
        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
    }

    @Test
    @DisplayName("요청 좌석 리스트가 비어있을 경우 INVALID_INPUT_VALUE 예외가 발생해야 한다")
    void should_throw_exception_when_seat_ids_are_empty() {
        Long userId = 1L;
        Long concertId = 100L;
        ReservationRequest request = new ReservationRequest(concertId, Collections.emptyList());

        given(reservationRepository.existsByUserIdAndConcertIdAndStatus(userId, request.concertId(), ReservationStatus.PENDING)).willReturn(false);
        given(queueRedisRepository.isActiveUser(String.valueOf(concertId), String.valueOf(userId))).willReturn(true);

        TurnstileException exception = assertThrows(TurnstileException.class, () -> reservationService.reserveSeats(userId, request));
        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
        assertThat(exception.getMessage()).contains("최소 1개");
    }

    @Test
    @DisplayName("요청 좌석 리스트가 null일 경우 INVALID_INPUT_VALUE 예외가 발생해야 한다")
    void should_throw_exception_when_seat_ids_are_null() {
        Long userId = 1L;
        Long concertId = 100L;
        ReservationRequest request = new ReservationRequest(concertId, null);

        given(reservationRepository.existsByUserIdAndConcertIdAndStatus(userId, request.concertId(), ReservationStatus.PENDING)).willReturn(false);
        given(queueRedisRepository.isActiveUser(String.valueOf(concertId), String.valueOf(userId))).willReturn(true);

        TurnstileException exception = assertThrows(TurnstileException.class, () -> reservationService.reserveSeats(userId, request));
        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
        assertThat(exception.getMessage()).contains("최소 1개");
    }

    @Test
    @DisplayName("요청한 좌석 ID 목록 중 존재하지 않는 좌석이 포함되어 있으면 INVALID_INPUT_VALUE 예외가 발생해야 한다")
    void should_throw_exception_when_requesting_non_existent_seat() {
        Long userId = 1L;
        Long concertId = 100L;
        List<Long> requestedSeats = List.of(10L, 999L);
        ReservationRequest request = new ReservationRequest(concertId, requestedSeats);

        given(reservationRepository.existsByUserIdAndConcertIdAndStatus(userId, concertId, ReservationStatus.PENDING)).willReturn(false);
        given(queueRedisRepository.isActiveUser(String.valueOf(concertId), String.valueOf(userId))).willReturn(true);
        given(seatRepository.findBookingDetailsByIds(requestedSeats)).willReturn(List.of(seatDetail(10L, 1L, concertId)));

        TurnstileException exception = assertThrows(TurnstileException.class, () -> reservationService.reserveSeats(userId, request));
        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
    }

    @Test
    @DisplayName("요청한 좌석들이 서로 다른 회차(Schedule)에 속해 있을 경우 예매가 거부되어야 한다")
    void should_throw_exception_when_seats_belong_to_different_schedules() {
        Long userId = 1L;
        Long concertId = 100L;
        List<Long> requestedSeats = List.of(10L, 11L);
        ReservationRequest request = new ReservationRequest(concertId, requestedSeats);

        given(reservationRepository.existsByUserIdAndConcertIdAndStatus(userId, concertId, ReservationStatus.PENDING)).willReturn(false);
        given(queueRedisRepository.isActiveUser(String.valueOf(concertId), String.valueOf(userId))).willReturn(true);
        given(seatRepository.findBookingDetailsByIds(requestedSeats))
                .willReturn(List.of(seatDetail(10L, 1L, concertId), seatDetail(11L, 2L, concertId)));

        TurnstileException exception = assertThrows(TurnstileException.class, () -> reservationService.reserveSeats(userId, request));
        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
    }

    @Test
    @DisplayName("요청한 콘서트 ID와 실제 좌석이 속한 콘서트 ID가 일치하지 않으면 예매가 거부되어야 한다")
    void should_throw_exception_when_concert_id_mismatches() {
        Long userId = 1L;
        Long requestedConcertId = 100L;
        Long actualConcertId = 200L;
        List<Long> requestedSeats = List.of(10L);
        ReservationRequest request = new ReservationRequest(requestedConcertId, requestedSeats);

        given(reservationRepository.existsByUserIdAndConcertIdAndStatus(userId, requestedConcertId, ReservationStatus.PENDING)).willReturn(false);
        given(queueRedisRepository.isActiveUser(String.valueOf(requestedConcertId), String.valueOf(userId))).willReturn(true);
        given(seatRepository.findBookingDetailsByIds(requestedSeats))
                .willReturn(List.of(seatDetail(10L, 1L, actualConcertId)));

        TurnstileException exception = assertThrows(TurnstileException.class, () -> reservationService.reserveSeats(userId, request));
        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
    }
}
