package com.turnstile.backend.domain.concert.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.turnstile.backend.domain.concert.dto.ConcertResponse;
import com.turnstile.backend.domain.concert.dto.ConcertScheduleResponse;
import com.turnstile.backend.domain.concert.dto.SeatListResponse;
import com.turnstile.backend.domain.concert.dto.SeatResponse;
import com.turnstile.backend.domain.concert.repository.ConcertRepository;
import com.turnstile.backend.domain.concert.repository.ConcertScheduleRepository;
import com.turnstile.backend.domain.concert.repository.SeatRepository;
import com.turnstile.backend.global.common.SeatCacheKeys;
import com.turnstile.backend.global.exception.ErrorCode;
import com.turnstile.backend.global.exception.TurnstileException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

/**
 * 负责演唱会、场次与座位信息查询的服务。
 * 为优化查询性能，采用积极的缓存策略。
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ConcertService {

    private final ConcertRepository concertRepository;
    private final ConcertScheduleRepository concertScheduleRepository;
    private final SeatRepository seatRepository;
    private final RedisTemplate<String, String> redisTemplate;
    private final ObjectMapper objectMapper;

    @Value("${seat-cache.ttl-seconds:60}")
    private long seatCacheTtlSeconds;

    // 仅当锁持有者令牌匹配时才安全释放锁的原子 Lua 脚本
    private static final RedisScript<Long> RELEASE_LOCK_SCRIPT =
            RedisScript.of("""
                    if redis.call('get', KEYS[1]) == ARGV[1] then
                        return redis.call('del', KEYS[1])
                    else
                        return 0
                    end
                    """, Long.class);

    /**
     * 查询所有可购票的演唱会列表。
     */
    @Cacheable(cacheNames = "concert:info", key = "'all'")
    public List<ConcertResponse> getConcerts() {
        log.info("[Concert] DB Query (Cache Miss) | Success (action: retrieve_all_concerts)");

        return concertRepository.findAll().stream()
                .map(ConcertResponse::from)
                .toList();
    }

    /**
     * 查询指定演唱会下的详细日程（场次）列表。
     * @param concertId 演唱会标识
     * @return 该演唱会的场次列表
     */
    @Cacheable(cacheNames = "concert:schedules", key = "#concertId")
    public List<ConcertScheduleResponse> getSchedules(Long concertId) {
        concertRepository.findById(concertId)
                .orElseThrow(() -> new TurnstileException(ErrorCode.CONCERT_NOT_FOUND));

        log.info("[Concert] DB Query (Cache Miss) | Success (action: retrieve_schedules, concertId: {})", concertId);

        return concertScheduleRepository.findAllByConcertId(concertId).stream()
                .map(ConcertScheduleResponse::from)
                .toList();
    }

    /**
     * 查询指定场次的全部座位状态列表。
     * @param scheduleId 场次标识
     * @return 该场次的座位状态列表
     */
    public SeatListResponse getSeats(Long scheduleId) {
        String cacheKey = SeatCacheKeys.seats(scheduleId);
        String lockKey = SeatCacheKeys.lock(scheduleId);

        // 第 1 阶段：优先查询 Redis 缓存层
        String cachedData = redisTemplate.opsForValue().get(cacheKey);
        if (cachedData != null) {
            try {
                return objectMapper.readValue(cachedData, SeatListResponse.class);
            } catch (JsonProcessingException e) {
                log.warn("[Concert] Cache Deserialization | Fail (scheduleId: {}, message: {})", scheduleId, e.getMessage());
            }
        }

        // 第 2 阶段：缓存未命中时尝试获取基于持有者标识令牌的分布式锁（Try-Lock），通过 SETNX 防止流量击穿至 DB
        String lockToken = UUID.randomUUID().toString();

        Boolean acquired = redisTemplate.opsForValue().setIfAbsent(
                lockKey,
                lockToken,
                Duration.ofSeconds(3)
        );

        if (Boolean.TRUE.equals(acquired)) {
            try {
                // 代表线程进入，执行单次校验并查询 DB
                concertScheduleRepository.findById(scheduleId)
                        .orElseThrow(
                                () -> new TurnstileException(ErrorCode.SCHEDULE_NOT_FOUND)
                        );
                log.info("[Concert] DB Query (Cache Miss) | Success (action: retrieve_seats, scheduleId: {})", scheduleId);

                List<SeatResponse> seats = seatRepository.findAllByScheduleId(scheduleId).stream()
                        .map(SeatResponse::from)
                        .toList();

                SeatListResponse response = new SeatListResponse(scheduleId, seats);

                // 查询结果立即序列化并写入 Redis 缓存
                redisTemplate.opsForValue().set(
                        cacheKey,
                        objectMapper.writeValueAsString(response),
                        Duration.ofSeconds(seatCacheTtlSeconds)
                );

                return response;
            } catch (JsonProcessingException e) {
                log.error("[Concert] Cache Serialization | Fail (scheduleId: {}, message: {})", scheduleId, e.getMessage());
                throw new TurnstileException(
                        ErrorCode.INTERNAL_SERVER_ERROR,
                        "좌석 캐시 직렬화에 실패했습니다."
                );
            } finally {
                try {
                    // 业务逻辑结束后立即执行防线，原子化释放仅属于自己的锁
                    redisTemplate.execute(
                            RELEASE_LOCK_SCRIPT,
                            List.of(lockKey),
                            lockToken
                    );
                } catch (DataAccessException e) {
                    // 即使释放失败，锁也会随 TTL 自动回收，且不覆盖原有结果或异常
                    log.warn("[Concert] Cache Lock Release | Fail (scheduleId: {})", scheduleId, e);
                }
            }
        }

        // 后续查询线程受阻时等待 50ms，随后重新读取代表线程写入的缓存数据
        try {
            Thread.sleep(50);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        String reCachedData = redisTemplate.opsForValue().get(cacheKey);
        if (reCachedData != null) {
            try {
                return objectMapper.readValue(reCachedData, SeatListResponse.class);
            } catch (JsonProcessingException e) {
                log.warn("[Concert] Retried Cache Deserialization | Fail (scheduleId: {}, message: {})", scheduleId, e.getMessage());
            }
        }

        // 达到竞态临界点时安全抛出 429 Too Many Requests 业务异常
        throw new TurnstileException(
                ErrorCode.TOO_MANY_REQUESTS,
                "조회 요청이 집중되었습니다. 잠시 후 다시 시도해주세요."
        );
    }
}