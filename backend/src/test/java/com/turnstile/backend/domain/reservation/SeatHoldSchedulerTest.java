package com.turnstile.backend.domain.reservation;

import com.turnstile.backend.domain.concert.entity.SeatStatus;
import com.turnstile.backend.domain.reservation.entity.ReservationStatus;
import com.turnstile.backend.domain.reservation.scheduler.SeatHoldScheduler;
import com.turnstile.backend.support.DatabaseIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证定时调度器清理已过期锁定座位与预约记录逻辑的集成测试。
 */
class SeatHoldSchedulerTest extends DatabaseIntegrationTest {

    @Test
    @DisplayName("超过锁座过期时间的座位及相关预约数据，应由定时调度器分别回收为 AVAILABLE 与 EXPIRED 状态")
    void expiredHoldReleasesSeatAndExpiresReservation() {
        // given: 先临时锁定第一个座位，再将锁座过期时间设置为过去时刻
        var reserved = reserve(userA, List.of(seatIds.getFirst()));
        jdbc.update("UPDATE seat SET hold_expires_at = ? WHERE id = ?", Timestamp.valueOf(now().minusMinutes(1)), seatIds.getFirst());

        // when: 强制执行定时调度器
        new TransactionTemplate(transactionManager).executeWithoutResult(status ->
                new SeatHoldScheduler(seats, reservations, events).recoverExpiredSeats());

        // then: 验证座位状态已正常回收为 AVAILABLE
        var recovered = seats.findById(seatIds.getFirst()).orElseThrow();
        assertThat(recovered.getStatus()).isEqualTo(SeatStatus.AVAILABLE);
        assertThat(recovered.getHoldUserId()).isNull();
        assertThat(recovered.getHoldExpiresAt()).isNull();

        // then: 验证对应预约记录的状态已更新为 EXPIRED
        assertThat(reservations.findPaymentDetailsByGroupId(reserved.groupId())).hasSize(1).allMatch(r -> r.status() == ReservationStatus.EXPIRED);
    }
}