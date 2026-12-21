package com.turnstile.backend.global;

import com.turnstile.backend.domain.auth.enums.TokenType;
import com.turnstile.backend.domain.auth.interceptor.AuthInterceptor;
import com.turnstile.backend.domain.auth.provider.JwtProvider;
import com.turnstile.backend.domain.auth.resolver.LoginUserArgumentResolver;
import com.turnstile.backend.domain.concert.controller.ConcertController;
import com.turnstile.backend.domain.concert.service.ConcertService;
import com.turnstile.backend.domain.queue.controller.QueueController;
import com.turnstile.backend.domain.queue.service.QueueService;
import com.turnstile.backend.domain.reservation.controller.ReservationController;
import com.turnstile.backend.domain.reservation.dto.ReservationRequest;
import com.turnstile.backend.domain.reservation.dto.ReservationResponse;
import com.turnstile.backend.domain.reservation.service.ReservationService;
import com.turnstile.backend.global.config.WebConfig;
import com.turnstile.backend.global.exception.ErrorCode;
import com.turnstile.backend.global.exception.GlobalExceptionHandler;
import com.turnstile.backend.global.exception.TurnstileException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 验证客户端输入值有效性校验、请求绑定异常处理及全局异常响应规范的 WebMvc 测试。
 */
@WebMvcTest(
        controllers = {
                ReservationController.class,
                ConcertController.class,
                QueueController.class
        },
        properties = {
                "jwt.secret=jwt-mvc-test-signing-key-only-2026"
        }
)
@Import({
        WebConfig.class,
        JwtProvider.class,
        AuthInterceptor.class,
        LoginUserArgumentResolver.class,
        GlobalExceptionHandler.class
})
class ClientInputValidationTest {

    private static final String VALID_BODY = "{\"concertId\":1,\"seatIds\":[1]}";

    @Autowired private MockMvc mockMvc;
    @Autowired private JwtProvider jwtProvider;

    @MockitoBean private ReservationService reservationService;
    @MockitoBean private ConcertService concertService;
    @MockitoBean private QueueService queueService;

    private String authorization(TokenType type) {
        return "Bearer " + jwtProvider.generateToken(1L, type);
    }

    private ReservationRequest validRequest() {
        return new ReservationRequest(1L, List.of(1L));
    }

    private void assertBadInput(MockHttpServletRequestBuilder request) throws Exception {
        // 验证无效输入请求时返回 400(C001) 响应、不暴露内部异常类名且不调用服务层
        var result = mockMvc.perform(
                        request.header(
                                "Authorization",
                                authorization(TokenType.QUEUE)
                        )
                )
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("C001"))
                .andExpect(jsonPath("$.message").isNotEmpty())
                .andReturn();

        assertThat(result.getResponse().getContentAsString())
                .doesNotContain(
                        "HttpMessageNotReadableException",
                        "MethodArgumentTypeMismatchException",
                        "MissingServletRequestParameterException",
                        "java.lang."
                );

