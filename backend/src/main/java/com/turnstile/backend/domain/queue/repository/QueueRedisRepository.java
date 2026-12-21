package com.turnstile.backend.domain.queue.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Repository;

import java.time.Clock;
import java.util.List;
import java.util.Set;

/**
 * 利用 Redis 与 Lua 脚本负责队列状态原子变更与查询的仓储类。
 */
@Repository
@RequiredArgsConstructor
public class QueueRedisRepository {

    private final RedisTemplate<String, String> redisTemplate;
    private final RedisScript<Long> enterQueueScript;
    private final RedisScript<List<String>> transitionQueueScript;
    private final Clock clock;

    private static final String ACTIVE_CONCERTS_KEY = "queue:scheduler:active_concerts";

    /**
     * 执行 Lua 脚本将用户原子性地加入等待队列，并激活定时调度器触发器。
     * @return 排队号（若已处于活跃状态则返回 -1）
     */
    public Long enterQueue(String concertIdStr, String userIdStr) {
        String activeKey = "queue:concert:" + concertIdStr + ":active";
        String waitingKey = "queue:concert:" + concertIdStr + ":waiting";
        String counterKey = "queue:concert:" + concertIdStr + ":ticket_counter";

        return redisTemplate.execute(
                enterQueueScript,
                List.of(activeKey, waitingKey, counterKey, ACTIVE_CONCERTS_KEY),
                userIdStr,
                concertIdStr,
                String.valueOf(clock.instant().getEpochSecond())
        );
    }

    /**
     * 以当前基准时钟 (Clock) 的时间为准，将等待中的用户转为活跃（准入）状态。
     * @return 转为活跃状态的用户 ID 列表
     */
    public List<String> transitionQueue(
            String concertIdStr,
            long maxCapacity,
            long batchSize,
            long expireScore
    ) {
        return transitionQueue(
                concertIdStr,
                maxCapacity,
                batchSize,
                expireScore,
                clock.instant().getEpochSecond()
        );
    }

    /**
     * 根据允许的最大容量及每秒准入限额 (Batch Size)，清理过期的活跃用户并将等待中的用户转为活跃（准入）状态。
     * 若演唱会队列为空，则在 Lua 脚本内部自动将其移出调度器轮询目标 (Self-Cleanup)。
     * @return 转为活跃状态的用户 ID 列表
     */
    public List<String> transitionQueue(
            String concertIdStr,
            long maxCapacity,
            long batchSize,
            long expireScore,
            long nowEpochSeconds
    ) {
        String waitingKey = "queue:concert:" + concertIdStr + ":waiting";
        String activeKey = "queue:concert:" + concertIdStr + ":active";

        return redisTemplate.execute(
                transitionQueueScript,
                List.of(waitingKey, activeKey, ACTIVE_CONCERTS_KEY),
                String.valueOf(maxCapacity),
                String.valueOf(expireScore),
                String.valueOf(batchSize),
                concertIdStr,
                String.valueOf(nowEpochSeconds)
        );
    }

    /**
     * 查询队列中指定用户的当前排队位置。
     */
    public Long getWaitingRank(String concertIdStr, String userIdStr) {
        String waitingKey = "queue:concert:" + concertIdStr + ":waiting";
        return redisTemplate.opsForZSet().rank(waitingKey, userIdStr);
    }

    /**
     * 确认指定用户当前是否处于未过期的有效活跃（已准入）状态。
     */
    public boolean isActiveUser(String concertIdStr, String userIdStr) {
        return getActiveUserScore(concertIdStr, userIdStr) != null;
    }

    /**
     * 返回队列正在运行中的所有演唱会标识列表。
     */
    public Set<String> getActiveConcerts() {
        return redisTemplate.opsForSet().members(ACTIVE_CONCERTS_KEY);
    }

    /**
     * 批量删除已超过过期时间 (Score) 的活跃状态用户。
     */
    public void removeExpiredActiveUsers(String concertIdStr, long now) {
        String activeKey = "queue:concert:" + concertIdStr + ":active";
        redisTemplate.opsForZSet().removeRangeByScore(activeKey, 0, now);
    }

    /**
     * 查询最大并发允许人数 (Max Capacity) 的配置值。
     * 若无配置值，则返回默认值 5000 人。
     */
    public long getMaxActiveConfig(String concertIdStr) {
        String maxActiveConfigKey = "queue:concert:" + concertIdStr + ":capacity";
        String maxActiveStr = redisTemplate.opsForValue().get(maxActiveConfigKey);

        return (maxActiveStr != null) ? Long.parseLong(maxActiveStr) : 5000L;
    }

    /**
     * 查询当前处于有效活跃 (ACTIVE) 状态用户的过期时间戳 (Score)。
     * 若成员不存在或已过期则返回 null，不会直接删除该成员。
     */
    public Double getActiveUserScore(String concertIdStr, String userIdStr) {
        String activeKey = "queue:concert:" + concertIdStr + ":active";
        Double score = redisTemplate.opsForZSet().score(activeKey, userIdStr);
        long now = clock.instant().getEpochSecond();

        return score != null && score > now ? score : null;
    }

    /**
     * 将已完成支付等业务目标的用户立即从活跃队列中移除。
     * 用于缓解队列瓶颈并最大化流转率。
     */
    public void removeActiveUser(String concertIdStr, String userIdStr) {
        String activeKey = "queue:concert:" + concertIdStr + ":active";
        redisTemplate.opsForZSet().remove(activeKey, userIdStr);
    }

    /**
     * 查询指定演唱会当前处于排队中 (WAITING) 的用户数。
     */
    public long getWaitingUserCount(String concertIdStr) {
        String waitingKey = "queue:concert:" + concertIdStr + ":waiting";
        Long count = redisTemplate.opsForZSet().zCard(waitingKey);
        return count != null ? count : 0L;
    }

    /**
     * 查询指定演唱会当前已准入 (ACTIVE) 的用户数。
     */
    public long getActiveUserCount(String concertIdStr) {
        String activeKey = "queue:concert:" + concertIdStr + ":active";
        Long count = redisTemplate.opsForZSet().zCard(activeKey);
        return count != null ? count : 0L;
    }
}