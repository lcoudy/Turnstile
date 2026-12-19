package com.turnstile.backend.verification;

import com.turnstile.backend.domain.payment.dto.PaymentRequest;
import com.turnstile.backend.domain.reservation.scheduler.SeatHoldScheduler;
import com.turnstile.backend.domain.user.service.UserService;
import com.turnstile.backend.global.common.SeatCacheKeys;
import com.turnstile.backend.global.exception.TurnstileException;
import com.turnstile.backend.support.DatabaseIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;

/**
 * 独立核验回归测试：覆盖真实扣款后跨截止时间边界、支付与回收双胜者确定性竞争、
 * 交叉占座固定先后顺序、以及缓存失效事件发布后的事务回滚保护。
 */
class PaymentDeadlineAndDeterministicRaceIntegrationTest extends DatabaseIntegrationTest {

    @MockitoSpyBean
    private UserService balanceService;

    private String singleSeatSummary() {
        return jdbc.queryForObject("""
                SELECT CONCAT(u.balance, '/', r.status, '/', s.status, '/', (SELECT COUNT(*) FROM payment))
                FROM reservation r
                JOIN users u ON u.id = r.user_id
                JOIN seat s ON s.id = r.seat_id
                WHERE s.id = ?
                """, String.class, seatIds.getFirst());
    }

    private String payOutcome(PaymentRequest req) {
        try {
            return paymentService.processPayment(userA.getId(), req).status();
        } catch (TurnstileException e) {
            return e.getErrorCode().name();
        }
    }

    private void runRecovery() {
        new TransactionTemplate(transactionManager).executeWithoutResult(tx ->
                new SeatHoldScheduler(seats, reservations, events).recoverExpiredSeats());
    }

