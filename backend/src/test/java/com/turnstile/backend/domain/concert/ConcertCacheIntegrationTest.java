package com.turnstile.backend.domain.concert;

import com.turnstile.backend.domain.concert.dto.SeatListResponse;
import com.turnstile.backend.domain.concert.entity.*;
import com.turnstile.backend.domain.concert.repository.*;
import com.turnstile.backend.domain.concert.service.ConcertService;
import com.turnstile.backend.domain.payment.dto.PaymentRequest;
import com.turnstile.backend.domain.payment.repository.PaymentRepository;
import com.turnstile.backend.domain.payment.service.PaymentService;
import com.turnstile.backend.domain.queue.repository.QueueRedisRepository;
import com.turnstile.backend.domain.reservation.dto.ReservationRequest;
import com.turnstile.backend.domain.reservation.dto.ReservationResponse;
import com.turnstile.backend.domain.reservation.entity.ReservationStatus;
import com.turnstile.backend.domain.reservation.repository.ReservationRepository;
import com.turnstile.backend.domain.reservation.scheduler.ReservationCleanupScheduler;
import com.turnstile.backend.domain.reservation.scheduler.SeatHoldScheduler;
import com.turnstile.backend.domain.reservation.service.ReservationService;
import com.turnstile.backend.domain.user.entity.User;
import com.turnstile.backend.domain.user.repository.UserRepository;
import com.turnstile.backend.global.common.SeatCacheKeys;
import com.turnstile.backend.global.exception.ErrorCode;
import com.turnstile.backend.global.exception.TurnstileException;
import com.turnstile.backend.domain.concert.mapper.SeatMapper;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import com.turnstile.backend.support.IsolatedIntegrationTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.*;

@SpringBootTest(properties = {
        "seat-cache.ttl-seconds=2"
})
@Timeout(90)
class ConcertCacheIntegrationTest extends IsolatedIntegrationTest {

    @Autowired ConcertService concertService;
    @Autowired ReservationService reservationService;
    @Autowired PaymentService paymentService;
    @Autowired ConcertRepository concerts;
    @Autowired ConcertScheduleRepository schedules;
    @Autowired UserRepository users;
    @Autowired ReservationRepository reservations;
    @Autowired PaymentRepository payments;
    @Autowired StringRedisTemplate redis;
    @Autowired JdbcTemplate jdbc;
    @Autowired ApplicationEventPublisher events;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired SeatMapper seatMapper;

    @MockitoSpyBean SeatRepository seats;
    @MockitoBean QueueRedisRepository queue;
    @MockitoBean SeatHoldScheduler automaticCleanup;
    @MockitoBean ReservationCleanupScheduler oldReservationCleanup;

    private User userA;
    private User userB;
    private Concert concert;
    private ConcertSchedule schedule;
    private Seat seat;
    private String cacheKey;
    private String lockKey;
    private String otherKey;

    @BeforeEach
    void prepare() {
        // 初始化现有数据及 Redis 键以实现测试隔离
        payments.deleteAllInBatch();
        reservations.deleteAllInBatch();
        seats.deleteAllInBatch();
        schedules.deleteAllInBatch();
        concerts.deleteAllInBatch();
        users.deleteAllInBatch();

        userA = users.save(User.builder().username("test-user-a").name("테스트 A").balance(10000L).build());
        userB = users.save(User.builder().username("test-user-b").name("테스트 B").balance(10000L).build());

        concert = concerts.save(Concert.builder()
                .title("캐시 통합 테스트 콘서트")
                .ticketingStartAt(LocalDateTime.now().minusDays(1))
                .build());

        schedule = schedules.save(ConcertSchedule.builder()
                .concertId(concert.getId())
                .concertDate(LocalDateTime.now().plusDays(1))
                .totalSeats(1)
                .build());

        cacheKey = SeatCacheKeys.seats(schedule.getId());
        lockKey = SeatCacheKeys.lock(schedule.getId());
        otherKey = SeatCacheKeys.seats(schedule.getId() + 100000L);

        redis.delete(List.of(cacheKey, lockKey, otherKey));

        seat = seats.save(Seat.builder()
                .scheduleId(schedule.getId())
                .seatNo(1)
                .price(1000L)
                .status(SeatStatus.AVAILABLE)
                .build());

        given(queue.isActiveUser(anyString(), anyString())).willReturn(true);
    }

    @AfterEach
    void clearOwnKeys() {
        if (cacheKey != null) {
            redis.delete(List.of(cacheKey, lockKey, otherKey));
        }
    }

    private ReservationResponse reserve(User user) {
        return reservationService.reserveSeats(
                user.getId(),
                new ReservationRequest(concert.getId(), List.of(seat.getId()))
        );
    }

