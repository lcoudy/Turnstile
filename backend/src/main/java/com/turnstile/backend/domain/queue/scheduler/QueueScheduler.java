package com.turnstile.backend.domain.queue.scheduler;

import com.turnstile.backend.domain.queue.repository.QueueRedisRepository;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.List;
import java.util.Set;

/**
 * 定期执行队列准入处理及过期用户清理的定时调度器。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class QueueScheduler {

    private final QueueRedisRepository queueRedisRepository;

    @Value("${queue.policy.admission-batch-size:100}")
    private long admissionBatchSize;

    @Value("${queue.policy.active-ttl-seconds:300}")
    private long expirationTime;

    private final MeterRegistry meterRegistry;
    private final Clock clock;

    /**
     * 定期遍历队列，若有空余名额则将排队用户转为活跃状态。
     */
    @Scheduled(fixedDelay = 1000) // 每 1 秒执行一次
    public void scheduleAdmission() {
        Set<String> activeConcerts = queueRedisRepository.getActiveConcerts();
        if (activeConcerts == null || activeConcerts.isEmpty()) {
            return;
        }

        long now = clock.instant().getEpochSecond();
        long expireScore = now + expirationTime;

        for (String concertIdStr : activeConcerts) {
            long maxCapacity = queueRedisRepository.getMaxActiveConfig(concertIdStr);

            List<String> enteredUsers = queueRedisRepository.transitionQueue(
                    concertIdStr,
                    maxCapacity,
                    admissionBatchSize,
                    expireScore,
                    now
            );

            if (enteredUsers != null && !enteredUsers.isEmpty()) {
                log.info("[Queue] Scheduler Transition | Success (concertId: {}, enteredCount: {})", concertIdStr, enteredUsers.size());

                // 监控：统计通过队列的用户数（累计递增）
                meterRegistry.counter("turnstile.queue.transition.count", "concertId", concertIdStr)
                        .increment(enteredUsers.size());
            }
        }
    }

    /**
     * 定期清理活跃状态中已超过有效时间的用户。
     */
    @Scheduled(fixedDelay = 10000) // 上一次清理任务完全结束后等待 10 秒
    public void scheduleCleanup() {
        Set<String> activeConcerts = queueRedisRepository.getActiveConcerts();
        if (activeConcerts == null || activeConcerts.isEmpty()) {
            return;
        }

        long now = clock.instant().getEpochSecond();

        for (String concertIdStr : activeConcerts) {
            // 每 10 秒批量删除已过期的活跃用户数据
            queueRedisRepository.removeExpiredActiveUsers(concertIdStr, now);
            log.debug("[Queue] Scheduler Cleanup | Executed (concertId: {})", concertIdStr);
        }
    }
}