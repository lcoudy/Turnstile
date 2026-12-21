package com.turnstile.backend.domain.queue.event;

import com.turnstile.backend.domain.queue.repository.QueueRedisRepository;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 监听队列领域相关事件并执行异步/延迟处理的监听器。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class QueueEventListener {

    private final QueueRedisRepository queueRedisRepository;
    private final MeterRegistry meterRegistry;

    /**
     * 仅在支付事务成功提交后执行，将用户从活跃队列中移除。
     * 从结构上防止事务回滚时用户被误踢出队列，并将后置处理失败进行隔离，避免影响已确定的数据库事务。
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onTicketingCompleted(UserTicketingCompletedEvent event) {
        Timer.Sample sample = Timer.start(meterRegistry);

        try {
            queueRedisRepository.removeActiveUser(
                    String.valueOf(event.concertId()),
                    String.valueOf(event.userId())
            );

            log.info("[Queue] Evict Active User | Success (concertId: {}, userId: {})", event.concertId(), event.userId());
        } catch (DataAccessException e) {
            // Redis 后置处理失败时记录指标并吞掉异常，以保护已提交的支付状态
            meterRegistry.counter(
                    "turnstile.post_commit.failures",
                    "operation", "queue_remove"
            ).increment();

            log.error("[Queue] Evict Active User | Fail - DB commit is unchanged (concertId: {}, userId: {})", event.concertId(), event.userId(), e);
        } finally {
            sample.stop(meterRegistry.timer(
                    "turnstile.post_commit.duration",
                    "operation", "queue_remove"
            ));
        }
    }
}