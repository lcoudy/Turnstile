package com.turnstile.backend.domain.auth;

import com.turnstile.backend.domain.auth.annotation.LoginUser;
import com.turnstile.backend.domain.auth.enums.TokenType;
import com.turnstile.backend.domain.auth.interceptor.AuthInterceptor;
import com.turnstile.backend.domain.auth.provider.JwtProvider;
import com.turnstile.backend.domain.auth.resolver.LoginUserArgumentResolver;
import com.turnstile.backend.global.exception.ErrorCode;
import com.turnstile.backend.global.exception.GlobalExceptionHandler;
import com.turnstile.backend.global.exception.TurnstileException;
import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.mockito.BDDMockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 验证系统安全层拦截器的三级权限令牌校验与参数解析器的行为。
 */
@ExtendWith(MockitoExtension.class)
class AuthSecurityTest {

    private MockMvc mockMvc;

    @Mock private JwtProvider jwtProvider;

    @InjectMocks private AuthInterceptor authInterceptor;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new SecurityTestController())
                .addInterceptors(authInterceptor)
                .setCustomArgumentResolvers(new LoginUserArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    /**
     * 用于验证各三级权限级别拦截器行为的模拟控制器。
     */
    @RestController
    static class SecurityTestController {
        @GetMapping("/api/v1/users/dummy")
        public ResponseEntity<String> level1Api(@LoginUser Long userId) {
            return ResponseEntity.ok("User ID: " + userId);
        }

        @GetMapping("/api/v1/payments/dummy")
        public ResponseEntity<String> level3Api(@LoginUser Long userId) {
            return ResponseEntity.ok("User ID: " + userId);
        }
    }

    @Test
    @DisplayName("使用有效 IDENTITY 令牌请求基础权限 API 时应通过拦截器")
    void should_pass_base_api_with_identity_token() throws Exception {
        // given: 配置有效 IDENTITY 令牌及 Claims Mock
        String token = "valid.identity.token";
        Claims claims = mock(Claims.class);
        given(claims.getSubject()).willReturn("1");
        given(claims.get("type", String.class)).willReturn(TokenType.IDENTITY.name());
        given(jwtProvider.parseClaims(token)).willReturn(claims);

        // when & then: 验证调用 Level 1 对应 API 时通过拦截器
        mockMvc.perform(get("/api/v1/users/dummy")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(content().string("User ID: 1"));
    }

    @Test
    @DisplayName("使用低权限 IDENTITY 令牌请求支付 (PAYMENT) API 时应抛出 ACCESS_DENIED 异常")
    void should_return_403_when_accessing_payment_with_identity_token() throws Exception {
        // given: 配置低权限 IDENTITY 令牌及 Claims Mock
        String token = "valid.identity.token";
        Claims claims = mock(Claims.class);
        given(claims.getSubject()).willReturn("1");
        given(claims.get("type", String.class)).willReturn(TokenType.IDENTITY.name());
        given(jwtProvider.parseClaims(token)).willReturn(claims);

        // when & then: 验证因权限不足返回 403 状态码及 A003 错误码
        mockMvc.perform(get("/api/v1/payments/dummy")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(ErrorCode.ACCESS_DENIED.getCode()));
    }

    @Test
    @DisplayName("请求头中完全缺少令牌时拦截器应返回 401 响应")
    void should_return_401_when_token_is_missing() throws Exception {
        // given: 不包含 Authorization 请求头的请求

        // when & then: 验证因缺少令牌触发 INVALID_TOKEN 异常
        mockMvc.perform(get("/api/v1/users/dummy"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(ErrorCode.INVALID_TOKEN.getCode()));
    }

    @Test
    @DisplayName("令牌已过期时拦截器应返回 401 响应")
    void should_return_401_when_token_is_expired() throws Exception {
        // given: Mock Provider 解析逻辑抛出 EXPIRED_TOKEN 异常
        String token = "expired.token";
        willThrow(new TurnstileException(ErrorCode.EXPIRED_TOKEN))
                .given(jwtProvider).parseClaims(token);

        // when & then: 验证经全局异常处理器返回准确的错误码
        mockMvc.perform(get("/api/v1/users/dummy")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(ErrorCode.EXPIRED_TOKEN.getCode()));
    }
}