        verifyNoInteractions(
                reservationService,
                concertService,
                queueService
        );
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"concertId\":1,\"seatIds\":[1,null]}",
            "{\"concertId\":1,\"seatIds\":[0]}",
            "{\"concertId\":1,\"seatIds\":[-1]}",
            "{\"concertId\":1,\"seatIds\":[]}",
            "{\"concertId\":1,\"seatIds\":null}"
    })
    @DisplayName("包含无效座位 ID 列表的预约请求应在调用服务前以 400 错误拒绝")
    void should_reject_invalid_seat_ids_before_service(String body) throws Exception {
        // when & then: 验证无效座位 ID 数组或元素请求返回 400(C001) 响应且未调用服务
        assertBadInput(
                post("/api/v1/reservations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body)
        );
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{",
            "{\"concertId\":1,\"seatIds\":[\"abc\"]}"
    })
    @DisplayName("无法解析的 JSON 格式或类型不匹配的请求体应返回 400 错误")
    void should_return_400_on_unreadable_json(String body) throws Exception {
        // when & then: 验证发送损坏的 JSON 或类型不匹配请求体时返回 400(C001) 响应
        assertBadInput(
                post("/api/v1/reservations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body)
        );
    }

    @Test
    @DisplayName("缺少必需请求体的预约请求应返回 400 错误")
    void should_return_400_when_request_body_is_missing() throws Exception {
        // when & then: 验证无请求体调用 POST 预约 API 时返回 400(C001) 响应
        assertBadInput(
                post("/api/v1/reservations")
                        .contentType(MediaType.APPLICATION_JSON)
        );
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/api/v1/schedules/abc/seats",
            "/api/v1/queue/status?concertId=abc",
            "/api/v1/queue/status"
    })
    @DisplayName("路径变量或查询参数类型不匹配或缺失时应返回 400 错误")
    void should_return_400_on_invalid_or_missing_parameters(String url) throws Exception {
        // when & then: 验证错误路径变量或缺失必需查询参数请求返回 400(C001) 响应
        assertBadInput(get(url));
    }

    @Test
    @DisplayName("带有有效输入及权限令牌的预约请求应正常传递至服务层")
    void should_pass_valid_reservation_request_to_service() throws Exception {
        // given: 模拟有效预约请求的服务正常响应
        given(reservationService.reserveSeats(1L, validRequest()))
                .willReturn(new ReservationResponse(
                        "test-group",
                        "PENDING",
                        LocalDateTime.of(2030, 1, 1, 12, 0),
                        "test-payment-token"
                ));

        // when & then: 验证携带 QUEUE 令牌与有效请求体时返回 200 响应并调用服务
        mockMvc.perform(post("/api/v1/reservations")
                        .header(
                                "Authorization",
                                authorization(TokenType.QUEUE)
                        )
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.groupId").value("test-group"));

        verify(reservationService).reserveSeats(1L, validRequest());
    }

    @Test
    @DisplayName("缺少认证令牌的请求应与原有行为一致返回 401 错误")
    void should_return_401_when_token_is_missing() throws Exception {
        // when & then: 验证未携带 Authorization 请求头调用预约 API 时返回 401(A001) 响应且未调用服务
        mockMvc.perform(post("/api/v1/reservations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_BODY))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("A001"));

        verifyNoInteractions(reservationService);
    }

    @Test
    @DisplayName("使用权限级别不足的令牌发起请求时应与原有行为一致返回 403 错误")
    void should_return_403_when_permission_is_insufficient() throws Exception {
        // when & then: 验证使用 IDENTITY 而非 QUEUE 令牌调用预约 API 时返回 403(A003) 响应且未调用服务
        mockMvc.perform(post("/api/v1/reservations")
                        .header(
                                "Authorization",
                                authorization(TokenType.IDENTITY)
                        )
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_BODY))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("A003"));

        verifyNoInteractions(reservationService);
    }

    @Test
    @DisplayName("发生领域业务冲突异常时应与原有行为一致返回 409 错误")
    void should_return_409_on_business_conflict() throws Exception {
        // given: 模拟抛出座位已被锁定(SEAT_ALREADY_HELD)异常
        given(reservationService.reserveSeats(1L, validRequest()))
                .willThrow(new TurnstileException(
                        ErrorCode.SEAT_ALREADY_HELD
                ));

        // when & then: 验证调用预约 API 返回 409(S004) 响应
        mockMvc.perform(post("/api/v1/reservations")
                        .header(
                                "Authorization",
                                authorization(TokenType.QUEUE)
                        )
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_BODY))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("S004"));
    }

    @Test
    @DisplayName("发生未预期的服务器内部错误时，应隐藏内部详情并返回 500 错误")
    void should_return_500_without_internal_detail_on_unexpected_error() throws Exception {
        // given: 模拟抛出包含内部详细信息的运行时异常
        given(reservationService.reserveSeats(1L, validRequest()))
                .willThrow(new NullPointerException(
                        "INTERNAL_ERROR_DETAIL"
                ));

        // when & then: 验证调用预约 API 返回 500(C002) 标准消息且不暴露内部异常详情
        var result = mockMvc.perform(post("/api/v1/reservations")
                        .header(
                                "Authorization",
                                authorization(TokenType.QUEUE)
                        )
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_BODY))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.code").value("C002"))
                .andExpect(jsonPath("$.message")
                        .value("서버 내부 오류가 발생했습니다."))
                .andReturn();

        assertThat(result.getResponse().getContentAsString())
                .doesNotContain(
                        "INTERNAL_ERROR_DETAIL",
                        "NullPointerException"
                );
    }
}