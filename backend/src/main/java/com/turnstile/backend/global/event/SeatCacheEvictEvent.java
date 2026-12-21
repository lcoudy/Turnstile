package com.turnstile.backend.global.event;

/**
 * 当座位状态变更事务成功提交时，
 * 为使对应场次的座位图缓存失效而发布的事件对象。
 */
public record SeatCacheEvictEvent(
        Long scheduleId
) {}