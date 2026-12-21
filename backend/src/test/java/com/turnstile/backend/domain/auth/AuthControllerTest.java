package com.turnstile.backend.domain.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.turnstile.backend.domain.auth.controller.AuthController;
import com.turnstile.backend.domain.auth.dto.LoginRequest;
import com.turnstile.backend.domain.auth.dto.LoginResponse;
import com.turnstile.backend.domain.auth.provider.JwtProvider;
import com.turnstile.backend.domain.auth.service.AuthService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 验证登录 API 端点行为与响应规范的测试。
 */
@WebMvcTest(AuthController.class)
class AuthControllerTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;

    @MockitoBean private AuthService authService;
    @MockitoBean private JwtProvider jwtProvider;

    @Test
    @DisplayName("发起登录请求时以 JSON 格式返回输入信息及生成的标识符")
    void loginApiSuccess() throws Exception {
        // given: 设置登录请求及预期响应数据
        LoginRequest request = new LoginRequest("tester");
        LoginResponse response = new LoginResponse(1L, "tester", "Mock User", 0L, "mock-identity-token");
        given(authService.login(any(LoginRequest.class))).willReturn(response);

        // when & then: 验证调用 API 时返回的成功状态码与字段值
        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(1L))
                .andExpect(jsonPath("$.username").value("tester"))
                .andExpect(jsonPath("$.accessToken").value("mock-identity-token"));
    }
}