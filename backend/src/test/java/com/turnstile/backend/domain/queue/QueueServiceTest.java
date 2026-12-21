package com.turnstile.backend.domain.queue;

import com.turnstile.backend.domain.auth.enums.TokenType;
import com.turnstile.backend.domain.auth.provider.JwtProvider;
import com.turnstile.backend.domain.concert.entity.Concert;
import com.turnstile.backend.domain.concert.repository.ConcertRepository;
import com.turnstile.backend.domain.concert.repository.ConcertScheduleRepository;
import com.turnstile.backend.domain.queue.dto.QueueEntryRequest;
import com.turnstile.backend.domain.queue.dto.QueueEntryResponse;
import com.turnstile.backend.domain.queue.dto.QueueStatusResponse;
import com.turnstile.backend.domain.queue.repository.QueueRedisRepository;
import com.turnstile.backend.domain.queue.service.QueueService;
import com.turnstile.backend.global.exception.ErrorCode;
import com.turnstile.backend.global.exception.TurnstileException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Date;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;

/**
 * 验证队列服务业务异常处理及令牌签发逻辑的单元测试。
 */
@ExtendWith(MockitoExtension.class)
class QueueServiceTest {

    @InjectMocks private QueueService queueService;

    @Mock private QueueRedisRepository queueRedisRepository;
    @Mock private ConcertRepository concertRepository;
    @Mock private ConcertScheduleRepository concertScheduleRepository;
    @Mock private JwtProvider jwtProvider;

    @Test
    @DisplayName("在开票时间前尝试进入队列时应抛出 TICKETING_NOT_OPEN 异常")
    void should_throw_exception_when_enter_queue_before_open_time() {
        // given: 设置明天开票的演唱会
        QueueEntryRequest request = new QueueEntryRequest(1L);
        Concert futureConcert = Concert.builder()
                .title("미래 콘서트")
                .ticketingStartAt(LocalDateTime.now().plusDays(1))
                .build();

        given(concertRepository.findById(1L)).willReturn(Optional.of(futureConcert));

        // when & then: 验证抛出 TurnstileException 及对应错误码
        TurnstileException exception = assertThrows(TurnstileException.class,
                () -> queueService.enterQueue(100L, request));
        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.TICKETING_NOT_OPEN);
    }

    @Test
    @DisplayName("ACTIVE 状态用户轮询时，应始终返回基于固定过期时间 (Score) 的同一令牌")
    void should_return_consistent_token_when_user_is_active() {
        // given: 设置活跃用户的固定时间戳 (Score) 及预期令牌
        Long concertId = 100L;
        Long userId = 1L;
        Double fixedScore = (double) (Instant.now().getEpochSecond() + 120);
        String expectedToken = "consistent-token";
        Date expectedDate = new Date(fixedScore.longValue() * 1000);

        given(queueRedisRepository.getActiveUserScore(String.valueOf(concertId), String.valueOf(userId))).willReturn(fixedScore);
        given(jwtProvider.generateToken(userId, TokenType.QUEUE, expectedDate)).willReturn(expectedToken);

        // when: 连续两次轮询查询状态
        QueueStatusResponse response1 = queueService.getQueueStatus(concertId, userId);
        QueueStatusResponse response2 = queueService.getQueueStatus(concertId, userId);

        // then: 验证签发相同令牌且状态为 ACTIVE
        assertThat(response1.status()).isEqualTo("ACTIVE");
        assertThat(response1.accessToken()).isEqualTo(expectedToken);
        assertThat(response2.accessToken()).isEqualTo(expectedToken);
    }

    @Test
    @DisplayName("已处于 ACTIVE 状态的用户再次调用进入队列 API 时，应保持原状态并返回队列位置 0")
    void should_return_active_status_and_rank_0_when_already_active_user_enters() {
        // given: 设置已开票的演唱会
        Long userId = 1L;
        Long concertId = 100L;
        QueueEntryRequest request = new QueueEntryRequest(concertId);

        Concert openedConcert = Concert.builder()
                .title("오픈된 콘서트")
                .ticketingStartAt(LocalDateTime.now().minusMinutes(10)) // 已过开票时间
                .build();

        given(concertRepository.findById(concertId)).willReturn(Optional.of(openedConcert));

        given(concertScheduleRepository.existsByConcertIdAndConcertDateAfter(eq(concertId), any(LocalDateTime.class))).willReturn(true);

        // Lua 脚本检测到用户已存在于 ACTIVE 队列中并返回 -1
        given(queueRedisRepository.enterQueue(String.valueOf(concertId), String.valueOf(userId)))
                .willReturn(-1L);

        // when: 重试进入队列
        QueueEntryResponse response = queueService.enterQueue(userId, request);

        // then: 不排至队列末尾，返回 ACTIVE 及队列位置 0 以便立即进入购票页
        assertThat(response.concertId()).isEqualTo(concertId);
        assertThat(response.status()).isEqualTo("ACTIVE");
        assertThat(response.rank()).isEqualTo(0L);
    }
}