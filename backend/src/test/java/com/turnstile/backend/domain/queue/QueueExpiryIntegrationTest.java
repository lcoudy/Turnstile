package com.turnstile.backend.domain.queue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.turnstile.backend.domain.auth.enums.TokenType;
import com.turnstile.backend.domain.auth.provider.JwtProvider;
import com.turnstile.backend.domain.queue.repository.QueueRedisRepository;
import com.turnstile.backend.domain.queue.scheduler.QueueScheduler;
import com.turnstile.backend.domain.reservation.scheduler.ReservationCleanupScheduler;
import com.turnstile.backend.domain.reservation.scheduler.SeatHoldScheduler;
import com.turnstile.backend.support.IsolatedIntegrationTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Clock;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 验证基于基准时钟 (Clock) 的队列活跃状态过期判定、重新入队处理及定时调度器容量回收的集成测试。
 */
@SpringBootTest
@AutoConfigureMockMvc
@Timeout(90)
class QueueExpiryIntegrationTest extends IsolatedIntegrationTest {

    private static final String TRACKING = "queue:scheduler:active_concerts";

    @Autowired QueueRedisRepository queue;
    @Autowired StringRedisTemplate redis;
    @Autowired MockMvc mockMvc;
    @Autowired JwtProvider jwtProvider;
    @Autowired ObjectMapper objectMapper;

    @MockitoBean Clock clock;
    @MockitoBean QueueScheduler automaticQueueScheduler;
    @MockitoBean SeatHoldScheduler seatHoldScheduler;
    @MockitoBean ReservationCleanupScheduler reservationCleanupScheduler;

    private long now;
    private String concertId;
    private String activeKey;
    private String waitingKey;
    private String counterKey;
    private String capacityKey;

    @BeforeEach
    void prepare() {
        now = Instant.now().getEpochSecond();
        given(clock.instant()).willReturn(Instant.ofEpochSecond(now));

        concertId = String.valueOf(
                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE)
        );

