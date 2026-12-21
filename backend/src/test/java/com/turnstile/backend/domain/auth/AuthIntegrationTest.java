package com.turnstile.backend.domain.auth;

import com.turnstile.backend.domain.auth.dto.LoginRequest;
import com.turnstile.backend.support.DatabaseIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 在真实上下文环境中验证从登录到三级权限 API 调用的完整认证流程。
 */
class AuthIntegrationTest extends DatabaseIntegrationTest {

    @Test
    @DisplayName("使用登录签发的 IDENTITY 令牌调用对应权限 API 应通过，调用更高权限 API 应被拒绝")
    void should_handle_tiered_authorization_flow_with_issued_token() throws Exception {
        // given: 使用 DB 中预置的真实用户信息发起登录请求，并从响应中提取令牌
        var login = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest(userA.getUsername()))))
                .andExpect(status().isOk()).andReturn();
        String token = objectMapper.readTree(login.getResponse().getContentAsString()).path("accessToken").asText();

        // when & then 1: 使用签发的令牌 (IDENTITY) 访问 Level 1（用户）余额查询 API -> 成功 (200)
        mockMvc.perform(get("/api/v1/users/me/balance").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(userA.getId()))
                .andExpect(jsonPath("$.balance").value(10000));

        // when & then 2: 使用签发的令牌 (IDENTITY) 访问 Level 3（支付）API -> 权限不足失败 (403)
        mockMvc.perform(post("/api/v1/payments").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("A003"));
    }
}