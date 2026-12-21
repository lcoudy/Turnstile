package com.turnstile.backend.domain.queue;

import com.turnstile.backend.domain.queue.scheduler.QueueScheduler;
import com.turnstile.backend.support.DatabaseIntegrationTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证队列定时调度器的空位计算、准入流转与过期用户清理逻辑的集成测试。
 */
class QueueSchedulerTest extends DatabaseIntegrationTest {
    @Autowired Clock clock;

    @Test
    @DisplayName("定时调度器运行时应清理过期用户，并按动态容量的空位数放行队列用户准入")
    void cleanupAndAdmissionRespectConfiguredCapacity() {
        // given: 设置动态最大允许人数为 3 人
        redis.opsForSet().add("queue:scheduler:active_concerts", String.valueOf(concert.getId()));
        redis.opsForValue().set(queueKey("capacity"), "3");

        long now = Instant.now().getEpochSecond();

        // given: 已准入用户 2 人（其中 1 人已过期）
        redis.opsForZSet().add(queueKey("active"), "99", now - 60); // 已过期
        redis.opsForZSet().add(queueKey("active"), "100", now + 120); // 保留

        // given: 队列排队用户 5 人
        for (int i = 1; i <= 5; i++) redis.opsForZSet().add(queueKey("waiting"), String.valueOf(i), i);

        SimpleMeterRegistry metrics = new SimpleMeterRegistry();
        try {
            var scheduler = new QueueScheduler(queue, metrics, clock);
            ReflectionTestUtils.setField(scheduler, "admissionBatchSize", 100L);
            ReflectionTestUtils.setField(scheduler, "expirationTime", 300L);

            // when: 执行清理定时调度器 (Cleanup) 与准入定时调度器 (Admission)
            scheduler.scheduleCleanup();
            scheduler.scheduleAdmission();

            // then: 验证按最大容量 3 人准确保留及准入
            assertThat(queue.getActiveUserCount(String.valueOf(concert.getId()))).isEqualTo(3);
            assertThat(redis.opsForZSet().score(queueKey("active"), "99")).isNull(); // 确认过期用户已删除
            assertThat(queue.getWaitingUserCount(String.valueOf(concert.getId()))).isEqualTo(3); // 5 人中 2 人已获准进入购票页
        } finally {
            metrics.close();
        }
    }
}