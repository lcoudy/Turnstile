package com.turnstile.backend.global.common;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class CacheEvictor {

    private final RedisTemplate<String, String> redisTemplate;

    /**
     * 立即删除指定场次的座位图缓存。
     * 在 Reservation (HOLD)、Payment (SOLD)、Scheduler (RELEASE) 时机调用。
     */
    public void evictSeatCache(Long scheduleId) {
        String key = SeatCacheKeys.seats(scheduleId);
        Boolean deleted = redisTemplate.delete(key);

        if (Boolean.TRUE.equals(deleted)) {
            log.info("[Global] Cache Eviction | Success (type: Seat, scheduleId: {})", scheduleId);
        } else if (Boolean.FALSE.equals(deleted)) {
            log.debug("[Global] Cache Eviction | Skip - Already absent (type: Seat, scheduleId: {})", scheduleId);
        } else {
            log.warn("[Global] Cache Eviction | Fail - No result from Redis (type: Seat, scheduleId: {})", scheduleId);
        }
    }
}