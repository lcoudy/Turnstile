package com.turnstile.backend.global;

import com.turnstile.backend.domain.payment.dto.PaymentRequest;
import com.turnstile.backend.domain.queue.event.UserTicketingCompletedEvent;
import com.turnstile.backend.global.event.SeatCacheEvictEvent;
import com.turnstile.backend.support.DatabaseIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证事务提交后事件(Spring ApplicationEvent)发布与 Redis 后处理成功路径的集成测试。
 */
@RecordApplicationEvents
class EventPublishingIntegrationTest extends DatabaseIntegrationTest {

    @Autowired ApplicationEvents recordedEvents; // 注入用于验证已收集的事件

    @Test
    @DisplayName("座位预约成功时，应正常发布 SeatCacheEvictEvent")
    void reservationPublishesSeatCacheEvent() {
        // when: 正常执行购票逻辑
        reserve(userA, List.of(seatIds.getFirst()));

        // then: 验证缓存失效事件不遗漏且恰好发布 1 次
        assertThat(recordedEvents.stream(SeatCacheEvictEvent.class).count()).isEqualTo(1);
    }

    @Test
    @DisplayName("支付完成时，应发布 UserTicketingCompletedEvent 与 SeatCacheEvictEvent，并将用户移出活跃队列")
    void successfulPaymentPublishesCompletionAndRemovesActiveUser() {
        // given: 确认已完成临时锁座且用户已进入活跃队列
        var reserved = reserve(userA, List.of(seatIds.getFirst()));
        assertThat(queue.isActiveUser(String.valueOf(concert.getId()), String.valueOf(userA.getId()))).isTrue();

        // when: 正常执行支付逻辑
        paymentService.processPayment(userA.getId(), new PaymentRequest(reserved.groupId(), 1000L, concert.getId()));

        // then: 验证已发布出队事件与缓存失效事件，且用户已从活跃队列中移除
        assertThat(recordedEvents.stream(UserTicketingCompletedEvent.class).count()).isEqualTo(1);
        assertThat(recordedEvents.stream(SeatCacheEvictEvent.class).count()).isEqualTo(2);
        assertThat(queue.isActiveUser(String.valueOf(concert.getId()), String.valueOf(userA.getId()))).isFalse();
    }
}