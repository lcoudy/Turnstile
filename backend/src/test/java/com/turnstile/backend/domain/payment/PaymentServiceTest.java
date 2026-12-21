package com.turnstile.backend.domain.payment;

import com.turnstile.backend.domain.concert.repository.SeatRepository;
import com.turnstile.backend.domain.payment.dto.PaymentRequest;
import com.turnstile.backend.domain.payment.dto.PaymentResponse;
import com.turnstile.backend.domain.payment.entity.Payment;
import com.turnstile.backend.domain.payment.entity.PaymentStatus;
import com.turnstile.backend.domain.payment.repository.PaymentRepository;
import com.turnstile.backend.domain.payment.service.PaymentService;
import com.turnstile.backend.domain.reservation.dto.ReservationPaymentDetailDto;
import com.turnstile.backend.domain.reservation.entity.ReservationStatus;
import com.turnstile.backend.domain.reservation.repository.ReservationRepository;
import com.turnstile.backend.domain.user.entity.User;
import com.turnstile.backend.domain.user.repository.UserRepository;
import com.turnstile.backend.domain.user.service.UserService;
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

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;

@ExtendWith(MockitoExtension.class)
class PaymentServiceTest {

    @InjectMocks private PaymentService paymentService;

    @Mock private UserService userService;
    @Mock private ReservationRepository reservationRepository;
    @Mock private SeatRepository seatRepository;
    @Mock private UserRepository userRepository;
    @Mock private PaymentRepository paymentRepository;
    @Mock private ApplicationEventPublisher eventPublisher;

    @BeforeEach
    void setUpUserLock() {
        given(userRepository.findByIdForUpdate(1L))
                .willReturn(Optional.of(User.builder().id(1L).build()));
    }

    private ReservationPaymentDetailDto detail(String groupId, Long ownerId, Long concertId, Long price) {
        LocalDateTime now = LocalDateTime.now(ZoneId.of("Asia/Seoul"));
        return new ReservationPaymentDetailDto(
                1L,
                groupId,
                ownerId,
                101L,
                10L,
                concertId,
                ReservationStatus.PENDING,
                price,
                now.minusDays(1),
                now.plusDays(1)
        );
    }

    @Test
    @DisplayName("支付成功时应通过所有校验并返回 PAID 状态与余额")
    void should_return_success_response_when_all_validations_pass() {
        String groupId = "success-group";
        given(reservationRepository.findPaymentDetailsByGroupId(groupId))
                .willReturn(List.of(detail(groupId, 1L, 100L, 150000L)));
        given(reservationRepository.confirmReservations(groupId)).willReturn(1);
        given(userService.deductBalance(1L, 150000L)).willReturn(50000L);
        given(seatRepository.confirmSeats(any(), any(), any())).willReturn(1);

        Payment mockPayment = Payment.builder().id(1L).status(PaymentStatus.PAID).paidAt(LocalDateTime.now()).build();
        given(paymentRepository.save(any(Payment.class))).willReturn(mockPayment);

        PaymentRequest request = new PaymentRequest(groupId, 150000L, 100L);

        PaymentResponse response = paymentService.processPayment(1L, request);

        assertThat(response.status()).isEqualTo("PAID");
        assertThat(response.balance()).isEqualTo(50000L);
    }

    @Test
    @DisplayName("支付请求用户与预约所有者不一致时应抛出 FORBIDDEN_USER 异常")
    void should_throw_exception_when_payment_user_does_not_match_reservation_owner() {
        String groupId = "test-group";
        given(reservationRepository.findPaymentDetailsByGroupId(groupId))
                .willReturn(List.of(detail(groupId, 2L, 100L, 150000L)));

        PaymentRequest request = new PaymentRequest(groupId, 150000L, 100L);

        TurnstileException exception = assertThrows(TurnstileException.class,
                () -> paymentService.processPayment(1L, request));

        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN_USER);
    }

    @Test
    @DisplayName("预约记录的演唱会 ID 与支付请求的演唱会 ID 不一致时应抛出 INVALID_INPUT_VALUE 异常")
    void should_throw_exception_when_concert_id_mismatches() {
        String groupId = "test-group";
        given(reservationRepository.findPaymentDetailsByGroupId(groupId))
                .willReturn(List.of(detail(groupId, 1L, 200L, 150000L)));

        PaymentRequest request = new PaymentRequest(groupId, 150000L, 100L);

        TurnstileException exception = assertThrows(TurnstileException.class,
                () -> paymentService.processPayment(1L, request));

        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
    }

    @Test
    @DisplayName("请求金额与实际预约总金额不一致时应抛出 PAYMENT_AMOUNT_MISMATCH 异常")
    void should_throw_exception_when_amount_mismatches() {
        String groupId = "test-group";
        given(reservationRepository.findPaymentDetailsByGroupId(groupId))
                .willReturn(List.of(detail(groupId, 1L, 100L, 150000L)));

        PaymentRequest request = new PaymentRequest(groupId, 100000L, 100L);

        TurnstileException exception = assertThrows(TurnstileException.class,
                () -> paymentService.processPayment(1L, request));
        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.PAYMENT_AMOUNT_MISMATCH);
    }

    @Test
    @DisplayName("尝试支付已处于 PAID 或 EXPIRED 状态的预约时应抛出 ALREADY_PAID 异常")
    void should_throw_exception_when_reservation_is_already_paid_or_expired() {
        String groupId = "test-group";
        given(reservationRepository.findPaymentDetailsByGroupId(groupId))
                .willReturn(List.of(detail(groupId, 1L, 100L, 150000L)));
        given(reservationRepository.confirmReservations(groupId)).willReturn(0);

        PaymentRequest request = new PaymentRequest(groupId, 150000L, 100L);

        TurnstileException exception = assertThrows(TurnstileException.class,
                () -> paymentService.processPayment(1L, request));

        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.ALREADY_PAID);
    }
}
