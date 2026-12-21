package com.turnstile.backend.domain.queue;

import com.turnstile.backend.support.ConcurrentTestSupport;
import com.turnstile.backend.support.DatabaseIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 在大规模并发请求环境下验证通过 Lua 脚本进入队列原子性的集成测试。
 */
class QueueConcurrencyTest extends DatabaseIntegrationTest {

    @Test
    @DisplayName("1000 人同时入队时，应全部入队且排队号互不重复")
    void oneThousandConcurrentEntriesHaveUniqueRanksWithoutLoss() throws Exception {
        // when: 1000 个线程同时尝试进入队列
        var tickets = ConcurrentTestSupport.run(1000, index ->
                queue.enterQueue(String.valueOf(concert.getId()), String.valueOf(index + 1)));

        // then: 检查排队号计数器的值，确认分配的排队号没有重复
        assertThat(tickets).hasSize(1000).allMatch(ticket -> ticket > 0);
        assertThat(tickets.stream().distinct().count()).isEqualTo(1000);
        assertThat(redis.opsForValue().get(queueKey("ticket_counter"))).isEqualTo("1000");

        // then: 验证 WAITING 队列注册 1000 人且 ACTIVE 队列为空
        assertThat(queue.getWaitingUserCount(String.valueOf(concert.getId()))).isEqualTo(1000);
        assertThat(queue.getActiveUserCount(String.valueOf(concert.getId()))).isZero();

        // then: 验证定时调度器触发集合 (Set) 中目标演唱会已正常激活
        assertThat(redis.opsForSet().isMember("queue:scheduler:active_concerts", String.valueOf(concert.getId()))).isTrue();
    }
}