    @Test
    @DisplayName("[Regression-P1] 真实扣款完成后、确认座位前跨过锁座截止时间时必须返回 P007 并完整回滚扣款与预约")
    void deadlineAfterRealDebitBeforeSeatUpdate() {
        var booking = reserve(userA, List.of(seatIds.getFirst()));
        var req = new PaymentRequest(booking.groupId(), 1000L, concert.getId());
        var deadline = now().plusSeconds(2).truncatedTo(ChronoUnit.MICROS);
        jdbc.update("UPDATE seat SET hold_expires_at = ? WHERE id = ?", deadline, seatIds.getFirst());

        doAnswer(invocation -> {
            Object debitedBalance = invocation.callRealMethod();
            assertThat(debitedBalance).isEqualTo(9000L);
            assertThat(now()).isBefore(deadline);

            long sleepMs = Math.max(50L, Duration.between(now(), deadline).toMillis() + 200L);
            Thread.sleep(sleepMs);
            assertThat(now()).isAfter(deadline);
            return debitedBalance;
        }).when(balanceService).deductBalance(userA.getId(), 1000L);

        String outcome = payOutcome(req);
        assertThat(outcome).isEqualTo("INVALID_SEAT_HOLD");
        assertThat(singleSeatSummary()).isEqualTo("10000/PENDING/HOLD/0");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("[Regression-Matrix7] 确定性控制支付先更新与回收先更新两种竞争顺序，两种结果均满足强一致性与行锁阻塞")
    void forceBothWinnersBetweenPaymentAndRecovery(boolean paymentFirst) throws Exception {
        var booking = reserve(userA, List.of(seatIds.getFirst()));
        var req = new PaymentRequest(booking.groupId(), 1000L, concert.getId());
        var limit = paymentFirst ? now().plusSeconds(1) : now().minusSeconds(2);
        jdbc.update("UPDATE seat SET hold_expires_at = ? WHERE id = ?", limit, seatIds.getFirst());

        try (var pool = Executors.newSingleThreadExecutor()) {
            var secondTask = new AtomicReference<Future<String>>();
            var started = new CountDownLatch(1);

            new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
                if (paymentFirst) {
                    assertThat(payOutcome(req)).isEqualTo("PAID");
                } else {
                    runRecovery();
                }

                try {
                    if (paymentFirst) {
                        long waitPastExpiryMs = Math.max(0L, Duration.between(now(), limit).toMillis() + 100L);
                        Thread.sleep(waitPastExpiryMs);
                    }
                    secondTask.set(pool.submit(() -> {
                        started.countDown();
                        if (paymentFirst) {
                            runRecovery();
                            return "RECOVERED";
                        }
                        return payOutcome(req);
                    }));
                    assertThat(started.await(3, TimeUnit.SECONDS)).isTrue();
                    Thread.sleep(300);
                    assertThat(secondTask.get().isDone()).isFalse();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new RuntimeException(e);
                }
            });

            String secondOutcome = secondTask.get().get(10, TimeUnit.SECONDS);
            assertThat(secondOutcome).isEqualTo(paymentFirst ? "RECOVERED" : "ALREADY_PAID");
            assertThat(singleSeatSummary())
                    .isEqualTo(paymentFirst ? "9000/PAID/SOLD/1" : "10000/EXPIRED/AVAILABLE/0");
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("[Regression-Matrix3] 确定性控制 [A1,A2] 与 [A2,A3] 交叉占座的先后顺序，败方返回 S004 且独占座保持可售")
    void forceOverlappingSeatReservationOrder(boolean leftFirst) throws Exception {
        var left = seatIds.subList(0, 2);
        var right = seatIds.subList(1, 3);
        activate(userA);
        activate(userB);

        try (var pool = Executors.newSingleThreadExecutor()) {
            var secondTask = new AtomicReference<Future<String>>();
            var started = new CountDownLatch(1);

            new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
                reserve(userA, leftFirst ? left : right);
                secondTask.set(pool.submit(() -> {
                    started.countDown();
                    try {
                        return reserve(userB, leftFirst ? right : left).status();
                    } catch (TurnstileException e) {
                        return e.getErrorCode().name();
                    }
                }));
                try {
                    assertThat(started.await(3, TimeUnit.SECONDS)).isTrue();
                    Thread.sleep(300);
                    assertThat(secondTask.get().isDone()).isFalse();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new RuntimeException(e);
                }
            });

            String secondOutcome = secondTask.get().get(10, TimeUnit.SECONDS);
            List<String> seatStatuses = jdbc.queryForList("SELECT status FROM seat ORDER BY id", String.class);

            assertThat(secondOutcome).isEqualTo("SEAT_ALREADY_HELD");
            assertThat(reservations.count()).isEqualTo(2L);
            assertThat(seatStatuses).containsExactly(
                    leftFirst ? "HOLD" : "AVAILABLE",
                    "HOLD",
                    leftFirst ? "AVAILABLE" : "HOLD",
                    "AVAILABLE"
            );
        }
    }

    @Test
    @DisplayName("[Regression-Matrix8] 预约成功并已发布缓存失效事件后，若外层事务回滚，Redis 缓存与座位可售状态必须保持不变")
    void rollbackAfterEventPublicationPreservesSeatCache() {
        String key = SeatCacheKeys.seats(schedule.getId());
        redis.opsForValue().set(key, "probe", Duration.ofSeconds(60));

        new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
            // 传入重复 seatId 验证去重，并在预约提交前发布 SeatCacheEvictEvent
            reserve(userA, List.of(seatIds.getFirst(), seatIds.getFirst()));
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM reservation", Integer.class)).isOne();
            assertThat(redis.opsForValue().get(key)).isEqualTo("probe");
            tx.setRollbackOnly();
        });

        assertThat(redis.opsForValue().get(key)).isEqualTo("probe");
        assertThat(reservations.count()).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM seat WHERE status = 'AVAILABLE'", Integer.class))
                .isEqualTo(4);
    }

    @Test
    @DisplayName("[Regression-DDL] 空库初始化建表后核心表引擎、唯一键与微秒时间列符合预期")
    void emptySchemaInitializationCreatesExpectedConstraints() {
        String paymentDdl = String.valueOf(jdbc.queryForMap("SHOW CREATE TABLE payment").get("Create Table"));
        String seatDdl = String.valueOf(jdbc.queryForMap("SHOW CREATE TABLE seat").get("Create Table"));
        String reservationDdl = String.valueOf(jdbc.queryForMap("SHOW CREATE TABLE reservation").get("Create Table"));

        assertThat(paymentDdl).contains("uk_payment_group_id").contains("datetime(6)").contains("InnoDB");
        assertThat(seatDdl).contains("uk_seat_schedule_seat_no").contains("idx_seat_status_hold_expires").contains("datetime(6)");
        assertThat(reservationDdl).contains("idx_reservation_group_id").contains("idx_reservation_user_reserved")
                .contains("idx_reservation_seat_status").contains("idx_reservation_status_updated_at");
    }
}
