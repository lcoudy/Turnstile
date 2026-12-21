package com.turnstile.backend.domain.concert;

import com.turnstile.backend.domain.concert.repository.ConcertRepository;
import com.turnstile.backend.domain.concert.repository.ConcertScheduleRepository;
import com.turnstile.backend.domain.concert.service.ConcertService;
import com.turnstile.backend.global.exception.ErrorCode;
import com.turnstile.backend.global.exception.TurnstileException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;

/**
 * 验证演唱会服务业务逻辑与资源校验异常处理的单元测试。
 */
@ExtendWith(MockitoExtension.class)
class ConcertServiceTest {

    @Mock private ConcertRepository concertRepository;
    @Mock private ConcertScheduleRepository concertScheduleRepository;
    @Mock private RedisTemplate<String, String> redisTemplate;
    @Mock private ValueOperations<String, String> valueOperations;

    @InjectMocks private ConcertService concertService;

    @Test
    @DisplayName("查询不存在的演唱会场次时应抛出 CONCERT_NOT_FOUND 异常")
    void should_throw_exception_when_concert_not_found() {
        // given: 设置不存在的演唱会标识符
        Long invalidConcertId = 999L;
        given(concertRepository.findById(invalidConcertId)).willReturn(Optional.empty());

        // when & then: 验证查询时抛出异常
        TurnstileException exception = assertThrows(TurnstileException.class,
                () -> concertService.getSchedules(invalidConcertId));
        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.CONCERT_NOT_FOUND);
    }

    @Test
    @DisplayName("查询不存在场次的座位时应抛出 SCHEDULE_NOT_FOUND 异常")
    void should_throw_exception_when_schedule_not_found() {
        // given: 设置不存在的场次标识符及 Redis 分布式锁获取 Mock
        Long invalidScheduleId = 999L;
        String cacheKey = "concert:schedule:" + invalidScheduleId + ":seats";
        String lockKey = "lock:concert:schedule:" + invalidScheduleId;

        given(redisTemplate.opsForValue()).willReturn(valueOperations);
        given(valueOperations.get(cacheKey)).willReturn(null);
        given(valueOperations.setIfAbsent(eq(lockKey), anyString(), any(Duration.class))).willReturn(true);
        given(concertScheduleRepository.findById(invalidScheduleId)).willReturn(Optional.empty());

        // when & then: 验证查询时抛出异常
        TurnstileException exception = assertThrows(TurnstileException.class,
                () -> concertService.getSeats(invalidScheduleId));
        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.SCHEDULE_NOT_FOUND);
    }
}