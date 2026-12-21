package com.turnstile.backend.domain.concert;

import com.turnstile.backend.domain.auth.enums.TokenType;
import com.turnstile.backend.domain.concert.entity.*;
import com.turnstile.backend.domain.concert.repository.*;
import com.turnstile.backend.domain.reservation.dto.ReservationRequest;
import com.turnstile.backend.domain.reservation.dto.ReservationResponse;
import com.turnstile.backend.domain.reservation.entity.ReservationStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import java.time.ZoneId;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.mockito.Mockito.*;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import com.turnstile.backend.support.ReservationPaymentTestSupport;

/**
 * 验证根据演唱会开票时间及场次开演状态限制进入队列、临时锁座与支付策略的集成测试。
 */
class ConcertBookingTimeIntegrationTest extends ReservationPaymentTestSupport {

    @Test
    @DisplayName("开票时间前拦截进入队列请求并返回 Q001 错误")
    void queueRejectsConcertBeforeOpening() throws Exception {
        // given: 将开票时间设置为当前时间 1 小时后
        setOpeningTime(currentTime().plusHours(1));

        // when & then: 验证进入队列请求返回 400 状态码、Q001 错误码且未写入 DB
        enterQueueHttp()
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("Q001"));

        verify(queue, never()).enterQueue(anyString(), anyString());
        assertNoWrites();
    }

    @Test
    @DisplayName("没有待演未来场次的演唱会应拦截进入队列请求并返回 S005 错误")
    void queueRejectsConcertWithoutFutureSchedule() throws Exception {
        // given: 将所有演出场次时间修改为过去时间
        setConcertDates(currentTime().minusHours(1));

        // when & then: 验证进入队列请求返回 400 状态码、S005 错误码且未写入 DB
        enterQueueHttp()
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("S005"));

        verify(queue, never()).enterQueue(anyString(), anyString());
        assertNoWrites();
    }

    @Test
    @DisplayName("同时存在过去场次和未来场次的演唱会允许进入队列")
    void queueAllowsConcertWithPastAndFutureSchedules() throws Exception {
        // given: 将现有场次改为过去时间并新增未来场次
        setConcertDates(currentTime().minusHours(1));

        schedules.save(ConcertSchedule.builder()
                .concertId(concert.getId())
                .concertDate(currentTime().plusDays(1))
                .totalSeats(1)
                .build());

        given(queue.enterQueue(anyString(), anyString())).willReturn(-1L);

        // when & then: 验证进入队列请求返回 200 状态码及 ACTIVE 状态
        enterQueueHttp()
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        verify(queue).enterQueue(
                String.valueOf(concert.getId()),
                String.valueOf(userA.getId())
        );
        assertNoWrites();
    }

    @Test
    @DisplayName("开票时间前拦截临时锁座请求并返回 Q001 错误")
    void reservationRejectsConcertBeforeOpening() throws Exception {
        // given: 将开票时间设置为当前时间 1 小时后
        setOpeningTime(currentTime().plusHours(1));

        // when & then: 验证锁定座位请求返回 400 状态码、Q001 错误码且未写入 DB
        reserveSeatsHttp(List.of(seatIds.getFirst()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("Q001"));

        assertNoWrites();
    }

    @Test
    @DisplayName("即使持有队列令牌也拦截已开演过去场次的锁定座位请求")
    void reservationRejectsPastScheduleEvenWithQueueToken() throws Exception {
        // given: 将演出场次时间修改为过去时间
        setConcertDates(currentTime().minusHours(1));

        // when & then: 验证使用有效 QUEUE 令牌请求锁定座位时返回 400 状态码及 S005 错误码
        reserveSeatsHttp(List.of(seatIds.getFirst()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("S005"));

        assertNoWrites();
    }

    @Test
    @DisplayName("在同时包含过去场次与未来场次的演唱会中，拒绝过去场次座位并仅允许锁定未来场次座位")
    void mixedConcertRejectsPastSeatAndAllowsFutureSeat() throws Exception {
        // given: 将现有场次改为过去时间，并新增未来场次及对应座位
        setConcertDates(currentTime().minusHours(1));

        ConcertSchedule futureSchedule = schedules.save(
                ConcertSchedule.builder()
                        .concertId(concert.getId())
                        .concertDate(currentTime().plusDays(1))
                        .totalSeats(1)
                        .build()
        );

        Seat futureSeat = seats.save(Seat.builder()
                .scheduleId(futureSchedule.getId())
                .seatNo(1)
                .price(1000L)
                .status(SeatStatus.AVAILABLE)
                .build());

        // when & then: 过去场次的座位请求应以 S005 错误拒绝且无 DB 变更
        reserveSeatsHttp(List.of(seatIds.getFirst()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("S005"));

        assertNoWrites();

        // when & then: 未来场次的座位请求应正常临时锁座 (HOLD) 并创建预约
        reserveSeatsHttp(List.of(futureSeat.getId()))
                .andExpect(status().isOk());

        assertThat(reservations.count()).isEqualTo(1);
        assertThat(seats.findById(futureSeat.getId()).orElseThrow().getStatus())
                .isEqualTo(SeatStatus.HOLD);
    }

    @Test
    @DisplayName("锁定座位后若支付时演出已经开始，则拒绝支付并保持原状态")
    void paymentRejectsConcertThatStartedAfterReservation() throws Exception {
        // given: 正常锁定未来场次座位后，在支付前将演出时间修改为过去时间
        ReservationResponse reserved = reserve(userA, seatIds);
        setConcertDates(currentTime().minusHours(1));

        // when & then: 验证支付请求返回 400 状态码及 S005 错误码，且余额与锁座状态保持不变
        mockMvc.perform(post("/api/v1/payments")
                        .header(
                                "Authorization",
                                "Bearer " + reserved.accessToken()
                        )
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                paymentRequest(reserved.groupId(), 4000L)
                        )))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("S005"));

        assertThat(payments.count()).isZero();
        assertThat(users.findById(userA.getId()).orElseThrow().getBalance())
                .isEqualTo(10000L);

        assertThat(reservations.findAll())
                .hasSize(4)
                .allMatch(reservation ->
                        reservation.getStatus() == ReservationStatus.PENDING);

        assertThat(seats.findAll())
                .allMatch(seat -> seat.getStatus() == SeatStatus.HOLD);
    }

    /**
     * 返回韩国标准时间 (Asia/Seoul) 基准的当前时刻。
     */
    private LocalDateTime currentTime() {
        return LocalDateTime.now(ZoneId.of("Asia/Seoul"));
    }

    /**
     * 将当前测试演出所有场次的时间批量更新为指定时刻。
     */
    private void setConcertDates(LocalDateTime date) {
        jdbc.update(
                "UPDATE concert_schedule SET concert_date = ? WHERE concert_id = ?",
                java.sql.Timestamp.valueOf(date),
                concert.getId()
        );
    }

    /**
     * 将当前测试演出的开票时间更新为指定时刻。
     */
    private void setOpeningTime(LocalDateTime date) {
        jdbc.update(
                "UPDATE concert SET ticketing_start_at = ? WHERE id = ?",
                java.sql.Timestamp.valueOf(date),
                concert.getId()
        );
    }

    /**
     * 使用 IDENTITY 令牌调用进入队列 API。
     */
    private org.springframework.test.web.servlet.ResultActions
    enterQueueHttp() throws Exception {
        String token = jwtProvider.generateToken(
                userA.getId(),
                TokenType.IDENTITY
        );

        return mockMvc.perform(post("/api/v1/queue/entry")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(
                        java.util.Map.of("concertId", concert.getId())
                )));
    }

    /**
     * 使用 QUEUE 令牌调用指定座位列表的临时锁座（预约）API。
     */
    private org.springframework.test.web.servlet.ResultActions
    reserveSeatsHttp(List<Long> selected) throws Exception {
        String token = jwtProvider.generateToken(
                userA.getId(),
                TokenType.QUEUE
        );

        return mockMvc.perform(post("/api/v1/reservations")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(
                        new ReservationRequest(concert.getId(), selected)
                )));
    }

    /**
     * 验证未产生任何预约/支付数据、用户余额扣减及座位状态变更。
     */
    private void assertNoWrites() {
        assertThat(reservations.count()).isZero();
        assertThat(payments.count()).isZero();

        assertThat(users.findById(userA.getId()).orElseThrow().getBalance())
                .isEqualTo(10000L);

        assertThat(seats.findAll())
                .allMatch(seat -> seat.getStatus() == SeatStatus.AVAILABLE);
    }
}