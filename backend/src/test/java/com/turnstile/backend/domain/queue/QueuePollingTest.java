package com.turnstile.backend.domain.queue;

import com.turnstile.backend.domain.queue.service.QueueService;
import com.turnstile.backend.support.DatabaseIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证根据 Redis 数据状态返回队列轮询 (Polling) 响应的集成测试。
 */
class QueuePollingTest extends DatabaseIntegrationTest {
    @Autowired QueueService queueService;

    @Test
    @DisplayName("应根据 Redis 数据状态准确返回 ACTIVE、WAITING、INVALID 响应")
    void pollingReturnsActiveWaitingRankAndInvalid() {
        // given: 在 Redis 中预置排队/活跃用户
        redis.opsForZSet().add(queueKey("waiting"), "10", 1); // 排队第 1 位
        redis.opsForZSet().add(queueKey("waiting"), "20", 2); // 排队第 2 位
        redis.opsForZSet().add(queueKey("active"), "99", Instant.now().getEpochSecond() + 120); // 活跃

        // when & then 1: 已通过队列用户轮询 -> 验证返回 ACTIVE 及实际签发的 JWT 令牌
        var active = queueService.getQueueStatus(concert.getId(), 99L);
        assertThat(active.status()).isEqualTo("ACTIVE");
        assertThat(active.accessToken()).isNotBlank();

        // when & then 2: 队列中排队用户轮询 -> 验证返回 WAITING 且未签发令牌
        var waiting = queueService.getQueueStatus(concert.getId(), 20L);
        assertThat(waiting.status()).isEqualTo("WAITING");
        assertThat(waiting.rank()).isEqualTo(1L);
        assertThat(waiting.accessToken()).isNull();

        // when & then 3: 不在队列中的用户轮询 -> 验证返回 INVALID 且未签发令牌
        var invalid = queueService.getQueueStatus(concert.getId(), 777L);
        assertThat(invalid.status()).isEqualTo("INVALID");
        assertThat(invalid.rank()).isEqualTo(-1L);
        assertThat(invalid.accessToken()).isNull();
    }
}