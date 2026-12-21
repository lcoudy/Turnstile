package com.turnstile.backend.domain.queue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.turnstile.backend.domain.auth.interceptor.AuthInterceptor;
import com.turnstile.backend.domain.auth.resolver.LoginUserArgumentResolver;
import com.turnstile.backend.domain.queue.controller.QueueController;
import com.turnstile.backend.domain.queue.dto.QueueEntryRequest;
import com.turnstile.backend.domain.queue.dto.QueueEntryResponse;
import com.turnstile.backend.domain.queue.dto.QueueStatusResponse;
import com.turnstile.backend.domain.queue.service.QueueService;
import com.turnstile.backend.global.exception.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 验证队列领域控制器端点行为与响应规范的测试。
 */
@WebMvcTest(QueueController.class)
class QueueControllerTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;

    @MockitoBean private QueueService queueService;
    @MockitoBean private AuthInterceptor authInterceptor;
    @MockitoBean private LoginUserArgumentResolver loginUserArgumentResolver;

    @BeforeEach
    void setUp() throws Exception {
        // 绕过拦截器 Mock
        given(authInterceptor.preHandle(any(), any(), any())).willReturn(true);
        given(loginUserArgumentResolver.supportsParameter(any())).willReturn(true);
        given(loginUserArgumentResolver.resolveArgument(any(), any(), any(), any())).willReturn(100L);
    }

    @Test
    @DisplayName("请求进入队列 API 时应正常返回入队状态和队列位置")
    void should_return_queue_entry_status_on_post_request() throws Exception {
        // given: Mock 入队响应
        QueueEntryRequest request = new QueueEntryRequest(1L);
        QueueEntryResponse response = new QueueEntryResponse(1L, 5012L, "WAITING");
        given(queueService.enterQueue(anyLong(), any(QueueEntryRequest.class))).willReturn(response);

        // when & then: 验证 JSON 格式规范
        mockMvc.perform(post("/api/v1/queue/entry")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.concertId").value(1L))
                .andExpect(jsonPath("$.rank").value(5012L))
                .andExpect(jsonPath("$.status").value("WAITING"));
    }

    @Test
    @DisplayName("请求队列状态轮询 API 时应正常返回状态及队列位置/令牌")
    void should_return_queue_status_and_token_on_get_request() throws Exception {
        // given: Mock 轮询响应
        QueueStatusResponse response = new QueueStatusResponse(1L, 0L, "ACTIVE", "mock-token");
        given(queueService.getQueueStatus(anyLong(), anyLong())).willReturn(response);

        // when & then: 验证参数映射及 JSON 格式规范
        mockMvc.perform(get("/api/v1/queue/status")
                        .param("concertId", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.concertId").value(1L))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.rank").value(0L))
                .andExpect(jsonPath("$.accessToken").value("mock-token"));
    }

    @Test
    @DisplayName("进入队列时若 concertId 为 null 应返回 C001 错误")
    void should_return_C001_when_concertId_is_null() throws Exception {
        // given: 创建必填字段 concertId 为 null 的请求对象
        QueueEntryRequest invalidRequest = new QueueEntryRequest(null);

        // when & then: 验证返回 400 Bad Request 及 ErrorCode.C001
        mockMvc.perform(post("/api/v1/queue/entry")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(invalidRequest)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(ErrorCode.INVALID_INPUT_VALUE.getCode()))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("必填")));
    }

    @Test
    @DisplayName("进入队列时若 concertId 非正数应返回 C001 错误")
    void should_return_C001_when_concertId_is_not_positive() throws Exception {
        // given: 创建 concertId 为 0 或负数的请求对象
        QueueEntryRequest invalidRequest = new QueueEntryRequest(0L);

        // when & then: 验证返回 400 Bad Request 及正数校验失败消息
        mockMvc.perform(post("/api/v1/queue/entry")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(invalidRequest)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(ErrorCode.INVALID_INPUT_VALUE.getCode()))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("正数")));
    }

    @Test
    @DisplayName("队列状态为 WAITING 时，响应 JSON 中应完全排除 accessToken 字段")
    void should_exclude_accessToken_from_json_when_status_is_waiting() throws Exception {
        // given: Mock 轮询响应（WAITING 状态，accessToken 为 null）
        QueueStatusResponse response = new QueueStatusResponse(1L, 100L, "WAITING", null);
        given(queueService.getQueueStatus(anyLong(), anyLong())).willReturn(response);

        // when & then: 验证 JSON 格式规范（确认 accessToken 字段完全不存在）
        mockMvc.perform(get("/api/v1/queue/status")
                        .param("concertId", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.concertId").value(1L))
                .andExpect(jsonPath("$.status").value("WAITING"))
                .andExpect(jsonPath("$.rank").value(100L))
                .andExpect(jsonPath("$.accessToken").doesNotExist()); // 核心验证：字段是否省略
    }
}