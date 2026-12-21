package com.turnstile.backend.global;

import com.turnstile.backend.global.exception.ErrorCode;
import com.turnstile.backend.global.exception.GlobalExceptionHandler;
import com.turnstile.backend.global.exception.TurnstileException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 验证全局异常处理器针对各类异常场景返回正确 HTTP 响应的测试。
 */
class GlobalExceptionHandlerTest {

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new TestController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    /**
     * 供测试使用的临时控制器。
     */
    @RestController
    static class TestController {
        @GetMapping("/test/exception")
        public void throwException() {
            throw new TurnstileException(ErrorCode.INSUFFICIENT_BALANCE);
        }

        @GetMapping("/test/unhandled")
        public void throwUnhandled() {
            throw new RuntimeException("Unexpected Error");
        }

        @GetMapping("/test/method")
        public void methodNotAllowed() {
        }
    }

    @Test
    @DisplayName("发生 TurnstileException 时，返回已定义的错误码与 4xx 响应")
    void handleTurnstileExceptionTest() throws Exception {
        // given: 存在测试用 API 路径

        // when & then: 验证抛出自定义异常时的 JSON 响应规范
        mockMvc.perform(get("/test/exception"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("U002"))
                .andExpect(jsonPath("$.message").value("잔액이 부족합니다."));
    }

    @Test
    @DisplayName("发生未定义的系统异常时，返回 500 响应与通用消息")
    void handleGeneralExceptionTest() throws Exception {
        // given: 发生未预期的运行时异常

        // when & then: 验证隐藏内部消息并返回标准 500 响应
        mockMvc.perform(get("/test/unhandled"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("C002"))
                .andExpect(jsonPath("$.message").value("서버 내부 오류가 발생했습니다."));
    }

    @Test
    @DisplayName("调用不支持的 HTTP Method 时，返回 405 响应")
    void handleMethodNotSupportedExceptionTest() throws Exception {
        // given: 向仅允许 GET 的端点发起 POST 请求

        // when & then: 验证返回 405 Method Not Allowed 响应
        mockMvc.perform(post("/test/method"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.code").value("C003"));
    }
}