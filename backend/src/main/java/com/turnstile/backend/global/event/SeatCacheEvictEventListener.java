package com.turnstile.backend.global.event;

import com.turnstile.backend.global.common.CacheEvictor;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 按事务生命周期监听并处理缓存失效事件的监听器。
 * 负责保证数据库状态与 Redis 缓存之间的数据一致性。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SeatCacheEvictEventListener {

    private final CacheEvictor cacheEvictor;
    private final MeterRegistry meterRegistry;

    /**
     * 仅在事务成功提交后执行缓存失效操作。
     * 隔离异常并记录指标，防止后置处理失败传播到已确定的数据库事务。
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void handleSeatCacheEvict(SeatCacheEvictEvent event) {
        Timer.Sample sample = Timer.start(meterRegistry);

        try {
            // 延迟执行，防止事务回滚时因缓存被提前删除而引发的竞态条件 (Race Condition)
            cacheEvictor.evictSeatCache(event.scheduleId());

            log.info("[Global] Evict Seat Cache | Success (scheduleId: {})", event.scheduleId());
        } catch (DataAccessException e) {
            meterRegistry.counter(
                    "turnstile.post_commit.failures",
                    "operation", "seat_cache_evict"
            ).increment();

            log.error("[Global] Evict Seat Cache | Fail - DB commit is unchanged (scheduleId: {})", event.scheduleId(), e);
        } finally {
            sample.stop(meterRegistry.timer(
                    "turnstile.post_commit.duration",
                    "operation", "seat_cache_evict"
            ));
        }
    }
}