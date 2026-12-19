package com.turnstile.backend.verification;

import com.turnstile.backend.domain.concert.entity.Concert;
import com.turnstile.backend.domain.concert.entity.ConcertSchedule;
import com.turnstile.backend.domain.concert.entity.Seat;
import com.turnstile.backend.domain.concert.entity.SeatStatus;
import com.turnstile.backend.domain.payment.dto.PaymentRequest;
import com.turnstile.backend.domain.reservation.dto.MyReservationResponse;
import com.turnstile.backend.domain.reservation.dto.ReservationResponse;
import com.turnstile.backend.domain.reservation.scheduler.SeatHoldScheduler;
import com.turnstile.backend.domain.user.entity.User;
import com.turnstile.backend.support.DatabaseIntegrationTest;
import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Connection;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class SqlExplainAndRoundTripIntegrationTest extends DatabaseIntegrationTest {

    @Autowired private SqlSessionFactory sqlSessionFactory;

    private static final StatementCountingInterceptor COUNTER = new StatementCountingInterceptor();
    private static final AtomicBoolean INTERCEPTOR_REGISTERED = new AtomicBoolean(false);

    @Intercepts({
            @Signature(type = StatementHandler.class, method = "prepare", args = {Connection.class, Integer.class})
    })
    static class StatementCountingInterceptor implements Interceptor {
        private final ThreadLocal<AtomicInteger> threadCount = ThreadLocal.withInitial(AtomicInteger::new);

        void reset() {
            threadCount.get().set(0);
        }

        int count() {
            return threadCount.get().get();
        }

        @Override
        public Object intercept(Invocation invocation) throws Throwable {
            threadCount.get().incrementAndGet();
            return invocation.proceed();
        }
    }

    @BeforeEach
    void registerStatementCounter() {
        if (INTERCEPTOR_REGISTERED.compareAndSet(false, true)) {
            sqlSessionFactory.getConfiguration().addInterceptor(COUNTER);
        }
        COUNTER.reset();
    }

    @Test
    @DisplayName("[Matrix-9A] 真实 MySQL 8 EXPLAIN 执行计划核验：核心预约组查询、我的预约查询与过期扫描均走目标索引，零全表扫描")
    void matrix9a_explainPlansUseTargetIndexesWithoutFullTableScans() {
        seedRealisticDatasetForOptimizerStatistics();

        String sampleGroupId = "explain-target-group";
        LocalDateTime nowTime = now();

        // 1) EXPLAIN selectPaymentDetailsByGroupId
        List<Map<String, Object>> groupExplain = jdbc.queryForList("""
                EXPLAIN
                SELECT
                    r.id AS reservation_id,
                    r.group_id AS group_id,
                    r.user_id AS user_id,
                    r.seat_id AS seat_id,
                    s.schedule_id AS schedule_id,
                    sc.concert_id AS concert_id,
                    r.status AS status,
                    r.price AS price,
                    c.ticketing_start_at AS ticketing_start_at,
                    sc.concert_date AS concert_date
                FROM reservation r
                INNER JOIN seat s ON r.seat_id = s.id
                INNER JOIN concert_schedule sc ON s.schedule_id = sc.id
                INNER JOIN concert c ON sc.concert_id = c.id
                WHERE r.group_id = ?
                ORDER BY r.seat_id ASC
                """, sampleGroupId);
        printExplain("selectPaymentDetailsByGroupId", groupExplain);
        assertNoFullTableScan(groupExplain);
        assertTableUsesKey(groupExplain, "r", "idx_reservation_group_id");

        // 2) EXPLAIN selectMyReservationsByUserId
        List<Map<String, Object>> myResExplain = jdbc.queryForList("""
                EXPLAIN
                SELECT
                    r.id AS reservation_id,
                    r.group_id AS group_id,
                    c.title AS concert_title,
                    sc.concert_date AS concert_date,
                    s.seat_no AS seat_no,
                    r.status AS status,
                    r.price AS price,
                    r.reserved_at AS reserved_at
                FROM reservation r
                INNER JOIN seat s ON r.seat_id = s.id
                INNER JOIN concert_schedule sc ON s.schedule_id = sc.id
                INNER JOIN concert c ON sc.concert_id = c.id
                WHERE r.user_id = ?
                ORDER BY r.reserved_at DESC, r.id DESC
                """, userA.getId());
        printExplain("selectMyReservationsByUserId", myResExplain);
        assertNoFullTableScan(myResExplain);
        assertTableUsesKey(myResExplain, "r", "idx_reservation_user_reserved");

        // 3) EXPLAIN selectScheduleIdsByExpiredSeats
        List<Map<String, Object>> expiredSchedulesExplain = jdbc.queryForList("""
                EXPLAIN
                SELECT DISTINCT schedule_id
                FROM seat
                WHERE status = 'HOLD'
                  AND hold_expires_at < ?
                """, Timestamp.valueOf(nowTime));
        printExplain("selectScheduleIdsByExpiredSeats", expiredSchedulesExplain);
        assertNoFullTableScan(expiredSchedulesExplain);
        assertTableUsesKey(expiredSchedulesExplain, "seat", "idx_seat_status_hold_expires");

        // 4) EXPLAIN expirePendingReservations
        List<Map<String, Object>> expireReservationsExplain = jdbc.queryForList("""
                EXPLAIN
                UPDATE reservation r
                INNER JOIN seat s ON r.seat_id = s.id
                SET r.status = 'EXPIRED',
                    r.updated_at = ?
                WHERE r.status = 'PENDING'
                  AND s.status = 'HOLD'
                  AND s.hold_expires_at < ?
                """, Timestamp.valueOf(nowTime), Timestamp.valueOf(nowTime));
        printExplain("expirePendingReservations", expireReservationsExplain);
        assertNoFullTableScan(expireReservationsExplain);
        assertTableUsesKey(expireReservationsExplain, "s", "idx_seat_status_hold_expires");
        assertTableUsesKey(expireReservationsExplain, "r", "idx_reservation_seat_status");

        // 5) EXPLAIN releaseExpiredSeats
        List<Map<String, Object>> releaseSeatsExplain = jdbc.queryForList("""
                EXPLAIN
                UPDATE seat
                SET status = 'AVAILABLE',
                    hold_user_id = NULL,
                    hold_expires_at = NULL,
                    updated_at = ?
                WHERE status = 'HOLD'
                  AND hold_expires_at < ?
                """, Timestamp.valueOf(nowTime), Timestamp.valueOf(nowTime));
        printExplain("releaseExpiredSeats", releaseSeatsExplain);
        assertNoFullTableScan(releaseSeatsExplain);
        assertTableUsesKey(releaseSeatsExplain, "seat", "idx_seat_status_hold_expires");

        // 6) EXPLAIN deleteExpiredReservationsOlderThan
        List<Map<String, Object>> cleanupOldExplain = jdbc.queryForList("""
                EXPLAIN
                DELETE FROM reservation
                WHERE status = 'EXPIRED'
                  AND updated_at <= ?
                """, Timestamp.valueOf(nowTime.minusHours(24)));
        printExplain("deleteExpiredReservationsOlderThan", cleanupOldExplain);
        assertNoFullTableScan(cleanupOldExplain);
        assertTableUsesKey(cleanupOldExplain, "reservation", "idx_reservation_status_updated_at");
    }

    @Test
    @DisplayName("[Matrix-9B] 数据库往返次数与零 N+1 核验：1 座 vs 4 座锁座/支付、多场次预约查询及过期回收均为 O(1) 常数次 SQL")
    void matrix9b_databaseRoundTripsAreConstantWithoutNPlusOne() {
        // Prepare a second concert with 4 seats so we can compare 1-seat vs 4-seat round-trips cleanly
        Concert secondConcert = concerts.save(Concert.builder()
                .title("N+1 검증 콘서트 2")
                .ticketingStartAt(now().minusDays(1))
                .build());
        ConcertSchedule secondSchedule = schedules.save(ConcertSchedule.builder()
                .concertId(secondConcert.getId())
                .concertDate(now().plusDays(2))
                .totalSeats(10)
                .build());
        List<Long> fourSeatIds = new ArrayList<>();
        for (int no = 1; no <= 4; no++) {
            fourSeatIds.add(seats.save(Seat.builder()
                    .scheduleId(secondSchedule.getId())
                    .seatNo(no)
                    .price(1000L)
                    .status(SeatStatus.AVAILABLE)
                    .build()).getId());
        }

        // 1) Measure reserveSeats for 1 seat vs 4 seats -> both must execute exact 5 SQL statements (O(1))
        activate(userA);
        COUNTER.reset();
        ReservationResponse oneSeatRes = reservationService.reserveSeats(
                userA.getId(),
                new com.turnstile.backend.domain.reservation.dto.ReservationRequest(concert.getId(), List.of(seatIds.getFirst()))
        );
        int reserve1SeatSqlCount = COUNTER.count();

        redis.opsForZSet().add("queue:concert:" + secondConcert.getId() + ":active",
                String.valueOf(userB.getId()), java.time.Instant.now().getEpochSecond() + 300);
        COUNTER.reset();
        ReservationResponse fourSeatRes = reservationService.reserveSeats(
                userB.getId(),
                new com.turnstile.backend.domain.reservation.dto.ReservationRequest(secondConcert.getId(), fourSeatIds)
        );
        int reserve4SeatsSqlCount = COUNTER.count();

        // 2) Measure processPayment for 1 seat vs 4 seats -> both must execute exact 8 SQL statements (O(1))
        COUNTER.reset();
        paymentService.processPayment(userA.getId(), new PaymentRequest(oneSeatRes.groupId(), 1000L, concert.getId()));
        int pay1SeatSqlCount = COUNTER.count();

        COUNTER.reset();
        paymentService.processPayment(userB.getId(), new PaymentRequest(fourSeatRes.groupId(), 4000L, secondConcert.getId()));
        int pay4SeatsSqlCount = COUNTER.count();

        // 3) Add another concert reservation for userB (total 5 reservations across 2 concerts) and measure getMyReservations -> exact 1 SQL statement!
        activate(userB);
        reservationService.reserveSeats(
                userB.getId(),
                new com.turnstile.backend.domain.reservation.dto.ReservationRequest(concert.getId(), seatIds.subList(1, 4))
        );

        COUNTER.reset();
        List<MyReservationResponse> myList = reservationService.getMyReservations(userB.getId());
        int getMyReservationsSqlCount = COUNTER.count();

        // 4) Expire userB's 3 held seats and measure SeatHoldScheduler.recoverExpiredSeats -> exact 3 SQL statements!
        jdbc.update(
                "UPDATE seat SET hold_expires_at = ? WHERE schedule_id = ? AND status = 'HOLD'",
                Timestamp.valueOf(now().minusMinutes(2)),
                schedule.getId()
        );
        SeatHoldScheduler scheduler = new SeatHoldScheduler(seats, reservations, events);
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        COUNTER.reset();
        tx.executeWithoutResult(status -> scheduler.recoverExpiredSeats());
        int recoverExpiredSqlCount = COUNTER.count();

        System.out.printf(
                "ROUND_TRIP_METRICS reserve1=%d reserve4=%d pay1=%d pay4=%d myReservations(rows=%d)=%d recoverExpired=%d%n",
                reserve1SeatSqlCount,
                reserve4SeatsSqlCount,
                pay1SeatSqlCount,
                pay4SeatsSqlCount,
                myList.size(),
                getMyReservationsSqlCount,
                recoverExpiredSqlCount
        );

        assertThat(reserve1SeatSqlCount).isEqualTo(5);
        assertThat(reserve4SeatsSqlCount).isEqualTo(5);
        assertThat(pay1SeatSqlCount).isEqualTo(8);
        assertThat(pay4SeatsSqlCount).isEqualTo(8);
        assertThat(myList).hasSize(7);
        assertThat(getMyReservationsSqlCount).isEqualTo(1);
        assertThat(recoverExpiredSqlCount).isEqualTo(3);

        redis.delete(List.of(
                "queue:concert:" + secondConcert.getId() + ":active",
                com.turnstile.backend.global.common.SeatCacheKeys.seats(secondSchedule.getId())
        ));
    }

    private void seedRealisticDatasetForOptimizerStatistics() {
        LocalDateTime nowTime = now();
        List<Object[]> extraSeats = new ArrayList<>();
        for (int no = 5; no <= 600; no++) {
            String status;
            Timestamp expiresAt = null;
            Long holder = null;
            if (no <= 15) {
                status = "HOLD";
                holder = userA.getId();
                expiresAt = Timestamp.valueOf(nowTime.minusMinutes(5)); // 11 expired HOLD rows (selective!)
            } else if (no <= 80) {
                status = "HOLD";
                holder = userB.getId();
                expiresAt = Timestamp.valueOf(nowTime.plusMinutes(5));
            } else if (no <= 200) {
                status = "SOLD";
                holder = userB.getId();
            } else {
                status = "AVAILABLE";
            }
            extraSeats.add(new Object[]{schedule.getId(), no, 1000L, status, holder, expiresAt});
        }
        jdbc.batchUpdate(
                "INSERT INTO seat (schedule_id, seat_no, price, status, hold_user_id, hold_expires_at, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, NOW(6), NOW(6))",
                extraSeats
        );

        List<Long> allSeatIds = jdbc.queryForList("SELECT id FROM seat WHERE schedule_id = ? ORDER BY seat_no ASC", Long.class, schedule.getId());
        List<Object[]> extraReservations = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            Long sid = allSeatIds.get(i % allSeatIds.size());
            String gid = (i < 2) ? "explain-target-group" : ("grp-" + UUID.randomUUID());
            Long uid = (i < 6) ? userA.getId() : userB.getId();
            String status = (i < 20) ? "PENDING" : ((i < 260) ? "PAID" : "EXPIRED");
            Timestamp updatedAt = (i >= 290)
                    ? Timestamp.valueOf(nowTime.minusHours(30))
                    : Timestamp.valueOf(nowTime.minusHours(1));
            extraReservations.add(new Object[]{gid, uid, sid, status, 1000L, Timestamp.valueOf(nowTime.minusHours(2)), updatedAt});
        }
        jdbc.batchUpdate(
                "INSERT INTO reservation (group_id, user_id, seat_id, status, price, reserved_at, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, NOW(6), ?)",
                extraReservations
        );

        jdbc.execute("ANALYZE TABLE users, concert, concert_schedule, seat, reservation, payment");
    }

    private void printExplain(String label, List<Map<String, Object>> rows) {
        System.out.println("=== EXPLAIN [" + label + "] ===");
        for (Map<String, Object> row : rows) {
            System.out.printf("  table=%s | type=%s | possible_keys=%s | key=%s | rows=%s | Extra=%s%n",
                    row.get("table"),
                    row.get("type"),
                    row.get("possible_keys"),
                    row.get("key"),
                    row.get("rows"),
                    row.get("Extra"));
        }
    }

    private void assertNoFullTableScan(List<Map<String, Object>> rows) {
        for (Map<String, Object> row : rows) {
            String accessType = String.valueOf(row.get("type"));
            assertThat(accessType)
                    .as("Expected indexed access instead of full table scan on table %s: %s", row.get("table"), row)
                    .isNotEqualToIgnoringCase("ALL");
        }
    }

    private void assertTableUsesKey(List<Map<String, Object>> rows, String tableAlias, String expectedKey) {
        Map<String, Object> matched = rows.stream()
                .filter(r -> tableAlias.equalsIgnoreCase(String.valueOf(r.get("table"))))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Table " + tableAlias + " not found in EXPLAIN: " + rows));
        assertThat(String.valueOf(matched.get("key")))
                .as("Expected table %s to use index %s, explain row=%s", tableAlias, expectedKey, matched)
                .isEqualTo(expectedKey);
    }
}
