package com.turnstile.backend.domain.queue.event;

/**
 * 当用户的购票及支付事务成功完成时发布的事件对象。
 * 用于向队列领域传播业务完成状态，以归还活跃名额。
 */
public record UserTicketingCompletedEvent(
        Long concertId,
        Long userId
) {}