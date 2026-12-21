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
    @DisplayName("已有待支付(PENDING)预约的用户再次尝试预约时，应抛出 ALREADY_HAS_PENDING_RESERVATION 异常")
    void should_throw_exception_when_user_already_has_pending_reservation() {
        Long userId = 1L;
        ReservationRequest request = new ReservationRequest(100L, List.of(10L));

        given(reservationRepository.existsByUserIdAndConcertIdAndStatus(userId, request.concertId(), ReservationStatus.PENDING)).willReturn(true);

        TurnstileException exception = assertThrows(TurnstileException.class, () -> reservationService.reserveSeats(userId, request));
        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.ALREADY_HAS_PENDING_RESERVATION);
    }

    @Test
    @DisplayName("未通过队列（未鉴权）的用户尝试预约时，应抛出 QUEUE_NOT_ACTIVE 异常")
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
    @DisplayName("请求超过每人可购座位数上限（4 个）时，应抛出 INVALID_INPUT_VALUE 异常")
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
    @DisplayName("请求座位列表为空时，应抛出 INVALID_INPUT_VALUE 异常")
    void should_throw_exception_when_seat_ids_are_empty() {
        Long userId = 1L;
        Long concertId = 100L;
        ReservationRequest request = new ReservationRequest(concertId, Collections.emptyList());

        given(reservationRepository.existsByUserIdAndConcertIdAndStatus(userId, request.concertId(), ReservationStatus.PENDING)).willReturn(false);
        given(queueRedisRepository.isActiveUser(String.valueOf(concertId), String.valueOf(userId))).willReturn(true);

        TurnstileException exception = assertThrows(TurnstileException.class, () -> reservationService.reserveSeats(userId, request));
        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
        assertThat(exception.getMessage()).contains("至少选择 1 个");
    }

    @Test
    @DisplayName("请求座位列表为 null 时，应抛出 INVALID_INPUT_VALUE 异常")
    void should_throw_exception_when_seat_ids_are_null() {
        Long userId = 1L;
        Long concertId = 100L;
        ReservationRequest request = new ReservationRequest(concertId, null);

        given(reservationRepository.existsByUserIdAndConcertIdAndStatus(userId, request.concertId(), ReservationStatus.PENDING)).willReturn(false);
        given(queueRedisRepository.isActiveUser(String.valueOf(concertId), String.valueOf(userId))).willReturn(true);

        TurnstileException exception = assertThrows(TurnstileException.class, () -> reservationService.reserveSeats(userId, request));
        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
        assertThat(exception.getMessage()).contains("至少选择 1 个");
    }

    @Test
    @DisplayName("请求的座位 ID 列表中包含不存在的座位时，应抛出 INVALID_INPUT_VALUE 异常")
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
    @DisplayName("请求的座位分属不同场次(Schedule)时，应拒绝购票")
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
    @DisplayName("请求的演唱会 ID 与座位实际所属的演唱会 ID 不一致时，应拒绝购票")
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
