package com.turnstile.backend.global;

import com.turnstile.backend.domain.concert.entity.*;
import com.turnstile.backend.domain.concert.repository.*;
import com.turnstile.backend.domain.payment.dto.PaymentRequest;
import com.turnstile.backend.domain.reservation.dto.ReservationResponse;
import com.turnstile.backend.domain.reservation.entity.ReservationStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import com.turnstile.backend.support.ReservationPaymentTestSupport;

/**
 * 验证事务提交后执行的后处理事件（移出队列、座位缓存失效）的故障隔离及回滚时不执行策略的集成测试。
 */
class PostCommitEventIntegrationTest extends ReservationPaymentTestSupport {

    @Test
    @DisplayName("事务提交后即使 Redis 后处理（移出队列、缓存失效）失败，支付状态仍应正常保留，且重试请求应防止重复支付")
    void postCommitRedisFailuresKeepSuccessfulPayment() throws Exception {
        // given: 准备已临时锁定 2 个座位的状态
        ReservationResponse reserved = reserve(userA, seatIds.subList(0, 2));

        // 清除预约提交时执行的缓存后处理调用记录
        clearInvocations(queue, cacheEvictor);

        double queueFailuresBefore = postCommitFailureCount("queue_remove");
        double cacheFailuresBefore = postCommitFailureCount("seat_cache_evict");

        // 用在后处理边界注入延迟与异常的方式模拟实际网络故障
        doAnswer(invocation -> {
            Thread.sleep(200);
            throw new QueryTimeoutException("injected queue timeout");
        }).when(queue).removeActiveUser(anyString(), anyString());

        doThrow(new RedisConnectionFailureException(
                "injected cache connection failure"
        )).when(cacheEvictor).evictSeatCache(anyLong());

        PaymentRequest request = paymentRequest(reserved.groupId(), 2000L);

        String requestJson = objectMapper.writeValueAsString(request);

        // when: 调用支付 API 并测量响应耗时
        long started = System.nanoTime();

        mockMvc.perform(post("/api/v1/payments")
                        .header("Authorization", "Bearer " + reserved.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestJson))
                .andExpect(status().isOk());

        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);

        System.out.println("POST_COMMIT_HTTP_MS=" + elapsedMillis);

        // then: 按前端超时时间（5 秒）基准验证响应耗时
        assertThat(elapsedMillis).isLessThan(5000L);
        assertThat(elapsedMillis).isGreaterThanOrEqualTo(150L);

        // then: 验证支付记录已生成、余额已扣减，且预约 PAID 与座位 SOLD 状态保持不变
        assertThat(payments.count()).isEqualTo(1);
        assertThat(users.findById(userA.getId()).orElseThrow().getBalance()).isEqualTo(8000L);
        assertThat(reservations.findAll()).allMatch(r -> r.getStatus() == ReservationStatus.PAID);

        for (Long id : seatIds.subList(0, 2)) {
            assertThat(seats.findById(id).orElseThrow().getStatus()).isEqualTo(SeatStatus.SOLD);
        }

        // then: 验证后处理失败指标递增及处理器调用情况
        assertThat(postCommitFailureCount("queue_remove")).isEqualTo(queueFailuresBefore + 1);
        assertThat(postCommitFailureCount("seat_cache_evict")).isEqualTo(cacheFailuresBefore + 1);

        verify(queue).removeActiveUser(
                String.valueOf(concert.getId()),
                String.valueOf(userA.getId())
        );

        verify(cacheEvictor).evictSeatCache(anyLong());

        // when & then: 假设用户因未收到响应发起重试请求，验证防止重复扣款
        mockMvc.perform(post("/api/v1/payments")
                        .header("Authorization", "Bearer " + reserved.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestJson))
                .andExpect(status().isBadRequest());

        assertThat(payments.count()).isEqualTo(1);
        assertThat(users.findById(userA.getId()).orElseThrow().getBalance()).isEqualTo(8000L);

        // 验证重试请求时不会重复执行后处理处理器
        verify(queue, times(1)).removeActiveUser(anyString(), anyString());
        verify(cacheEvictor, times(1)).evictSeatCache(anyLong());
    }

    @Test
    @DisplayName("支付事务回滚时，不应执行提交后处理处理器")
    void rollbackDoesNotExecutePostCommitHandlers() throws Exception {
        // given: 临时锁定 2 个座位后，将余额修改为 0 以构造支付失败条件
        ReservationResponse reserved = reserve(userA, seatIds.subList(0, 2));

        clearInvocations(queue, cacheEvictor);

        double queueFailuresBefore = postCommitFailureCount("queue_remove");
        double cacheFailuresBefore = postCommitFailureCount("seat_cache_evict");

        jdbc.update("UPDATE users SET balance = 0 WHERE id = ?", userA.getId());

        // when: 在余额不足状态下调用支付 API
        mockMvc.perform(post("/api/v1/payments")
                        .header("Authorization", "Bearer " + reserved.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                paymentRequest(reserved.groupId(), 2000L))))
                .andExpect(status().isBadRequest());

        // then: 验证后处理处理器未执行且失败指标未变化
        verify(queue, never()).removeActiveUser(anyString(), anyString());
        verify(cacheEvictor, never()).evictSeatCache(anyLong());

        assertThat(postCommitFailureCount("queue_remove")).isEqualTo(queueFailuresBefore);
        assertThat(postCommitFailureCount("seat_cache_evict")).isEqualTo(cacheFailuresBefore);

        // then: 验证未生成支付记录，且预约(PENDING)、余额(0)、座位(HOLD)状态均已回滚
        assertThat(payments.count()).isZero();
        assertThat(reservations.findAll()).allMatch(r -> r.getStatus() == ReservationStatus.PENDING);
        assertThat(users.findById(userA.getId()).orElseThrow().getBalance()).isZero();

        for (Long id : seatIds.subList(0, 2)) {
            assertThat(seats.findById(id).orElseThrow().getStatus()).isEqualTo(SeatStatus.HOLD);
        }
    }
}