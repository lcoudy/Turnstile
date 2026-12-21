package com.turnstile.backend.domain.payment.service;

import com.turnstile.backend.domain.concert.repository.SeatRepository;
import com.turnstile.backend.domain.payment.dto.PaymentRequest;
import com.turnstile.backend.domain.payment.dto.PaymentResponse;
import com.turnstile.backend.domain.payment.entity.Payment;
import com.turnstile.backend.domain.payment.entity.PaymentStatus;
import com.turnstile.backend.domain.payment.repository.PaymentRepository;
import com.turnstile.backend.domain.queue.event.UserTicketingCompletedEvent;
import com.turnstile.backend.domain.reservation.dto.ReservationPaymentDetailDto;
import com.turnstile.backend.domain.reservation.repository.ReservationRepository;
import com.turnstile.backend.domain.user.repository.UserRepository;
import com.turnstile.backend.domain.user.service.UserService;
import com.turnstile.backend.global.config.MybatisPlusConfig;
import com.turnstile.backend.global.event.SeatCacheEvictEvent;
import com.turnstile.backend.global.exception.ErrorCode;
import com.turnstile.backend.global.exception.TurnstileException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentService {

    private final UserService userService;
    private final UserRepository userRepository;
    private final ReservationRepository reservationRepository;
    private final SeatRepository seatRepository;
    private final PaymentRepository paymentRepository;
    private final ApplicationEventPublisher eventPublisher;

    @Transactional
    public PaymentResponse processPayment(Long userId, PaymentRequest request) {
        userRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> new TurnstileException(ErrorCode.USER_NOT_FOUND));

        List<ReservationPaymentDetailDto> reservations =
                reservationRepository.findPaymentDetailsByGroupId(request.groupId());
        if (reservations.isEmpty()) {
            throw new TurnstileException(ErrorCode.RESERVATION_NOT_FOUND, "请求预约组 ID: " + request.groupId());
        }

        boolean ownedByRequester = reservations.stream()
                .allMatch(reservation -> userId.equals(reservation.userId()));
        if (!ownedByRequester) {
            Long reservationOwnerId = reservations.getFirst().userId();
            log.warn("[Payment] Ownership Validation | Fail - Unauthorized access (requestUserId: {}, ownerUserId: {})",
                    userId, reservationOwnerId);
            throw new TurnstileException(ErrorCode.FORBIDDEN_USER, "请求用户 ID: " + userId);
        }

        boolean sameConcert = reservations.stream()
                .allMatch(reservation -> request.concertId().equals(reservation.concertId()));
        if (!sameConcert) {
            Long actualConcertId = reservations.getFirst().concertId();
            log.warn("[Payment] Validate Concert | Fail (reason: concert mismatch, requestedConcertId: {}, actualConcertId: {})",
                    request.concertId(), actualConcertId);
            throw new TurnstileException(ErrorCode.INVALID_INPUT_VALUE, "待支付的演唱会信息不匹配。");
        }

        long totalAmount = reservations.stream().mapToLong(ReservationPaymentDetailDto::price).sum();
        if (totalAmount != request.amount()) {
            throw new TurnstileException(
                    ErrorCode.PAYMENT_AMOUNT_MISMATCH,
                    "实际金额: " + totalAmount + ", 请求金额: " + request.amount()
            );
        }
        log.info("[Payment] Validation | Success - Amount Match (groupId: {}, totalAmount: {})",
                request.groupId(), totalAmount);

        int updatedReservationCount = reservationRepository.confirmReservations(request.groupId());
        if (updatedReservationCount == 0) {
            log.warn("[Payment] Validation | Fail - Already Paid or Expired (groupId: {})", request.groupId());
            throw new TurnstileException(ErrorCode.ALREADY_PAID, "请求预约组 ID: " + request.groupId());
        }

        if (updatedReservationCount != reservations.size()) {
            log.warn("[Payment] Validation | Fail - Partial confirmation conflict (groupId: {}, expected: {}, updated: {})",
                    request.groupId(), reservations.size(), updatedReservationCount);
            throw new TurnstileException(ErrorCode.CONCURRENCY_CONFLICT, "未能确认整个预约组。");
        }

        LocalDateTime now = MybatisPlusConfig.nowMicros();

        boolean hasUnavailableSchedule = reservations.stream()
                .anyMatch(reservation -> !reservation.isScheduleReservable(now));
        if (hasUnavailableSchedule) {
            throw new TurnstileException(ErrorCode.TICKETING_CLOSED);
        }

        Long remainingBalance = userService.deductBalance(userId, totalAmount);

        List<Long> seatIds = reservations.stream()
                .map(ReservationPaymentDetailDto::seatId)
                .distinct()
                .toList();
        if (seatIds.size() != reservations.size()) {
            throw new TurnstileException(ErrorCode.CONCURRENCY_CONFLICT, "包含重复座位的异常预约组。");
        }

        int confirmedSeatCount = seatRepository.confirmSeats(seatIds, userId, MybatisPlusConfig.nowMicros());
        if (confirmedSeatCount != seatIds.size()) {
            log.warn("[Payment] Confirm Seats | Fail - Invalid or expired seat hold (userId: {}, groupId: {}, expected: {}, confirmed: {})",
                    userId, request.groupId(), seatIds.size(), confirmedSeatCount);
            throw new TurnstileException(ErrorCode.INVALID_SEAT_HOLD);
        }

        Payment payment = paymentRepository.save(Payment.builder()
                .groupId(request.groupId())
                .amount(totalAmount)
                .status(PaymentStatus.PAID)
                .paidAt(MybatisPlusConfig.nowMicros())
                .build());

        Long scheduleId = reservations.getFirst().scheduleId();
        eventPublisher.publishEvent(new SeatCacheEvictEvent(scheduleId));
        eventPublisher.publishEvent(new UserTicketingCompletedEvent(request.concertId(), userId));

        log.info("[Payment] Process Payment | Success (userId: {}, paymentId: {}, amount: {})",
                userId, payment.getId(), totalAmount);

        return new PaymentResponse(
                payment.getId(),
                payment.getStatus().name(),
                payment.getPaidAt(),
                remainingBalance
        );
    }
}
