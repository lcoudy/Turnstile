package com.turnstile.backend.support;

import com.turnstile.backend.domain.concert.entity.*;
import com.turnstile.backend.domain.concert.repository.*;
import com.turnstile.backend.domain.payment.dto.PaymentRequest;
import com.turnstile.backend.domain.queue.repository.QueueRedisRepository;
import com.turnstile.backend.domain.reservation.dto.ReservationResponse;
import com.turnstile.backend.domain.reservation.entity.ReservationStatus;
import com.turnstile.backend.global.common.CacheEvictor;
import com.turnstile.backend.global.exception.ErrorCode;
import com.turnstile.backend.global.exception.TurnstileException;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import io.micrometer.core.instrument.Counter;
import static org.mockito.Mockito.*;
import java.util.List;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import com.turnstile.backend.support.DatabaseIntegrationTest;
import com.turnstile.backend.support.ConcurrentTestSupport;

/**
 * 为预约及支付集成测试提供公共 Mock 配置与并发竞态、回滚验证辅助方法的抽象基类。
 */
@SpringBootTest(properties = {
        "reservation.policy.hold-time-seconds=120",
        "reservation.policy.payment-ttl-seconds=120"
})
public abstract class ReservationPaymentTestSupport extends DatabaseIntegrationTest {
    // 用于聚焦 DB 一致性与 HTTP 验证并显式注入后处理故障的 Mock Bean
    @MockitoBean protected CacheEvictor cacheEvictor;
    @MockitoBean private QueueRedisRepository queueOverride;

    /**
     * 设置默认 Mock，使所有测试请求均通过队列活跃状态(ACTIVE)校验。
     */
    @BeforeEach
    void allowActiveUser() {
        given(queue.isActiveUser(anyString(), anyString())).willReturn(true);
    }

    /**
     * 基于当前测试演出创建支付请求 DTO。
     */
    protected PaymentRequest paymentRequest(String groupId, long amount) {
        return new PaymentRequest(groupId, amount, concert.getId());
    }

    /**
     * 并发执行两个任务，收集各自的返回值或抛出的业务异常错误码。
     */
    protected List<Object> race(Callable<?> first, Callable<?> second) throws Exception {
        return ConcurrentTestSupport.run(2, index -> {
            try {
                return (index == 0 ? first : second).call();
            } catch (TurnstileException e) {
                return e.getErrorCode();
            }
        });
    }

    /**
     * 验证支付失败时抛出预期异常，并且支付记录、余额、预约及座位状态均已回滚。
     */
    protected void assertPaymentRollback(
            ReservationResponse reserved,
            ErrorCode expected,
            long expectedBalance
    ) {
        TurnstileException error = assertThrows(
                TurnstileException.class,
                () -> paymentService.processPayment(
                        userA.getId(),
                        paymentRequest(reserved.groupId(), 2000L)
                )
        );

        assertThat(error.getErrorCode()).isEqualTo(expected);
        assertThat(payments.count()).isZero();
        assertThat(users.findById(userA.getId()).orElseThrow().getBalance()).isEqualTo(expectedBalance);
        assertThat(reservations.findAll()).allMatch(r -> r.getStatus() == ReservationStatus.PENDING);

        for (Long id : seatIds.subList(0, 2)) {
            assertThat(seats.findById(id).orElseThrow().getStatus())
                    .isEqualTo(SeatStatus.HOLD);
        }
    }

    /**
     * 查询指标中记录的指定操作类型的提交后处理失败次数。
     */
    protected double postCommitFailureCount(String operation) {
        Counter counter = meterRegistry
                .find("turnstile.post_commit.failures")
                .tag("operation", operation)
                .counter();

        return counter == null ? 0 : counter.count();
    }
}