package com.turnstile.backend.domain.user;

import com.turnstile.backend.domain.auth.dto.LoginRequest;
import com.turnstile.backend.domain.auth.service.AuthService;
import com.turnstile.backend.domain.queue.scheduler.QueueScheduler;
import com.turnstile.backend.domain.reservation.scheduler.ReservationCleanupScheduler;
import com.turnstile.backend.domain.reservation.scheduler.SeatHoldScheduler;
import com.turnstile.backend.domain.user.entity.User;
import com.turnstile.backend.domain.user.repository.UserRepository;
import com.turnstile.backend.domain.user.service.UserService;
import com.turnstile.backend.global.exception.ErrorCode;
import com.turnstile.backend.global.exception.TurnstileException;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cache.CacheManager;
import org.springframework.data.redis.core.StringRedisTemplate;
import com.turnstile.backend.support.IsolatedIntegrationTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.function.LongSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 验证用户余额基于数据库的一致性及并发扣减/充值场景的集成测试。
 */
@SpringBootTest
@Timeout(90)
class UserBalanceConsistencyTest extends IsolatedIntegrationTest {

    @Autowired UserRepository users;
    @Autowired UserService userService;
    @Autowired AuthService authService;
    @Autowired StringRedisTemplate redis;
    @Autowired CacheManager cacheManager;
    @Autowired PlatformTransactionManager transactionManager;

    @MockitoBean SeatHoldScheduler seatHoldScheduler;
    @MockitoBean ReservationCleanupScheduler reservationCleanupScheduler;
    @MockitoBean QueueScheduler queueScheduler;

    private User user;
    private String legacyKey;

    @BeforeEach
    void prepare() {
        // 创建测试用户并初始化既有缓存键
        user = users.save(User.builder()
                .username("user-" + UUID.randomUUID())
                .name("잔액 검증")
                .balance(10000L)
                .build());

        legacyKey = "user:info:" + user.getUsername();
        redis.delete(legacyKey);
    }

    @AfterEach
    void cleanup() {
        if (legacyKey != null) {
            redis.delete(legacyKey);
        }
        if (user != null) {
            users.deleteById(user.getId());
        }
    }

    @Test
    @DisplayName("登录及余额变更时，不应引用或重建历史缓存，而应以数据库值为准返回")
    void should_use_database_without_recreating_cache_on_login_and_balance_changes() {
        // given: 预先向 Redis 写入历史缓存键
        redis.opsForValue().set(legacyKey, "legacy-cache-marker");

        // when & then: 验证登录、充值、扣减时不使用缓存，并以数据库为准返回最新余额
        assertThat(cacheManager.getCache("user:info")).isNull();
        assertThat(loginBalance()).isEqualTo(10000L);

        assertThat(userService.chargeBalance(user.getId(), 2000L)).isEqualTo(12000L);
        assertThat(loginBalance()).isEqualTo(12000L);
        assertThat(userService.getBalance(user.getId())).isEqualTo(12000L);

        assertThat(userService.deductBalance(user.getId(), 3000L)).isEqualTo(9000L);
        assertThat(loginBalance()).isEqualTo(9000L);
        assertThat(userService.getBalance(user.getId())).isEqualTo(9000L);

        assertThat(redis.opsForValue().get(legacyKey)).isEqualTo("legacy-cache-marker");

        // 验证清理残留键后，登录及查询余额时不会重新生成缓存
        redis.delete(legacyKey);
        assertThat(loginBalance()).isEqualTo(9000L);
        assertThat(userService.getBalance(user.getId())).isEqualTo(9000L);
        assertThat(redis.hasKey(legacyKey)).isFalse();
    }

    @Test
    @DisplayName("并发余额扣减请求时，各事务顺序生效的结果应与最终数据库余额一致")
    void should_return_consistent_balances_on_concurrent_deductions() throws Exception {
        List<Long> results = race(
                () -> userService.deductBalance(user.getId(), 3000L),
                () -> userService.deductBalance(user.getId(), 5000L)
        );

        // then: 验证按执行顺序各事务返回的余额及最终 DB 余额(2000)一致
        assertThat(
                results.equals(List.of(7000L, 2000L)) || results.equals(List.of(2000L, 5000L))
        ).isTrue();

        assertThat(userService.getBalance(user.getId())).isEqualTo(2000L);
        assertThat(loginBalance()).isEqualTo(2000L);
    }

    @Test
    @DisplayName("并发余额充值与扣减请求时，各事务生效结果应与最终数据库余额一致")
    void should_return_consistent_balances_on_concurrent_charge_and_deduction() throws Exception {
        // when: 并发执行 2000 充值与 3000 扣减事务
        List<Long> results = race(
                () -> userService.chargeBalance(user.getId(), 2000L),
                () -> userService.deductBalance(user.getId(), 3000L)
        );

        // then: 验证按执行顺序各事务返回的余额及最终 DB 余额(9000)一致
        assertThat(
                results.equals(List.of(12000L, 9000L)) || results.equals(List.of(9000L, 7000L))
        ).isTrue();

        assertThat(userService.getBalance(user.getId())).isEqualTo(9000L);
        assertThat(loginBalance()).isEqualTo(9000L);
    }

    @Test
    @DisplayName("余额不足时发起扣减请求，应抛出 INSUFFICIENT_BALANCE 异常且保持原有余额不变")
    void insufficientBalanceLeavesDatabaseUnchanged() {
        // when & then: 验证扣减超过持有余额的金额时抛出异常且余额不变
        TurnstileException error = assertThrows(
                TurnstileException.class,
                () -> userService.deductBalance(user.getId(), 10001L)
        );

        assertThat(error.getErrorCode()).isEqualTo(ErrorCode.INSUFFICIENT_BALANCE);
        assertThat(userService.getBalance(user.getId())).isEqualTo(10000L);
        assertThat(loginBalance()).isEqualTo(10000L);
    }

    private Long loginBalance() {
        return authService.login(new LoginRequest(user.getUsername())).balance();
    }

    private List<Long> race(LongSupplier first, LongSupplier second) throws Exception {
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);

        try {
            Future<Long> firstResult = executor.submit(
                    () -> runAfterInitialRead(first, ready, start)
            );
            Future<Long> secondResult = executor.submit(
                    () -> runAfterInitialRead(second, ready, start)
            );

            if (!ready.await(5, TimeUnit.SECONDS)) {
                start.countDown();
                firstResult.get(15, TimeUnit.SECONDS);
                secondResult.get(15, TimeUnit.SECONDS);
                throw new AssertionError("두 트랜잭션의 초기 조회 대기 실패");
            }

            start.countDown();

            return List.of(
                    firstResult.get(15, TimeUnit.SECONDS),
                    secondResult.get(15, TimeUnit.SECONDS)
            );
        } finally {
            start.countDown();
            executor.shutdownNow();
        }
    }

    private Long runAfterInitialRead(
            LongSupplier operation,
            CountDownLatch ready,
            CountDownLatch start
    ) {
        TransactionTemplate transaction =
                new TransactionTemplate(transactionManager);

        return transaction.execute(status -> {
            // 在更新前通过初始余额查询预加载一级持久化上下文状态
            assertThat(users.findById(user.getId()).orElseThrow().getBalance()).isEqualTo(10000L);

            ready.countDown();

            try {
                if (!start.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("동시 갱신 시작 대기 실패");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("동시 갱신 대기 중 인터럽트", e);
            }

            return operation.getAsLong();
        });
    }
}