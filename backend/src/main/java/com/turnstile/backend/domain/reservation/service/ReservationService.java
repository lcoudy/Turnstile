package com.turnstile.backend.domain.reservation.service;

import com.turnstile.backend.domain.auth.provider.JwtProvider;
import com.turnstile.backend.domain.concert.dto.SeatBookingDetailDto;
import com.turnstile.backend.domain.concert.repository.SeatRepository;
import com.turnstile.backend.domain.queue.repository.QueueRedisRepository;
import com.turnstile.backend.domain.reservation.dto.MyReservationResponse;
import com.turnstile.backend.domain.reservation.dto.ReservationRequest;
import com.turnstile.backend.domain.reservation.dto.ReservationResponse;
import com.turnstile.backend.domain.reservation.entity.Reservation;
import com.turnstile.backend.domain.reservation.entity.ReservationStatus;
import com.turnstile.backend.domain.reservation.repository.ReservationRepository;
import com.turnstile.backend.domain.user.repository.UserRepository;
import com.turnstile.backend.global.config.MybatisPlusConfig;
import com.turnstile.backend.global.event.SeatCacheEvictEvent;
import com.turnstile.backend.global.exception.ErrorCode;
import com.turnstile.backend.global.exception.TurnstileException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class ReservationService {

    private static final ZoneId SEOUL_ZONE = ZoneId.of("Asia/Seoul");

    private final QueueRedisRepository queueRedisRepository;
    private final SeatRepository seatRepository;
    private final ReservationRepository reservationRepository;
    private final UserRepository userRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final JwtProvider jwtProvider;

    @Value("${reservation.policy.max-seats-per-user:4}")
    private int maxSeatsPerUser;

    @Value("${reservation.policy.hold-time-seconds:330}")
    private long holdTimeSeconds;

    @Value("${reservation.policy.payment-ttl-seconds:330}")
    private long paymentExpirySeconds;

    @Transactional
    public ReservationResponse reserveSeats(Long userId, ReservationRequest request) {
        userRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> new TurnstileException(ErrorCode.USER_NOT_FOUND));

        if (reservationRepository.existsByUserIdAndConcertIdAndStatus(
                userId,
                request.concertId(),
                ReservationStatus.PENDING
        )) {
            log.warn("[Reservation] Reserve Seats | Fail - Already has pending reservation (userId: {}, concertId: {})",
                    userId, request.concertId());
            throw new TurnstileException(
                    ErrorCode.ALREADY_HAS_PENDING_RESERVATION,
                    "해당 콘서트에 결제 대기 중인 내역을 먼저 결제하거나 취소해주세요."
            );
        }

        String concertIdStr = String.valueOf(request.concertId());
        String userIdStr = String.valueOf(userId);

        if (!queueRedisRepository.isActiveUser(concertIdStr, userIdStr)) {
            throw new TurnstileException(
                    ErrorCode.QUEUE_NOT_ACTIVE,
                    "예매 권한이 없거나 만료되었습니다. (userId: " + userId + ")"
            );
        }

        if (request.seatIds() == null || request.seatIds().isEmpty()) {
            log.warn("[Reservation] Reserve Seats | Fail - Empty seat list (userId: {}, concertId: {})",
                    userId, request.concertId());
            throw new TurnstileException(ErrorCode.INVALID_INPUT_VALUE, "최소 1개 이상의 좌석을 선택해야 합니다.");
        }

        if (request.seatIds().size() > maxSeatsPerUser) {
            throw new TurnstileException(
                    ErrorCode.INVALID_INPUT_VALUE,
                    "최대 " + maxSeatsPerUser + "석까지만 예매 가능합니다. (요청 좌석 수: " + request.seatIds().size() + ")"
            );
        }

        List<Long> distinctSeatIds = request.seatIds().stream().distinct().toList();
        List<Long> sortedSeatIds = new ArrayList<>(distinctSeatIds);
        Collections.sort(sortedSeatIds);

        List<SeatBookingDetailDto> seats = seatRepository.findBookingDetailsByIds(sortedSeatIds);

        if (seats.size() != distinctSeatIds.size()) {
            log.warn("[Reservation] Validate Seats | Fail (reason: seat not found, requestedCount: {}, foundCount: {})",
                    distinctSeatIds.size(), seats.size());
            throw new TurnstileException(ErrorCode.INVALID_INPUT_VALUE, "존재하지 않거나 유효하지 않은 좌석이 포함되어 있습니다.");
        }

        for (SeatBookingDetailDto seat : seats) {
            if (!request.concertId().equals(seat.concertId())) {
                log.warn("[Reservation] Validate Seats | Fail (reason: concert mismatch, requestedConcertId: {}, actualConcertId: {})",
                        request.concertId(), seat.concertId());
                throw new TurnstileException(ErrorCode.INVALID_INPUT_VALUE, "요청한 콘서트의 좌석이 아닙니다.");
            }
        }

        long uniqueScheduleCount = seats.stream()
                .map(SeatBookingDetailDto::scheduleId)
                .distinct()
                .count();

        if (uniqueScheduleCount > 1) {
            log.warn("[Reservation] Validate Seats | Fail (reason: cross schedule booking, uniqueScheduleCount: {})",
                    uniqueScheduleCount);
            throw new TurnstileException(ErrorCode.INVALID_INPUT_VALUE, "서로 다른 회차의 좌석을 섞어서 예매할 수 없습니다.");
        }

        LocalDateTime now = MybatisPlusConfig.nowMicros();
        SeatBookingDetailDto firstSeat = seats.getFirst();

        if (now.isBefore(firstSeat.ticketingStartAt())) {
            throw new TurnstileException(ErrorCode.TICKETING_NOT_OPEN);
        }

        if (!firstSeat.isReservable(now)) {
            throw new TurnstileException(ErrorCode.TICKETING_CLOSED);
        }

        LocalDateTime expiresAt = now.plusSeconds(holdTimeSeconds);

        int updatedRowCount = seatRepository.holdSeatsConditionally(sortedSeatIds, userId, expiresAt);
        if (updatedRowCount != sortedSeatIds.size()) {
            log.warn("[Reservation] Reserve Seats | Fail - CAS Mismatch (userId: {}, requested: {}, updated: {})",
                    userId, sortedSeatIds.size(), updatedRowCount);
            throw new TurnstileException(ErrorCode.SEAT_ALREADY_HELD);
        }

        String groupId = UUID.randomUUID().toString();

        List<Reservation> reservations = seats.stream()
                .map(seat -> Reservation.builder()
                        .groupId(groupId)
                        .userId(userId)
                        .seatId(seat.seatId())
                        .status(ReservationStatus.PENDING)
                        .price(seat.price())
                        .reservedAt(now)
                        .build())
                .toList();

        reservationRepository.saveAll(reservations);

        Long scheduleId = firstSeat.scheduleId();
        eventPublisher.publishEvent(new SeatCacheEvictEvent(scheduleId));

        LocalDateTime configuredPaymentExpiry = now.plusSeconds(paymentExpirySeconds);
        LocalDateTime paymentExpiresAt = expiresAt.isBefore(configuredPaymentExpiry)
                ? expiresAt
                : configuredPaymentExpiry;

        Date paymentExpiryDate = Date.from(paymentExpiresAt.atZone(SEOUL_ZONE).toInstant());
        String paymentToken = jwtProvider.generatePaymentToken(userId, groupId, paymentExpiryDate);

        log.info("[Reservation] Reserve Seats | Success (userId: {}, groupId: {}, seatCount: {})",
                userId, groupId, sortedSeatIds.size());

        return new ReservationResponse(
                groupId,
                ReservationStatus.PENDING.name(),
                expiresAt,
                paymentToken
        );
    }

    @Transactional(readOnly = true)
    public List<MyReservationResponse> getMyReservations(Long userId) {
        List<MyReservationResponse> responses = reservationRepository.findMyReservationsByUserId(userId);
        log.info("[Reservation] Get My Reservations | Success (userId: {}, count: {})", userId, responses.size());
        return responses;
    }
}
