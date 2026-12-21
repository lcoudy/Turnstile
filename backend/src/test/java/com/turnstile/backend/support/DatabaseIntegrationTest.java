package com.turnstile.backend.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.turnstile.backend.domain.auth.provider.JwtProvider;
import com.turnstile.backend.domain.concert.entity.*;
import com.turnstile.backend.domain.concert.repository.*;
import com.turnstile.backend.domain.payment.repository.PaymentRepository;
import com.turnstile.backend.domain.payment.service.PaymentService;
import com.turnstile.backend.domain.queue.repository.QueueRedisRepository;
import com.turnstile.backend.domain.queue.scheduler.QueueScheduler;
import com.turnstile.backend.domain.reservation.dto.ReservationRequest;
import com.turnstile.backend.domain.reservation.dto.ReservationResponse;
import com.turnstile.backend.domain.reservation.repository.ReservationRepository;
import com.turnstile.backend.domain.reservation.scheduler.ReservationCleanupScheduler;
import com.turnstile.backend.domain.reservation.scheduler.SeatHoldScheduler;
import com.turnstile.backend.domain.reservation.service.ReservationService;
import com.turnstile.backend.domain.user.entity.User;
import com.turnstile.backend.domain.user.repository.UserRepository;
import com.turnstile.backend.global.common.SeatCacheKeys;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.TimeZone;
import java.util.UUID;

/**
 * 为真实基础设施集成测试提供公共初始数据构建与隔离环境的抽象基类。
 */
@SpringBootTest
@AutoConfigureMockMvc
public abstract class DatabaseIntegrationTest extends IsolatedIntegrationTest {
    // 将整个 JVM 的默认时区固定为韩国时间
    @BeforeAll
    static void initTimeZone() {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Seoul"));
    }

    @Autowired protected ReservationService reservationService;
    @Autowired protected PaymentService paymentService;
    @Autowired protected UserRepository users;
    @Autowired protected ConcertRepository concerts;
    @Autowired protected ConcertScheduleRepository schedules;
    @Autowired protected SeatRepository seats;
    @Autowired protected ReservationRepository reservations;
    @Autowired protected PaymentRepository payments;
    @Autowired protected QueueRedisRepository queue;
    @Autowired protected StringRedisTemplate redis;
    @Autowired protected JdbcTemplate jdbc;
    @Autowired protected MockMvc mockMvc;
    @Autowired protected JwtProvider jwtProvider;
    @Autowired protected ObjectMapper objectMapper;
    @Autowired protected MeterRegistry meterRegistry;
    @Autowired protected PlatformTransactionManager transactionManager;
    @Autowired protected ApplicationEventPublisher events;

    // 屏蔽后台定时调度器的自动执行，改为在测试代码中显式调用
    @MockitoBean protected QueueScheduler automaticQueueScheduler;
    @MockitoBean protected SeatHoldScheduler automaticSeatHoldScheduler;
    @MockitoBean protected ReservationCleanupScheduler automaticReservationCleanupScheduler;

    protected User userA;
    protected User userB;
    protected Concert concert;
    protected ConcertSchedule schedule;
    protected List<Long> seatIds;

    /**
     * 返回韩国标准时间(Asia/Seoul)基准的当前时间。
     */
    protected static LocalDateTime now() {
        return LocalDateTime.now(ZoneId.of("Asia/Seoul"));
    }

    /**
     * 在每个测试执行前初始化隔离的数据库表，并创建基础用户、演出与座位数据。
     */
    @BeforeEach
    void prepareDatabase() {
        // 批量删除隔离测试专用 MySQL 实例中的既有数据
        payments.deleteAllInBatch();
        reservations.deleteAllInBatch();
        seats.deleteAllInBatch();
        schedules.deleteAllInBatch();
        concerts.deleteAllInBatch();
        users.deleteAllInBatch();

        userA = createUser(10000L);
        userB = createUser(10000L);
        concert = concerts.save(Concert.builder()
                .title("통합 테스트 공연")
                .ticketingStartAt(now().minusDays(1))
                .build());
        schedule = schedules.save(ConcertSchedule.builder()
                .concertId(concert.getId())
                .concertDate(now().plusDays(1))
                .totalSeats(4)
                .build());
        seatIds = new ArrayList<>();
        for (int number = 1; number <= 4; number++) {
            seatIds.add(seats.save(Seat.builder()
                    .scheduleId(schedule.getId())
                    .seatNo(number)
                    .price(1000L)
                    .status(SeatStatus.AVAILABLE)
                    .build()).getId());
        }

        // 防止模式重建导致 ID 重新起始时，受上一个测试类残留 Redis 缓存污染
        clearOwnRedisKeys();
    }

    /**
     * 创建并保存具有指定初始余额的测试用用户。
     */
    protected User createUser(long balance) {
        return users.save(User.builder()
                .username("test-" + UUID.randomUUID())
                .name("통합 테스트 사용자")
                .balance(balance)
                .build());
    }

    /**
     * 生成从属于当前测试演出的队列 Redis 键。
     */
    protected String queueKey(String suffix) {
        return "queue:concert:" + concert.getId() + ":" + suffix;
    }

    /**
     * 将指定用户注册为当前演出的活跃队列(ACTIVE)状态。
     */
    protected void activate(User user) {
        redis.opsForZSet().add(queueKey("active"), String.valueOf(user.getId()), Instant.now().getEpochSecond() + 300);
        redis.opsForSet().add("queue:scheduler:active_concerts", String.valueOf(concert.getId()));
    }

    /**
     * 将用户注册至活跃队列后，对指定座位执行临时锁座（预约）。
     */
    protected ReservationResponse reserve(User user, List<Long> selected) {
        activate(user);
        return reservationService.reserveSeats(user.getId(), new ReservationRequest(concert.getId(), selected));
    }

    /**
     * 每个测试结束后清理与当前测试演出关联的 Redis 队列及缓存键。
     */
    @AfterEach
    void clearOwnRedisKeys() {
        if (concert == null) return;
        redis.delete(List.of(queueKey("active"), queueKey("waiting"),
                queueKey("ticket_counter"), queueKey("capacity"),
                SeatCacheKeys.seats(schedule.getId()), SeatCacheKeys.lock(schedule.getId()),
                "concert:info:" + concert.getId(), "concert:info:all",
                "concert:schedules:" + concert.getId()));
        redis.opsForSet().remove("queue:scheduler:active_concerts", String.valueOf(concert.getId()));
    }
}