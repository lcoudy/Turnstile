package com.turnstile.backend.domain.payment;

import com.turnstile.backend.domain.concert.entity.*;
import com.turnstile.backend.domain.concert.repository.*;
import com.turnstile.backend.domain.payment.dto.PaymentRequest;
import com.turnstile.backend.domain.payment.dto.PaymentResponse;
import com.turnstile.backend.domain.reservation.dto.ReservationResponse;
import com.turnstile.backend.domain.reservation.entity.ReservationStatus;
import com.turnstile.backend.global.exception.ErrorCode;
import com.turnstile.backend.global.exception.TurnstileException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import static org.mockito.Mockito.*;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import com.turnstile.backend.support.ReservationPaymentTestSupport;

/**
 * 在真实数据库环境中验证支付完成后余额、座位及预约状态是否原子性变更的集成测试。
 */
class PaymentIntegrationTest extends ReservationPaymentTestSupport {

    @Test
    @DisplayName("并发支付防护：同一预约组同时收到 10 次支付请求时，也仅批准 1 次且余额仅扣减 1 次")
    void should_prevent_double_payment_and_deduct_only_once() throws Exception {
        // given: 准备临时锁定 4 个座位后的支付请求
        ReservationResponse reserved = reserve(userA, seatIds);
        PaymentRequest request = paymentRequest(reserved.groupId(), 4000L);

        // when: 10 个线程同时尝试发起相同的支付请求
        List<Object> results = com.turnstile.backend.support.ConcurrentTestSupport.run(10, index -> {
            try {
                return paymentService.processPayment(userA.getId(), request);
            } catch (TurnstileException e) {
                return e.getErrorCode(); // ALREADY_PAID 等幂等防护异常
            }
        });

        // then: 应恰好成功支付 1 次，其余 9 次因 ALREADY_PAID 失败
        assertThat(results.stream().filter(PaymentResponse.class::isInstance).count()).isEqualTo(1);

        assertThat(results.stream().filter(ErrorCode.class::isInstance).toList()).hasSize(9).allMatch(code -> code == ErrorCode.ALREADY_PAID);

        // then: 验证生成 1 条支付记录、余额扣减 1 次（10,000 - 4,000 = 6,000）以及座位和预约状态流转
        assertThat(payments.count()).isEqualTo(1);
        assertThat(users.findById(userA.getId()).orElseThrow().getBalance()).isEqualTo(6000L);

        assertThat(seats.findAll()).allMatch(s -> s.getStatus() == SeatStatus.SOLD);

        assertThat(reservations.findAll()).allMatch(r -> r.getStatus() == ReservationStatus.PAID);
    }

    @Test
    @DisplayName("余额不足时应抛出 INSUFFICIENT_BALANCE 异常，并回滚所有预约和座位状态变更")
    void should_rollback_when_balance_is_insufficient() {
        // given: 临时锁定 2 个座位后将用户余额修改为 0 元
        ReservationResponse reserved = reserve(userA, seatIds.subList(0, 2));

        jdbc.update("UPDATE users SET balance = 0 WHERE id = ?", userA.getId());

        // when & then: 验证支付失败时抛出 INSUFFICIENT_BALANCE 异常并完全回滚
        assertPaymentRollback(reserved, ErrorCode.INSUFFICIENT_BALANCE, 0L);
    }

    @Test
    @DisplayName("锁定的座位中只要有一个已过期，就应抛出 INVALID_SEAT_HOLD 异常并回滚整个支付")
    void should_rollback_all_changes_when_one_seat_is_expired() {
        // given: 临时锁定 2 个座位后，将第一个座位的锁座过期时间修改为过去时刻
        ReservationResponse reserved = reserve(userA, seatIds.subList(0, 2));

        jdbc.update(
                "UPDATE seat SET hold_expires_at = ? WHERE id = ?",
                java.sql.Timestamp.valueOf(LocalDateTime.now().minusMinutes(1)),
                seatIds.getFirst()
        );

        // when & then: 验证支付失败时抛出 INVALID_SEAT_HOLD 异常并完全回滚
        assertPaymentRollback(reserved, ErrorCode.INVALID_SEAT_HOLD, 10000L);
    }

    @Test
    @DisplayName("锁定的座位中只要有一个被他人锁定，就应抛出 INVALID_SEAT_HOLD 异常并回滚整个支付")
    void should_rollback_all_changes_when_one_seat_is_held_by_another_user() {
        // given: 临时锁定 2 个座位后，将第一个座位的锁座用户修改为其他用户
        ReservationResponse reserved = reserve(userA, seatIds.subList(0, 2));

        jdbc.update(
                "UPDATE seat SET hold_user_id = ? WHERE id = ?",
                userB.getId(),
                seatIds.getFirst()
        );

        // when & then: 验证支付失败时抛出 INVALID_SEAT_HOLD 异常并完全回滚
        assertPaymentRollback(reserved, ErrorCode.INVALID_SEAT_HOLD, 10000L);
    }

    @Test
    @DisplayName("支付成功时应原子提交用户余额扣减、座位 SOLD 状态及预约 PAID 状态")
    void should_complete_payment_flow_atomically() {
        // given: 准备临时锁定 2 个座位的状态
        ReservationResponse reserved = reserve(userA, seatIds.subList(0, 2));

        // when: 执行支付流程
        PaymentResponse result = paymentService.processPayment(userA.getId(), paymentRequest(reserved.groupId(), 2000L));

        // then: 验证余额扣减（10,000 - 2,000 = 8,000）
        assertThat(result.status()).isEqualTo("PAID");
        assertThat(result.balance()).isEqualTo(8000L);
        assertThat(users.findById(userA.getId()).orElseThrow().getBalance()).isEqualTo(8000L);

        // then: 验证生成支付记录以及预约 PAID、座位 SOLD 状态流转
        assertThat(payments.count()).isEqualTo(1);
        assertThat(reservations.findAll()).hasSize(2).allMatch(r -> r.getStatus() == ReservationStatus.PAID);
        assertThat(seats.findAllById(seatIds.subList(0, 2))).allMatch(seat -> seat.getStatus() == SeatStatus.SOLD);
    }
}