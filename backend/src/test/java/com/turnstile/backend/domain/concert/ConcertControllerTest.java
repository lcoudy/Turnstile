package com.turnstile.backend.domain.concert;

import com.turnstile.backend.domain.auth.interceptor.AuthInterceptor;
import com.turnstile.backend.domain.auth.resolver.LoginUserArgumentResolver;
import com.turnstile.backend.domain.concert.controller.ConcertController;
import com.turnstile.backend.domain.concert.dto.ConcertResponse;
import com.turnstile.backend.domain.concert.dto.ConcertScheduleResponse;
import com.turnstile.backend.domain.concert.dto.SeatListResponse;
import com.turnstile.backend.domain.concert.dto.SeatResponse;
import com.turnstile.backend.domain.concert.service.ConcertService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 验证演唱会领域控制器端点行为与响应规范的测试。
 */
@WebMvcTest(ConcertController.class)
class ConcertControllerTest {

    @Autowired private MockMvc mockMvc;

    @MockitoBean private ConcertService concertService;
    @MockitoBean private AuthInterceptor authInterceptor;
    @MockitoBean private LoginUserArgumentResolver loginUserArgumentResolver;

    @BeforeEach
    void setUp() throws Exception {
        given(authInterceptor.preHandle(any(), any(), any())).willReturn(true);
    }

    @Test
    @DisplayName("查询演唱会列表时应返回正确的 JSON 结构与数据")
    void should_return_concert_list_with_correct_json_structure() throws Exception {
        // given: Mock 演唱会列表响应
        LocalDateTime ticketingTime = LocalDateTime.of(2026, 3, 22, 12, 0);
        List<ConcertResponse> responses = List.of(new ConcertResponse(1L, "테스트 콘서트", "상세 설명", ticketingTime));
        given(concertService.getConcerts()).willReturn(responses);

        // when & then: 调用 API 并验证数据
        mockMvc.perform(get("/api/v1/concerts"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(1))
                .andExpect(jsonPath("$[0].title").value("테스트 콘서트"))
                .andExpect(jsonPath("$[0].ticketingStartAt").exists());
    }

    @Test
    @DisplayName("查询指定演唱会的场次列表时应返回正确的数据")
    void should_return_schedule_list_for_specific_concert() throws Exception {
        // given: Mock 场次列表响应
        Long concertId = 1L;
        List<ConcertScheduleResponse> responses = List.of(new ConcertScheduleResponse(10L, LocalDateTime.now(), 5000));
        given(concertService.getSchedules(concertId)).willReturn(responses);

        // when & then: 调用 API 并验证数据
        mockMvc.perform(get("/api/v1/concerts/{concertId}/schedules", concertId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(10))
                .andExpect(jsonPath("$[0].totalSeats").value(5000));
    }

    @Test
    @DisplayName("查询指定场次的座位列表时应返回正确的数据")
    void should_return_seat_list_for_specific_schedule() throws Exception {
        // given: Mock 座位列表响应
        Long scheduleId = 10L;
        SeatResponse seat = new SeatResponse(101L, 1, "AVAILABLE", 150000L);
        SeatListResponse response = new SeatListResponse(scheduleId, List.of(seat));
        given(concertService.getSeats(scheduleId)).willReturn(response);

        // when & then: 调用 API 并验证数据
        mockMvc.perform(get("/api/v1/schedules/{scheduleId}/seats", scheduleId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scheduleId").value(10))
                .andExpect(jsonPath("$.seats[0].seatId").value(101))
                .andExpect(jsonPath("$.seats[0].status").value("AVAILABLE"));
    }
}