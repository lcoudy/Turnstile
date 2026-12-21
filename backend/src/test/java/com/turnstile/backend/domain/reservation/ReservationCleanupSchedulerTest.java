package com.turnstile.backend.domain.reservation;

import com.turnstile.backend.domain.reservation.entity.Reservation;
import com.turnstile.backend.domain.reservation.entity.ReservationStatus;
import com.turnstile.backend.domain.reservation.scheduler.ReservationCleanupScheduler;
import com.turnstile.backend.support.DatabaseIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证定时调度器清理过期并超过一定时间的预约数据的集成测试。
 */
class ReservationCleanupSchedulerTest extends DatabaseIntegrationTest {

    /**
     * 生成具有指定预约状态和更新时间(updated_at)的测试用预约数据。
     */
    private Reservation createReservation(ReservationStatus status, int seatIndex, LocalDateTime updatedAt) {
        var reservation = reservations.save(Reservation.builder()
                .groupId(UUID.randomUUID().toString()).userId(userA.getId())
                .seatId(seatIds.get(seatIndex))
                .status(status).price(1000L).reservedAt(updatedAt).build());
        jdbc.update("UPDATE reservation SET updated_at = ? WHERE id = ?", Timestamp.valueOf(updatedAt), reservation.getId());
        return reservation;
    }

    @Test
    @DisplayName("定时调度器运行时，应仅删除转为 EXPIRED 状态超过 24 小时的数据，并保留近期数据及其他状态的数据")
    void deletesOnlyExpiredRowsWithOldRecordedUpdatedAt() {
        // given: 准备待删除数据（25 小时前 EXPIRED）及待保留数据（2 小时前 EXPIRED、25 小时前 PENDING/PAID）
        var old = createReservation(ReservationStatus.EXPIRED, 0, now().minusHours(25)); // 待删除：25 小时前 EXPIRED
        var recent = createReservation(ReservationStatus.EXPIRED, 1, now().minusHours(2)); // 待保留：2 小时前 EXPIRED
        var pending = createReservation(ReservationStatus.PENDING, 2, now().minusHours(25)); // 待保留：25 小时前 PENDING
        var paid = createReservation(ReservationStatus.PAID, 3, now().minusHours(25)); // 待保留：25 小时前 PAID

        // when: 强制执行定时调度器
        new TransactionTemplate(transactionManager).executeWithoutResult(status ->
                new ReservationCleanupScheduler(reservations).cleanupOldExpiredReservations());

        // then: 验证 25 小时前的 EXPIRED 数据已被删除
        assertThat(reservations.findById(old.getId())).isEmpty();

        // then: 验证 2 小时前的 EXPIRED 数据及 PENDING、PAID 状态数据均被保留
        assertThat(reservations.findAll()).extracting(Reservation::getId).containsExactlyInAnyOrder(recent.getId(), pending.getId(), paid.getId());
    }

    @Test
    @DisplayName("PENDING 预约转为 EXPIRED 后，应以过期时刻为基准准确保留 24 小时再删除")
    void retainsReservationFor24HoursAfterExpiration() {
        // given: 固定过期基准时间，并准备更新时间较早的 PENDING 预约与待过期的 HOLD 座位
        LocalDateTime expiredAt = LocalDateTime.of(2026, 11, 12, 12, 0);

        var reservation = createReservation(
                ReservationStatus.PENDING,
                0,
                expiredAt.minusHours(25)
        );
        Long reservationId = reservation.getId();

        jdbc.update("""
            UPDATE seat
            SET status = 'HOLD',
                hold_user_id = ?,
                hold_expires_at = ?
            WHERE id = ?
            """,
                userA.getId(),
                Timestamp.valueOf(expiredAt.minusMinutes(1)),
                seatIds.getFirst()
        );

        var tx = new TransactionTemplate(transactionManager);

        // when: 执行过期处理查询
        Integer expiredCount = tx.execute(status -> reservations.expirePendingReservations(expiredAt));

        // then: 验证状态已转为 EXPIRED 且 updatedAt 已更新为过期时间
        assertThat(expiredCount).isEqualTo(1);

        var expired = reservations.findById(reservationId).orElseThrow();
        assertThat(expired.getStatus()).isEqualTo(ReservationStatus.EXPIRED);
        assertThat(expired.getUpdatedAt()).isEqualTo(expiredAt);

        // then: 验证刚过期时不会被删除而是保留
        Integer deletedImmediately = tx.execute(status -> reservations.deleteExpiredReservationsOlderThan(expiredAt.minusHours(24)));

        assertThat(deletedImmediately).isZero();
        assertThat(reservations.existsById(reservationId)).isTrue();

        // then: 验证过期后 24 小时边界前 1 微秒仍被保留
        Integer deletedBeforeBoundary = tx.execute(status -> reservations.deleteExpiredReservationsOlderThan(expiredAt.minusNanos(1_000)));

        assertThat(deletedBeforeBoundary).isZero();
        assertThat(reservations.existsById(reservationId)).isTrue();

        // then: 验证过期后满 24 小时时被删除
        Integer deletedAtBoundary = tx.execute(status -> reservations.deleteExpiredReservationsOlderThan(expiredAt));

        assertThat(deletedAtBoundary).isEqualTo(1);
        assertThat(reservations.existsById(reservationId)).isFalse();
    }
}