    private String state() {
        return concertService.getSeats(schedule.getId()).seats().getFirst().status();
    }

    private void makeHoldExpired() {
        jdbc.update(
                "UPDATE seat SET hold_expires_at = ? WHERE id = ?",
                java.sql.Timestamp.valueOf(LocalDateTime.now().minusMinutes(1)),
                seat.getId()
        );
    }

    private void runRecovery(boolean rollback) {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        transaction.executeWithoutResult(status -> {
            // 禁用定时调度器自动执行，在显式事务内调用实际恢复方法
            new SeatHoldScheduler(seats, reservations, events).recoverExpiredSeats();

            if (rollback) {
                status.setRollbackOnly();
            }
        });
    }

    private void blockFirstSeatRead(
            CountDownLatch read,
            CountDownLatch release
    ) {
        AtomicBoolean first = new AtomicBoolean(true);

        doAnswer(invocation -> {
            Long scheduleId = invocation.getArgument(0);

            List<Seat> result = seatMapper.selectAllByScheduleId(scheduleId);

            if (first.compareAndSet(true, false)) {
                read.countDown();

                if (!release.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("조회 지연 해제 시간 초과");
                }
            }

            return result;
        }).when(seats).findAllByScheduleId(schedule.getId());
    }

    @Test
    @DisplayName("重复查询座位列表时应命中缓存，仅查询 DB 1 次并应用配置的 TTL")
    void should_hit_cache_and_apply_configured_ttl() {
        assertThat(state()).isEqualTo("AVAILABLE");
        assertThat(state()).isEqualTo("AVAILABLE");

        // then: 验证仅发生 1 次 DB 查询且应用了配置的 TTL（2 秒以内）
        verify(seats, times(1)).findAllByScheduleId(schedule.getId());

        Long ttl = redis.getExpire(cacheKey, TimeUnit.MILLISECONDS);

        assertThat(ttl).isNotNull().isPositive().isLessThanOrEqualTo(2000L);
    }

    @Test
    @DisplayName("锁定座位及完成支付时应仅使目标场次的缓存失效，并保留其他场次缓存")
    void should_evict_only_target_cache_on_hold_and_payment() {
        // given: 预先加载目标场次及其他场次缓存
        assertThat(state()).isEqualTo("AVAILABLE");
        redis.expire(cacheKey, Duration.ofSeconds(30));
        redis.opsForValue().set(otherKey, "other-schedule", Duration.ofSeconds(30));

        // when & then: 验证锁定座位时目标缓存失效、其他场次缓存保留且反映 HOLD 状态
        ReservationResponse reserved = reserve(userA);

        assertThat(redis.hasKey(cacheKey)).isFalse();
        assertThat(redis.opsForValue().get(otherKey)).isEqualTo("other-schedule");
        assertThat(state()).isEqualTo("HOLD");

        redis.expire(cacheKey, Duration.ofSeconds(30));

        // when & then: 验证完成支付时目标缓存失效、其他场次缓存保留且反映 SOLD 状态
        paymentService.processPayment(
                userA.getId(),
                new PaymentRequest(reserved.groupId(), 1000L, concert.getId())
        );

        assertThat(redis.hasKey(cacheKey)).isFalse();
        assertThat(redis.opsForValue().get(otherKey)).isEqualTo("other-schedule");
        assertThat(state()).isEqualTo("SOLD");
    }

    @Test
    @DisplayName("恢复已过期锁座的事务提交后，应重置座位状态并使缓存失效")
    void should_evict_cache_after_commit_when_recovering_expired_hold() {
        // given: 锁定座位后将锁座时间设为已过期
        reserve(userA);
        assertThat(state()).isEqualTo("HOLD");
        redis.expire(cacheKey, Duration.ofSeconds(30));

        makeHoldExpired();

        // when: 执行过期座位恢复并提交
        runRecovery(false);

        // then: 验证缓存失效、座位恢复为 AVAILABLE 且预约状态更新为 EXPIRED
        assertThat(redis.hasKey(cacheKey)).isFalse();
        assertThat(state()).isEqualTo("AVAILABLE");

        assertThat(reservations.findAll()).allMatch(r -> r.getStatus() == ReservationStatus.EXPIRED);
    }

