package com.turnstile.backend.verification;

import com.turnstile.backend.domain.concert.entity.Concert;
import com.turnstile.backend.domain.concert.entity.Seat;
import com.turnstile.backend.domain.concert.entity.SeatStatus;
import com.turnstile.backend.domain.concert.mapper.ConcertMapper;
import com.turnstile.backend.domain.concert.service.ConcertService;
import com.turnstile.backend.domain.payment.dto.PaymentRequest;
import com.turnstile.backend.domain.payment.dto.PaymentResponse;
import com.turnstile.backend.domain.queue.dto.QueueEntryRequest;
import com.turnstile.backend.domain.queue.dto.QueueEntryResponse;
import com.turnstile.backend.domain.queue.service.QueueService;
import com.turnstile.backend.domain.reservation.dto.MyReservationResponse;
import com.turnstile.backend.domain.reservation.dto.ReservationRequest;
import com.turnstile.backend.domain.reservation.dto.ReservationResponse;
import com.turnstile.backend.domain.reservation.entity.Reservation;
import com.turnstile.backend.domain.reservation.entity.ReservationStatus;
import com.turnstile.backend.domain.reservation.scheduler.SeatHoldScheduler;
import com.turnstile.backend.domain.user.entity.User;
import com.turnstile.backend.global.common.SeatCacheKeys;
import com.turnstile.backend.global.exception.ErrorCode;
import com.turnstile.backend.global.exception.TurnstileException;
import com.turnstile.backend.support.ConcurrentTestSupport;
import com.turnstile.backend.support.DatabaseIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class MigrationVerificationMatrixIntegrationTest extends DatabaseIntegrationTest {

    @Autowired private QueueService queueService;
    @Autowired private ConcertService concertService;
    @MockitoSpyBean private ConcertMapper concertMapper;

    @Test
    @DisplayName("[Matrix-1] 重复排队保留原序号，批次与总容量分别生效，过期资格无法锁座")
    void matrix1_queueIdempotencyBatchCapacityAndExpiredQualificationRejected() {
        String cid = String.valueOf(concert.getId());

        // 1) Duplicate queue entry preserves rank & ticket counter
        QueueEntryResponse firstEntry = queueService.enterQueue(userA.getId(), new QueueEntryRequest(concert.getId()));
        QueueEntryResponse secondEntry = queueService.enterQueue(userB.getId(), new QueueEntryRequest(concert.getId()));
        QueueEntryResponse duplicateEntryA = queueService.enterQueue(userA.getId(), new QueueEntryRequest(concert.getId()));

        assertThat(firstEntry.status()).isEqualTo("WAITING");
        assertThat(firstEntry.rank()).isEqualTo(0L);
        assertThat(secondEntry.rank()).isEqualTo(1L);
        assertThat(duplicateEntryA.status()).isEqualTo("WAITING");
        assertThat(duplicateEntryA.rank()).isEqualTo(0L);
        assertThat(redis.opsForValue().get(queueKey("ticket_counter"))).isEqualTo("2");

        // 2) Batch size limit vs Max capacity limit take effect separately
        for (long uid = 1001L; uid <= 1004L; uid++) {
            queue.enterQueue(cid, String.valueOf(uid));
        }
        assertThat(queue.getWaitingUserCount(cid)).isEqualTo(6L);

        long nowEpoch = Instant.now().getEpochSecond();
        long expireScore = nowEpoch + 300;

        // Tick 1: maxCapacity=5, batchSize=2 -> limited by batchSize (admits 2)
        List<String> batch1 = queue.transitionQueue(cid, 5L, 2L, expireScore, nowEpoch);
        assertThat(batch1).containsExactly(String.valueOf(userA.getId()), String.valueOf(userB.getId()));
        assertThat(queue.getActiveUserCount(cid)).isEqualTo(2L);

        // Tick 2: maxCapacity=5, batchSize=2 -> limited by batchSize (admits 2, active=4)
        List<String> batch2 = queue.transitionQueue(cid, 5L, 2L, expireScore, nowEpoch);
        assertThat(batch2).containsExactly("1001", "1002");
        assertThat(queue.getActiveUserCount(cid)).isEqualTo(4L);

        // Tick 3: maxCapacity=5, batchSize=2 -> limited by maxCapacity (only 1 slot left, admits 1, 1004 stays waiting)
        List<String> batch3 = queue.transitionQueue(cid, 5L, 2L, expireScore, nowEpoch);
        assertThat(batch3).containsExactly("1003");
        assertThat(queue.getActiveUserCount(cid)).isEqualTo(5L);
        assertThat(queue.getWaitingUserCount(cid)).isEqualTo(1L);
        assertThat(queue.getWaitingRank(cid, "1004")).isEqualTo(0L);

        // 3) Expired active qualification cannot hold seats
        redis.opsForZSet().add(queueKey("active"), String.valueOf(userA.getId()), nowEpoch - 1);
        TurnstileException ex = assertThrows(
                TurnstileException.class,
                () -> reservationService.reserveSeats(
                        userA.getId(),
                        new ReservationRequest(concert.getId(), List.of(seatIds.getFirst()))
                )
        );
        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.QUEUE_NOT_ACTIVE);
        assertThat(reservations.count()).isZero();
        assertThat(seats.findById(seatIds.getFirst()).orElseThrow().getStatus()).isEqualTo(SeatStatus.AVAILABLE);
    }

    @Test
    @DisplayName("[Matrix-2] 100 人在真实 Redis 准入后同时抢 1 座：仅 1 人成功，核对持有人与有效预约数")
    void matrix2_oneHundredActiveUsersCompeteForSingleSeat() throws Exception {
        List<User> participants = new ArrayList<>(100);
        for (int i = 0; i < 100; i++) {
            User u = createUser(10000L);
            activate(u);
            participants.add(u);
        }
        Long targetSeatId = seatIds.getFirst();

        List<Object> results = ConcurrentTestSupport.run(100, idx -> {
            User u = participants.get(idx);
            try {
                return new WinnerRecord(
                        u.getId(),
                        reservationService.reserveSeats(u.getId(), new ReservationRequest(concert.getId(), List.of(targetSeatId)))
                );
            } catch (TurnstileException e) {
                return e.getErrorCode();
            }
        });

        List<WinnerRecord> winners = results.stream()
                .filter(WinnerRecord.class::isInstance)
                .map(WinnerRecord.class::cast)
                .toList();
        List<ErrorCode> failures = results.stream()
                .filter(ErrorCode.class::isInstance)
                .map(ErrorCode.class::cast)
                .toList();

        assertThat(winners).hasSize(1);
        assertThat(failures).hasSize(99).allMatch(code -> code == ErrorCode.SEAT_ALREADY_HELD);

        WinnerRecord winner = winners.getFirst();
        Seat heldSeat = seats.findById(targetSeatId).orElseThrow();
        List<Reservation> allReservations = reservations.findAll();

        assertThat(allReservations).hasSize(1);
        assertThat(heldSeat.getStatus()).isEqualTo(SeatStatus.HOLD);
        assertThat(heldSeat.getHoldUserId()).isEqualTo(winner.userId());
        assertThat(allReservations.getFirst().getUserId()).isEqualTo(winner.userId());
        assertThat(allReservations.getFirst().getGroupId()).isEqualTo(winner.response().groupId());
        assertThat(allReservations.getFirst().getStatus()).isEqualTo(ReservationStatus.PENDING);
    }

    private record WinnerRecord(Long userId, ReservationResponse response) {}

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("[Matrix-3] A1+A2 与 A2+A3 交叉竞争（含交换提交顺序复测）：仅成功一组，失败方独占座位仍可售")
    void matrix3_overlappingSeatGroupsCompeteInBothOrdersAndKeepExclusiveSeatAvailable(boolean swapOrder) throws Exception {
        Long a1 = seatIds.get(0);
        Long a2 = seatIds.get(1);
        Long a3 = seatIds.get(2);
        User userC = createUser(10000L);

        activate(userA);
        activate(userB);
        activate(userC);

        List<Long> reqA = swapOrder ? List.of(a2, a1) : List.of(a1, a2);
        List<Long> reqB = swapOrder ? List.of(a3, a2) : List.of(a2, a3);

        List<Object> results = ConcurrentTestSupport.run(2, idx -> {
            try {
                if ((!swapOrder && idx == 0) || (swapOrder && idx == 1)) {
                    return new WinnerRecord(
                            userA.getId(),
                            reservationService.reserveSeats(userA.getId(), new ReservationRequest(concert.getId(), reqA))
                    );
                } else {
                    return new WinnerRecord(
                            userB.getId(),
                            reservationService.reserveSeats(userB.getId(), new ReservationRequest(concert.getId(), reqB))
                    );
                }
            } catch (TurnstileException e) {
                return e.getErrorCode();
            }
        });

        List<WinnerRecord> winners = results.stream()
                .filter(WinnerRecord.class::isInstance)
                .map(WinnerRecord.class::cast)
                .toList();
        assertThat(winners).hasSize(1);
        assertThat(results).contains(ErrorCode.SEAT_ALREADY_HELD);
        assertThat(reservations.count()).isEqualTo(2L);

        Long winnerId = winners.getFirst().userId();
        Long loserExclusiveSeatId = winnerId.equals(userA.getId()) ? a3 : a1;
        List<Long> winnerSeats = winnerId.equals(userA.getId()) ? List.of(a1, a2) : List.of(a2, a3);

        for (Long sid : winnerSeats) {
            Seat s = seats.findById(sid).orElseThrow();
            assertThat(s.getStatus()).isEqualTo(SeatStatus.HOLD);
            assertThat(s.getHoldUserId()).isEqualTo(winnerId);
        }

        Seat uncontestedSeat = seats.findById(loserExclusiveSeatId).orElseThrow();
        assertThat(uncontestedSeat.getStatus()).isEqualTo(SeatStatus.AVAILABLE);
        assertThat(uncontestedSeat.getHoldUserId()).isNull();
        assertThat(uncontestedSeat.getHoldExpiresAt()).isNull();

        // Third user can immediately book the loser's exclusive seat
        ReservationResponse thirdBooking = reservationService.reserveSeats(
                userC.getId(),
                new ReservationRequest(concert.getId(), List.of(loserExclusiveSeatId))
        );
        assertThat(thirdBooking.status()).isEqualTo("PENDING");
        assertThat(seats.findById(loserExclusiveSeatId).orElseThrow().getHoldUserId()).isEqualTo(userC.getId());
    }

    @Test
    @DisplayName("[Matrix-4] 同一用户并发提交 4 组不同座位 & 验证 SELECT FOR UPDATE 行锁阻塞语义")
    void matrix4_sameUserConcurrentDistinctSeatsAndRowLockBlocking() throws Exception {
        activate(userA);

        List<Object> results = ConcurrentTestSupport.run(4, idx -> {
            try {
                return reservationService.reserveSeats(
                        userA.getId(),
                        new ReservationRequest(concert.getId(), List.of(seatIds.get(idx)))
                );
            } catch (TurnstileException e) {
                return e.getErrorCode();
            }
        });

        assertThat(results.stream().filter(ReservationResponse.class::isInstance).count()).isEqualTo(1L);
        assertThat(results.stream().filter(ErrorCode.class::isInstance).toList())
                .hasSize(3)
                .allMatch(code -> code == ErrorCode.ALREADY_HAS_PENDING_RESERVATION);
        assertThat(reservations.count()).isEqualTo(1L);
        assertThat(seats.findAll().stream().filter(s -> s.getStatus() == SeatStatus.HOLD).count()).isEqualTo(1L);

        // Verify SELECT ... FOR UPDATE physically blocks concurrent lock acquisition until commit
        CountDownLatch lockAcquired = new CountDownLatch(1);
        CountDownLatch releaseLock = new CountDownLatch(1);
        AtomicBoolean secondAcquiredBeforeRelease = new AtomicBoolean(false);
        AtomicBoolean firstReleased = new AtomicBoolean(false);

        TransactionTemplate txTemplate = new TransactionTemplate(transactionManager);
        txTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> tx1 = pool.submit(() -> txTemplate.executeWithoutResult(status -> {
                users.findByIdForUpdate(userB.getId()).orElseThrow();
                lockAcquired.countDown();
                try {
                    assertThat(releaseLock.await(5, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                firstReleased.set(true);
            }));

            assertThat(lockAcquired.await(5, TimeUnit.SECONDS)).isTrue();

            Future<?> tx2 = pool.submit(() -> txTemplate.executeWithoutResult(status -> {
                users.findByIdForUpdate(userB.getId()).orElseThrow();
                if (!firstReleased.get()) {
                    secondAcquiredBeforeRelease.set(true);
                }
            }));

            Thread.sleep(150);
            assertThat(tx2.isDone()).isFalse();
            releaseLock.countDown();

            tx1.get(5, TimeUnit.SECONDS);
            tx2.get(5, TimeUnit.SECONDS);
            assertThat(secondAcquiredBeforeRelease.get()).isFalse();
        } finally {
            releaseLock.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("[Matrix-5] 10 次并发重复支付：仅扣款 1 次、仅 1 条支付流水，且触发队列退场与缓存失效")
    void matrix5_tenConcurrentDuplicatePaymentsOnRealInfrastructure() throws Exception {
        String seatCacheKey = SeatCacheKeys.seats(schedule.getId());
        concertService.getSeats(schedule.getId());
        assertThat(redis.hasKey(seatCacheKey)).isTrue();

        ReservationResponse reserved = reserve(userA, seatIds.subList(0, 2));
        concertService.getSeats(schedule.getId());
        assertThat(redis.hasKey(seatCacheKey)).isTrue();

        PaymentRequest req = new PaymentRequest(reserved.groupId(), 2000L, concert.getId());
        List<Object> results = ConcurrentTestSupport.run(10, idx -> {
            try {
                return paymentService.processPayment(userA.getId(), req);
            } catch (TurnstileException e) {
                return e.getErrorCode();
            }
        });

        List<PaymentResponse> paidResponses = results.stream()
                .filter(PaymentResponse.class::isInstance)
                .map(PaymentResponse.class::cast)
                .toList();
        List<ErrorCode> errors = results.stream()
                .filter(ErrorCode.class::isInstance)
                .map(ErrorCode.class::cast)
                .toList();

        assertThat(paidResponses).hasSize(1);
        assertThat(paidResponses.getFirst().balance()).isEqualTo(8000L);
        assertThat(errors).hasSize(9).allMatch(code -> code == ErrorCode.ALREADY_PAID);

        assertThat(payments.count()).isEqualTo(1L);
        assertThat(users.findById(userA.getId()).orElseThrow().getBalance()).isEqualTo(8000L);
        assertThat(reservations.findAllByGroupId(reserved.groupId()))
                .hasSize(2)
                .allMatch(r -> r.getStatus() == ReservationStatus.PAID);
        assertThat(seats.findAllById(seatIds.subList(0, 2)))
                .allMatch(s -> s.getStatus() == SeatStatus.SOLD);

        assertThat(queue.isActiveUser(String.valueOf(concert.getId()), String.valueOf(userA.getId()))).isFalse();
        assertThat(redis.hasKey(seatCacheKey)).isFalse();
    }

    @Test
    @DisplayName("[Matrix-6] 3 座组在余额差 1 元、仅中间座位过期、仅末座持有人变更时完整回滚且无部分提交")
    void matrix6_multiSeatFailureRollbacksAndMyReservationsJoinProjection() {
        List<Long> threeSeats = seatIds.subList(0, 3);
        ReservationResponse reserved = reserve(userA, threeSeats);
        PaymentRequest req = new PaymentRequest(reserved.groupId(), 3000L, concert.getId());

        // Verify 4-table JOIN projection for getMyReservations
        List<MyReservationResponse> myReservations = reservationService.getMyReservations(userA.getId());
        assertThat(myReservations).hasSize(3);
        assertThat(myReservations).extracting(MyReservationResponse::concertTitle).containsOnly(concert.getTitle());
        assertThat(myReservations).extracting(MyReservationResponse::seatNo).containsExactlyInAnyOrder(1, 2, 3);

        // 1) Balance short by 1 (2999 < 3000)
        jdbc.update("UPDATE users SET balance = 2999 WHERE id = ?", userA.getId());
        TurnstileException exBalance = assertThrows(
                TurnstileException.class,
                () -> paymentService.processPayment(userA.getId(), req)
        );
        assertThat(exBalance.getErrorCode()).isEqualTo(ErrorCode.INSUFFICIENT_BALANCE);
        assertNoPartialPaymentCommit(reserved.groupId(), threeSeats, 2999L, userA.getId());

        // 2) Restore balance to 10000, expire ONLY the 2nd seat
        jdbc.update("UPDATE users SET balance = 10000 WHERE id = ?", userA.getId());
        LocalDateTime originalExpiry = seats.findById(threeSeats.get(1)).orElseThrow().getHoldExpiresAt();
        jdbc.update("UPDATE seat SET hold_expires_at = ? WHERE id = ?", Timestamp.valueOf(now().minusSeconds(5)), threeSeats.get(1));

        TurnstileException exExpired = assertThrows(
                TurnstileException.class,
                () -> paymentService.processPayment(userA.getId(), req)
        );
        assertThat(exExpired.getErrorCode()).isEqualTo(ErrorCode.INVALID_SEAT_HOLD);
        assertNoPartialPaymentCommit(reserved.groupId(), threeSeats, 10000L, userA.getId());

        // 3) Restore 2nd seat expiry, change ONLY the 3rd seat holder to userB
        jdbc.update("UPDATE seat SET hold_expires_at = ? WHERE id = ?", Timestamp.valueOf(originalExpiry), threeSeats.get(1));
        jdbc.update("UPDATE seat SET hold_user_id = ? WHERE id = ?", userB.getId(), threeSeats.get(2));

        TurnstileException exHolder = assertThrows(
                TurnstileException.class,
                () -> paymentService.processPayment(userA.getId(), req)
        );
        assertThat(exHolder.getErrorCode()).isEqualTo(ErrorCode.INVALID_SEAT_HOLD);
        assertThat(payments.count()).isZero();
        assertThat(users.findById(userA.getId()).orElseThrow().getBalance()).isEqualTo(10000L);
        assertThat(reservations.findAllByGroupId(reserved.groupId()))
                .hasSize(3)
                .allMatch(r -> r.getStatus() == ReservationStatus.PENDING);
        assertThat(seats.findAllById(threeSeats)).allMatch(s -> s.getStatus() == SeatStatus.HOLD);
    }

    private void assertNoPartialPaymentCommit(String groupId, List<Long> groupSeats, long expectedBalance, Long expectedHolder) {
        assertThat(payments.count()).isZero();
        assertThat(users.findById(userA.getId()).orElseThrow().getBalance()).isEqualTo(expectedBalance);
        assertThat(reservations.findAllByGroupId(groupId))
                .hasSize(groupSeats.size())
                .allMatch(r -> r.getStatus() == ReservationStatus.PENDING);
        assertThat(seats.findAllById(groupSeats))
                .hasSize(groupSeats.size())
                .allMatch(s -> s.getStatus() == SeatStatus.HOLD && expectedHolder.equals(s.getHoldUserId()));
    }

    @RepeatedTest(10)
    @DisplayName("[Matrix-7] 到期释放与支付临界并发竞争：区分首轮结果与后续回收，严格禁止已扣款但座位被释放")
    void matrix7_expirationRecoveryRacingWithPaymentMaintainsGlobalConsistency(
            org.junit.jupiter.api.RepetitionInfo repetitionInfo
    ) throws Exception {
        List<Long> targetSeats = seatIds.subList(0, 2);
        ReservationResponse reserved = reserve(userA, targetSeats);
        PaymentRequest req = new PaymentRequest(reserved.groupId(), 2000L, concert.getId());

        // Alternate tight boundary offsets around expiration (+3ms vs -1ms) for random race stress;
        // deterministic both-winner ordering is additionally enforced in PaymentDeadlineAndDeterministicRaceIntegrationTest.
        LocalDateTime boundaryExpiry = (repetitionInfo.getCurrentRepetition() % 2 == 0)
                ? now().plusNanos(3_000_000)
                : now().minusNanos(1_000_000);
        jdbc.update(
                "UPDATE seat SET hold_expires_at = ? WHERE id IN (?, ?)",
                Timestamp.valueOf(boundaryExpiry),
                targetSeats.get(0),
                targetSeats.get(1)
        );

        SeatHoldScheduler realScheduler = new SeatHoldScheduler(seats, reservations, events);
        TransactionTemplate txTemplate = new TransactionTemplate(transactionManager);

        List<Object> raceOutcome = ConcurrentTestSupport.run(2, idx -> {
            try {
                if (idx == 0) {
                    return paymentService.processPayment(userA.getId(), req);
                } else {
                    txTemplate.executeWithoutResult(status -> realScheduler.recoverExpiredSeats());
                    return "RECOVERY_DONE";
                }
            } catch (TurnstileException e) {
                return e.getErrorCode();
            } catch (PessimisticLockingFailureException e) {
                return ErrorCode.CONCURRENCY_CONFLICT;
            }
        });

        assertThat(raceOutcome).hasSize(2);
        Object paymentResult = raceOutcome.get(0);
        Object recoveryResult = raceOutcome.get(1);

        assertThat(paymentResult).satisfiesAnyOf(
                r -> assertThat(r).isInstanceOf(PaymentResponse.class),
                r -> assertThat(r).isIn(ErrorCode.ALREADY_PAID, ErrorCode.INVALID_SEAT_HOLD, ErrorCode.CONCURRENCY_CONFLICT)
        );
        assertThat(recoveryResult).satisfiesAnyOf(
                r -> assertThat(r).isEqualTo("RECOVERY_DONE"),
                r -> assertThat(r).isEqualTo(ErrorCode.CONCURRENCY_CONFLICT)
        );

        // First-pass invariant verification immediately after the concurrent race (before any follow-up cleanup)
        long firstPassPayments = payments.count();
        long firstPassBalance = users.findById(userA.getId()).orElseThrow().getBalance();
        List<Reservation> firstPassReservations = reservations.findAllByGroupId(reserved.groupId());
        List<Seat> firstPassSeats = seats.findAllById(targetSeats);

        System.out.printf(
                "MATRIX7_RACE round=%d paymentResult=%s recoveryResult=%s firstPass=balance:%d,payments:%d,res:%s,seats:%s%n",
                repetitionInfo.getCurrentRepetition(),
                paymentResult instanceof PaymentResponse ? "PAID" : paymentResult,
                recoveryResult,
                firstPassBalance,
                firstPassPayments,
                firstPassReservations.stream().map(Reservation::getStatus).toList(),
                firstPassSeats.stream().map(Seat::getStatus).toList()
        );

        if (paymentResult instanceof PaymentResponse) {
            // Invariant Branch A: Payment committed -> balance deducted once, ALL seats SOLD, ALL reservations PAID
            assertThat(firstPassPayments).isEqualTo(1L);
            assertThat(firstPassBalance).isEqualTo(8000L);
            assertThat(firstPassReservations).hasSize(2).allMatch(r -> r.getStatus() == ReservationStatus.PAID);
            assertThat(firstPassSeats).hasSize(2).allMatch(s -> s.getStatus() == SeatStatus.SOLD);

            // Follow-up recovery pass must be a no-op on PAID/SOLD rows
            txTemplate.executeWithoutResult(status -> realScheduler.recoverExpiredSeats());
            assertThat(seats.findAllById(targetSeats)).allMatch(s -> s.getStatus() == SeatStatus.SOLD);
            assertThat(reservations.findAllByGroupId(reserved.groupId())).allMatch(r -> r.getStatus() == ReservationStatus.PAID);
        } else {
            // Invariant Branch B: Payment did NOT commit -> ZERO balance deducted, ZERO payment rows
            assertThat(firstPassPayments).isZero();
            assertThat(firstPassBalance).isEqualTo(10000L);
            assertThat(firstPassSeats).noneMatch(s -> s.getStatus() == SeatStatus.SOLD);
            assertThat(firstPassReservations).noneMatch(r -> r.getStatus() == ReservationStatus.PAID);

            if (paymentResult == ErrorCode.ALREADY_PAID && "RECOVERY_DONE".equals(recoveryResult)) {
                // Recovery already committed first -> rows must already be EXPIRED / AVAILABLE without a second pass
                assertThat(firstPassSeats).allMatch(s -> s.getStatus() == SeatStatus.AVAILABLE
                        && s.getHoldUserId() == null && s.getHoldExpiresAt() == null);
                assertThat(firstPassReservations).allMatch(r -> r.getStatus() == ReservationStatus.EXPIRED);
            } else {
                // Payment rejected on deadline (P007) or lock conflict (P004) before recovery expired the hold:
                // verify a subsequent recovery pass cleanly reclaims the seats without money loss
                jdbc.update(
                        "UPDATE seat SET hold_expires_at = ? WHERE id IN (?, ?) AND status = 'HOLD'",
                        Timestamp.valueOf(now().minusSeconds(1)),
                        targetSeats.get(0),
                        targetSeats.get(1)
                );
                txTemplate.executeWithoutResult(status -> realScheduler.recoverExpiredSeats());
                assertThat(seats.findAllById(targetSeats))
                        .allMatch(s -> s.getStatus() == SeatStatus.AVAILABLE
                                && s.getHoldUserId() == null
                                && s.getHoldExpiresAt() == null);
                assertThat(reservations.findAllByGroupId(reserved.groupId()))
                        .allMatch(r -> r.getStatus() == ReservationStatus.EXPIRED);
            }
        }
    }

    @Test
    @DisplayName("[Matrix-8] Concert 实体 Redis 缓存命中反序列化正常，且锁座失败回滚绝不误删已有座位表缓存")
    void matrix8_concertEntityRedisCacheHitAndReservationRollbackPreservesSeatCache() {
        // 1) Verify @Cacheable("concert:info") hits Redis on 2nd read and deserializes MyBatis-Plus Concert entity cleanly
        String concertCacheKey = "concert:info:" + concert.getId();
        redis.delete(concertCacheKey);
        clearInvocations(concertMapper);

        Concert firstRead = concerts.findById(concert.getId()).orElseThrow();
        Concert secondRead = concerts.findById(concert.getId()).orElseThrow();

        assertThat(firstRead.getTitle()).isEqualTo(concert.getTitle());
        assertThat(secondRead.getId()).isEqualTo(concert.getId());
        assertThat(secondRead.getTicketingStartAt()).isEqualTo(firstRead.getTicketingStartAt());
        assertThat(redis.hasKey(concertCacheKey)).isTrue();
        verify(concertMapper, times(1)).selectById(concert.getId());

        // 2) Verify failed reservation rollback does NOT evict seat cache (AFTER_COMMIT guarantee)
        String seatCacheKey = SeatCacheKeys.seats(schedule.getId());
        reserve(userA, List.of(seatIds.getFirst()));
        concertService.getSeats(schedule.getId());
        redis.expire(seatCacheKey, Duration.ofSeconds(30));
        String cachedBefore = redis.opsForValue().get(seatCacheKey);
        assertThat(cachedBefore).isNotBlank();

        activate(userB);
        TurnstileException conflict = assertThrows(
                TurnstileException.class,
                () -> reservationService.reserveSeats(
                        userB.getId(),
                        new ReservationRequest(concert.getId(), List.of(seatIds.getFirst()))
                )
        );
        assertThat(conflict.getErrorCode()).isEqualTo(ErrorCode.SEAT_ALREADY_HELD);
        assertThat(redis.opsForValue().get(seatCacheKey)).isEqualTo(cachedBefore);
    }
}
