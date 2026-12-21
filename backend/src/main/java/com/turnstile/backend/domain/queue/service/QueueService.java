package com.turnstile.backend.domain.queue.service;

import com.turnstile.backend.domain.auth.enums.TokenType;
import com.turnstile.backend.domain.auth.provider.JwtProvider;
import com.turnstile.backend.domain.concert.entity.Concert;
import com.turnstile.backend.domain.concert.repository.ConcertRepository;
import com.turnstile.backend.domain.concert.repository.ConcertScheduleRepository;
import com.turnstile.backend.domain.queue.repository.QueueRedisRepository;
import com.turnstile.backend.domain.queue.dto.QueueEntryRequest;
import com.turnstile.backend.domain.queue.dto.QueueEntryResponse;
import com.turnstile.backend.domain.queue.dto.QueueStatusResponse;
import com.turnstile.backend.global.exception.ErrorCode;
import com.turnstile.backend.global.exception.TurnstileException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Date;

/**
 * 处理演唱会进入队列及状态轮询业务逻辑的服务。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class QueueService {

    private final QueueRedisRepository queueRedisRepository;
    private final ConcertRepository concertRepository;
    private final ConcertScheduleRepository concertScheduleRepository;
    private final JwtProvider jwtProvider;

    /**
     * 将用户加入等待队列。若尚未开放购票或演唱会不存在，则抛出异常。
     * @param userId 进入队列的用户 ID
     * @param request 进入队列请求信息
     * @return 队列状态及当前队列位置
     */
    public QueueEntryResponse enterQueue(Long userId, QueueEntryRequest request) {
        String concertIdStr = String.valueOf(request.concertId());
        String userIdStr = String.valueOf(userId);

        Concert concert = concertRepository.findById(request.concertId())
                .orElseThrow(() -> new TurnstileException(ErrorCode.CONCERT_NOT_FOUND, "요청 콘서트 ID: " + request.concertId()));

        // 以首尔标准时间 (Asia/Seoul) 为准，校验是否已开放购票及是否存在剩余场次
        LocalDateTime now = LocalDateTime.now(ZoneId.of("Asia/Seoul"));

        if (now.isBefore(concert.getTicketingStartAt())) {
            throw new TurnstileException(ErrorCode.TICKETING_NOT_OPEN);
        }

        if (!concertScheduleRepository
                .existsByConcertIdAndConcertDateAfter(request.concertId(), now)) {
            throw new TurnstileException(ErrorCode.TICKETING_CLOSED);
        }

        Long result = queueRedisRepository.enterQueue(concertIdStr, userIdStr);
        if (result == -1L) {
            log.info("[Queue] Enter Queue | Success - Already Active (userId: {}, concertId: {})", userId, request.concertId());
            return new QueueEntryResponse(request.concertId(), 0L, "ACTIVE");
        }

        // 计算前方排队人数
        Long rank = queueRedisRepository.getWaitingRank(concertIdStr, userIdStr);
        if (rank == null) {
            rank = 0L;
        }

        log.info("[Queue] Enter Queue | Success - Waiting (userId: {}, concertId: {}, rank: {})", userId, request.concertId(), rank);
        return new QueueEntryResponse(request.concertId(), rank, "WAITING");
    }

    /**
     * 查询用户当前的排队状态，若已具备准入资格则签发访问令牌。
     * @param concertId 演唱会 ID
     * @param userId 用户 ID
     * @return 当前队列位置或已签发的令牌信息
     */
    public QueueStatusResponse getQueueStatus(Long concertId, Long userId) {
        String concertIdStr = String.valueOf(concertId);
        String userIdStr = String.valueOf(userId);

        // 直接从 Redis 查询用户的过期时间 (Score)
        Double expireTimestamp = queueRedisRepository.getActiveUserScore(concertIdStr, userIdStr);

        // 校验是否处于已准入状态
        if (expireTimestamp != null) {
            Date expiryDate = Date.from(
                    Instant.ofEpochSecond(expireTimestamp.longValue())
            );
            String accessToken = jwtProvider.generateToken(userId, TokenType.QUEUE, expiryDate);

            log.info("[Queue] Get Status | Token Issued - Active (userId: {}, concertId: {})", userId, concertId);
            return new QueueStatusResponse(concertId, 0L, "ACTIVE", accessToken);
        }

        // 校验等待队列状态
        Long rank = queueRedisRepository.getWaitingRank(concertIdStr, userIdStr);
        if (rank != null) {
            log.debug("[Queue] Get Status | Polling - Waiting (userId: {}, concertId: {}, rank: {})", userId, concertId, rank);
            return new QueueStatusResponse(concertId, rank, "WAITING", null);
        }

        log.info("[Queue] Get Status | Fail - Invalid/Expired (userId: {}, concertId: {})", userId, concertId);
        return new QueueStatusResponse(concertId, -1L, "INVALID", null);
    }
}