    @Test
    @DisplayName("恢复过期座位的事务回滚时，原有缓存和锁座状态应保持不变")
    void should_keep_cache_and_hold_state_when_recovery_rolls_back() {
        // given: 锁定座位后使其过期并获取原有缓存值
        reserve(userA);
        assertThat(state()).isEqualTo("HOLD");
        redis.expire(cacheKey, Duration.ofSeconds(30));

        String before = redis.opsForValue().get(cacheKey);

        makeHoldExpired();

        // when: 执行过期座位恢复后强制回滚
        runRecovery(true);

        // then: 验证原有缓存数据、座位 HOLD 状态及预约 PENDING 状态保持不变
        assertThat(redis.opsForValue().get(cacheKey)).isEqualTo(before);

        assertThat(seats.findById(seat.getId()).orElseThrow().getStatus()).isEqualTo(SeatStatus.HOLD);

        assertThat(reservations.findAll()).allMatch(r -> r.getStatus() == ReservationStatus.PENDING);
    }

    @Test
    @DisplayName("分布式锁过期后延迟完成任务的原持有者不能释放他人的新锁")
    void should_not_delete_replacement_lock_by_expired_owner() throws Exception {
        // given: 配置首个查询线程在 DB 查询节点处阻塞延迟
        CountDownLatch read = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        blockFirstSeatRead(read, release);

        ExecutorService executor = Executors.newSingleThreadExecutor();

        try {
            Future<SeatListResponse> future =
                    executor.submit(() -> concertService.getSeats(schedule.getId()));

            if (!read.await(5, TimeUnit.SECONDS)) {
                // 若任务因异常终止则立即暴露真实原因
                future.get(1, TimeUnit.SECONDS);

                throw new AssertionError(
                        "좌석 조회 지연 지점에 도달하지 못했습니다."
                );
            }

            String firstToken = redis.opsForValue().get(lockKey);
            assertThat(firstToken).isNotBlank().isNotEqualTo("locked");

            // when: 等待原锁 TTL 过期后，由新持有者抢占同一键的锁并恢复原线程执行
            Thread.sleep(3200);

            assertThat(redis.opsForValue().setIfAbsent(
                    lockKey,
                    "replacement-owner",
                    Duration.ofSeconds(10)
            )).isTrue();

            release.countDown();
            future.get(5, TimeUnit.SECONDS);

            // then: 验证原持有者结束后，新持有者的锁令牌未被删除且保持不变
            assertThat(redis.opsForValue().get(lockKey)).isEqualTo("replacement-owner");
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    @DisplayName("即使延迟查询将旧状态回填缓存，DB 乐观校验仍应拦截重复锁座并在 TTL 过期后恢复最新状态")
    void should_reject_duplicate_hold_and_recover_from_stale_cache_refill() throws Exception {
        // given: 配置首个查询线程读取 AVAILABLE 状态后阻塞延迟
        CountDownLatch read = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        blockFirstSeatRead(read, release);

        ExecutorService executor = Executors.newSingleThreadExecutor();

        try {
            Future<SeatListResponse> future = executor.submit(() -> concertService.getSeats(schedule.getId()));

            if (!read.await(5, TimeUnit.SECONDS)) {
                // 若任务因异常终止则立即暴露真实原因
                future.get(1, TimeUnit.SECONDS);

                throw new AssertionError(
                        "좌석 조회 지연 지점에 도달하지 못했습니다."
                );
            }

            // 查询线程读取 AVAILABLE 后，先行预约立即提交并触发缓存失效
            reserve(userA);
            assertThat(redis.hasKey(cacheKey)).isFalse();

            // when: 恢复被延迟的查询线程，使其将旧的 AVAILABLE 列表回填至缓存
            release.countDown();

            assertThat(future.get(5, TimeUnit.SECONDS).seats().getFirst().status()).isEqualTo("AVAILABLE");

            assertThat(state()).isEqualTo("AVAILABLE");

            // then: 即使缓存显示为 AVAILABLE，验证实际 DB 条件更新阶段仍能拦截重复锁座
            TurnstileException error = assertThrows(
                    TurnstileException.class,
                    () -> reserve(userB)
            );

            assertThat(error.getErrorCode()).isEqualTo(ErrorCode.SEAT_ALREADY_HELD);
            assertThat(reservations.count()).isEqualTo(1);

            assertThat(seats.findById(seat.getId()).orElseThrow().getStatus()).isEqualTo(SeatStatus.HOLD);

            // then: 验证配置的短 TTL 过期后缓存被清除，并按 DB 状态正常恢复为 HOLD
            long started = System.nanoTime();
            long deadline = started + TimeUnit.SECONDS.toNanos(5);

            while (
                    Boolean.TRUE.equals(redis.hasKey(cacheKey))
                            && System.nanoTime() < deadline
            ) {
                Thread.sleep(50);
            }

            assertThat(redis.hasKey(cacheKey)).isFalse();
            assertThat(state()).isEqualTo("HOLD");

            long elapsed = TimeUnit.NANOSECONDS.toMillis(
                    System.nanoTime() - started
            );

            System.out.println("STALE_RECOVERY_MS=" + elapsed);
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }
}