        String prefix = "queue:concert:" + concertId;
        activeKey = prefix + ":active";
        waitingKey = prefix + ":waiting";
        counterKey = prefix + ":ticket_counter";
        capacityKey = prefix + ":capacity";
    }

    @AfterEach
    void cleanupOwnKeys() {
        if (activeKey != null) {
            redis.delete(List.of(
                    activeKey,
                    waitingKey,
                    counterKey,
                    capacityKey
            ));
            redis.opsForSet().remove(TRACKING, concertId);
        }
    }

    private String identityAuthorization() {
        return "Bearer " + jwtProvider.generateToken(
                1L,
                TokenType.IDENTITY
        );
    }

    private org.springframework.test.web.servlet.ResultActions
    getStatus() throws Exception {
        return mockMvc.perform(get("/api/v1/queue/status")
                .param("concertId", concertId)
                .header("Authorization", identityAuthorization()));
    }

    @ParameterizedTest
    @ValueSource(longs = {-1, 0, 120})
    @DisplayName("过期时间早于、等于或晚于当前时刻时，应正确判断活跃状态并决定是否签发令牌")
    void should_validate_active_status_by_score_boundary(long offset) throws Exception {
        // given: 以相对基准时间偏移 offset 的过期时间 (Score) 注册至活跃 ZSet
        long expiry = now + offset;
        redis.opsForZSet().add(activeKey, "1", expiry);

        // when: 判定活跃状态并调用状态查询 API
        assertThat(queue.isActiveUser(concertId, "1")).isEqualTo(offset > 0);

        var response = getStatus().andExpect(status().isOk());

        // then: 仅当过期时间晚于当前时刻时才返回 ACTIVE 并签发 QUEUE 令牌，否则返回 INVALID 并保留 Redis 键
        if (offset > 0) {
            var result = response
                    .andExpect(jsonPath("$.status").value("ACTIVE"))
                    .andReturn();

            String token = objectMapper.readTree(
                    result.getResponse().getContentAsString()
            ).path("accessToken").asText();

            var claims = jwtProvider.parseClaims(token);

            assertThat(claims.getExpiration().getTime()).isEqualTo(expiry * 1000);
            assertThat(claims.get("type", String.class)).isEqualTo("QUEUE");
        } else {
            response
                    .andExpect(jsonPath("$.status").value("INVALID"))
                    .andExpect(jsonPath("$.accessToken").doesNotHaveJsonPath());

            // 仅执行逻辑过期判定，不进行物理删除
            assertThat(redis.opsForZSet().score(activeKey, "1")).isEqualTo((double) expiry);
        }
    }

    @Test
    @DisplayName("既不在活跃队列也不在等待队列的用户应返回 INVALID 状态")
    void should_return_invalid_when_member_is_absent() throws Exception {
        // when & then: 验证查询未注册用户状态时返回 200 (INVALID) 响应且不签发令牌
        assertThat(queue.isActiveUser(concertId, "1")).isFalse();

        getStatus()
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INVALID"))
                .andExpect(jsonPath("$.accessToken").doesNotHaveJsonPath());
    }

    @Test
    @DisplayName("活跃状态已过期但仍存在于等待队列中的用户应返回 WAITING 状态与队列位置")
    void should_fall_back_to_waiting_when_active_is_expired() throws Exception {
        // given: 同时写入已过期的活跃 ZSet 成员和有效的等待队列 ZSet 成员
        redis.opsForZSet().add(activeKey, "1", now - 1);
        redis.opsForZSet().add(waitingKey, "1", 7);

        // when & then: 验证查询状态时忽略过期活跃状态，返回 WAITING 状态及排队位置 (0)
        getStatus()
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WAITING"))
                .andExpect(jsonPath("$.rank").value(0))
                .andExpect(jsonPath("$.accessToken").doesNotHaveJsonPath());
    }

    @ParameterizedTest
    @ValueSource(longs = {-1, 0})
    @DisplayName("活跃状态已过期的用户重新进入队列时，应移除原有过期成员并分配新的排队号")
    void should_rejoin_waiting_queue_when_active_entry_is_expired(long offset) {
        // given: 向活跃用户 ZSet 添加过期时间早于或等于当前时刻的成员
        redis.opsForZSet().add(activeKey, "1", now + offset);

        // when: 执行进入队列
        Long ticket = queue.enterQueue(concertId, "1");

        // then: 验证分配的排队号为正数，过期成员已从活跃集合移除，演唱会已加入调度器跟踪集合
        assertThat(ticket).isPositive();
        assertThat(redis.opsForZSet().score(activeKey, "1")).isNull();
        assertThat(queue.getWaitingRank(concertId, "1")).isZero();
        assertThat(redis.opsForSet().isMember(TRACKING, concertId)).isTrue();
    }

    @Test
    @DisplayName("保持有效活跃状态的用户重新入队时，应保留原过期时间并返回 -1")
    void should_retain_expiry_and_restore_tracking_for_live_active_entry() {
        // given: 注册具有有效未来过期时间的活跃 ZSet 成员
        redis.opsForZSet().add(activeKey, "1", now + 120);

        // when & then: 验证进入队列返回 -1、保留原过期时间并恢复定时调度器追踪对象
        assertThat(queue.enterQueue(concertId, "1")).isEqualTo(-1L);
        assertThat(redis.opsForZSet().score(activeKey, "1")).isEqualTo((double) (now + 120));
        assertThat(queue.getWaitingRank(concertId, "1")).isNull();
        assertThat(redis.opsForSet().isMember(TRACKING, concertId)).isTrue();
    }

    @Test
    @DisplayName("定时调度器处理准入时，应在计算可用名额前先移除已过期的活跃用户以释放空位")
    void should_remove_expired_users_before_counting_capacity_on_admission() {
        // given: 设置最大容量 2 人中 1 人已过期、1 人有效，并让 1 名新排队用户入队
        redis.opsForZSet().add(activeKey, "expired", now);
        redis.opsForZSet().add(activeKey, "2", now + 120);
        redis.opsForValue().set(capacityKey, "2");

        queue.enterQueue(concertId, "3");

        SimpleMeterRegistry metrics = new SimpleMeterRegistry();

        try {
            QueueScheduler scheduler = new QueueScheduler(
                    queue,
                    metrics,
                    clock
            );

            ReflectionTestUtils.setField(scheduler, "admissionBatchSize", 10L);
            ReflectionTestUtils.setField(scheduler, "expirationTime", 300L);

            // when: 执行定时调度器准入流转逻辑
            scheduler.scheduleAdmission();
        } finally {
            metrics.close();
        }

        // then: 验证移除过期用户、保留原有效用户及新排队用户晋升至活跃队列
        assertThat(redis.opsForZSet().score(activeKey, "expired")).isNull();
        assertThat(redis.opsForZSet().score(activeKey, "2")).isEqualTo((double) (now + 120));
        assertThat(redis.opsForZSet().score(activeKey, "3")).isEqualTo((double) (now + 300));
        assertThat(queue.getActiveUserCount(concertId)).isEqualTo(2);
        assertThat(queue.getWaitingRank(concertId, "3")).isNull();
    }

    @Test
    @DisplayName("清理过期用户后若等待队列与活跃队列均为空，应移出定时调度器追踪并在新用户入队时重新激活")
    void should_cleanup_tracking_and_reactivate_on_new_entry() {
        // given: 仅存在 1 名已过期活跃用户且演唱会已注册在定时调度器追踪集合中的状态
        redis.opsForZSet().add(activeKey, "expired", now);
        redis.opsForSet().add(TRACKING, concertId);

        // when: 执行队列流转时，清理过期用户后对空演唱会执行自动清理 (Self-Cleanup)
        assertThat(queue.transitionQueue(concertId, 1, 1, now + 300)).isEmpty();

        // then: 验证已从定时调度器追踪集合中移除
        assertThat(redis.opsForSet().isMember(TRACKING, concertId)).isFalse();

        // when: 新用户进入队列后再次执行流转
        queue.enterQueue(concertId, "1");

        // then: 验证定时调度器追踪重新激活及新用户流转为活跃状态
        assertThat(redis.opsForSet().isMember(TRACKING, concertId)).isTrue();
        assertThat(queue.transitionQueue(concertId, 1, 1, now + 300)).containsExactly("1");
        assertThat(queue.isActiveUser(concertId, "1")).isTrue();
    }

    @Test
    @DisplayName("使用已过期的 QUEUE 令牌请求受保护 API 时应返回 401 错误")
    void should_return_401_when_queue_jwt_is_expired() throws Exception {
        // given: 生成早于基准时间 1 秒过期的 QUEUE 令牌
        String token = jwtProvider.generateToken(
                1L,
                TokenType.QUEUE,
                Date.from(Instant.ofEpochSecond(now - 1))
        );

        // when & then: 验证使用过期 QUEUE 令牌调用座位查询 API 时返回 401 (A002) 响应
        mockMvc.perform(get("/api/v1/schedules/1/seats")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("A002"));
    }
}