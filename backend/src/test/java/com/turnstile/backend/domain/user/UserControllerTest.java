package com.turnstile.backend.domain.user;

import com.turnstile.backend.domain.auth.enums.TokenType;
import com.turnstile.backend.domain.auth.interceptor.AuthInterceptor;
import com.turnstile.backend.domain.auth.provider.JwtProvider;
import com.turnstile.backend.domain.auth.resolver.LoginUserArgumentResolver;
import com.turnstile.backend.domain.user.controller.UserController;
import com.turnstile.backend.domain.user.service.UserService;
import com.turnstile.backend.global.config.WebConfig;
import com.turnstile.backend.global.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 验证用户领域控制器端点行为及响应规范的测试。
 */
@WebMvcTest(
        controllers = UserController.class,
        properties = {
                "jwt.secret=test-key-for-controller-tests-only",
                "demo.balance-charge-enabled=true"
        }
)
@Import({
        WebConfig.class,
        JwtProvider.class,
        AuthInterceptor.class,
        LoginUserArgumentResolver.class,
        GlobalExceptionHandler.class
})
class UserControllerTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private JwtProvider jwtProvider;
    @Autowired private UserController userController;

    @MockitoBean private UserService userService;

    private String authorization(Long userId) {
        return "Bearer " + jwtProvider.generateToken(userId, TokenType.IDENTITY);
    }

    @Test
    @DisplayName("查询余额成功时，应返回已认证用户的 200 状态码及余额数据")
    void should_return_balance_using_authenticated_user() throws Exception {
        // given: 模拟已认证用户的余额响应
        given(userService.getBalance(1L)).willReturn(1000L);

        // when & then: 调用 API 并验证响应
        mockMvc.perform(get("/api/v1/users/me/balance")
                        .header("Authorization", authorization(1L)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(1))
                .andExpect(jsonPath("$.balance").value(1000));

        verify(userService).getBalance(1L);
    }

    @Test
    @DisplayName("余额充值成功时，应为各自用户返回 200 状态码及累计后的余额数据")
    void should_charge_own_balance_for_each_user() throws Exception {
        // given: 模拟各用户的充值结果
        given(userService.chargeBalance(1L, 100L)).willReturn(1100L);
        given(userService.chargeBalance(2L, 100L)).willReturn(2100L);

        // when & then: 使用各用户令牌调用 API 并验证响应
        mockMvc.perform(patch("/api/v1/users/me/balance")
                        .header("Authorization", authorization(1L))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":100}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(1))
                .andExpect(jsonPath("$.balance").value(1100));

        mockMvc.perform(patch("/api/v1/users/me/balance")
                        .header("Authorization", authorization(2L))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":100}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(2))
                .andExpect(jsonPath("$.balance").value(2100));

        verify(userService).chargeBalance(1L, 100L);
        verify(userService).chargeBalance(2L, 100L);
    }

    @Test
    @DisplayName("即使请求体中包含其他 userId，也应为已认证用户本人账户充值")
    void should_ignore_body_user_id_and_charge_authenticated_user() throws Exception {
        // given: 模拟本人账户充值结果
        given(userService.chargeBalance(1L, 100L)).willReturn(1100L);

        // when & then: 请求体携带其他 userId 调用 API 并验证返回本人 ID
        mockMvc.perform(patch("/api/v1/users/me/balance")
                        .header("Authorization", authorization(1L))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":100,\"userId\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(1));

        verify(userService).chargeBalance(1L, 100L);
    }

    @Test
    @DisplayName("缺少认证令牌的充值请求应返回 401 状态码")
    void should_reject_when_token_is_missing() throws Exception {
        // when & then: 不携带 Authorization 请求头调用 API，验证返回 401 且未调用服务
        mockMvc.perform(patch("/api/v1/users/me/balance")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":100}"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(userService);
    }

    @Test
    @DisplayName("调用原有基于 userId 路径变量的充值端点时，应返回 404 或 405 状态码")
    void should_reject_removed_user_id_path() throws Exception {
        // when & then: 调用已移除的路径，验证返回 404/405 且未调用服务
        mockMvc.perform(patch("/api/v1/users/2/balance")
                        .header("Authorization", authorization(1L))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":100}"))
                .andExpect(result ->
                        assertThat(result.getResponse().getStatus())
                                .isIn(404, 405));

        verifyNoInteractions(userService);
    }

    @Test
    @DisplayName("充值金额小于等于 0 时应返回 400 状态码")
    void should_reject_when_charge_amount_is_zero() throws Exception {
        // when & then: 使用无效金额(0)调用 API，验证返回 400 且未调用服务
        mockMvc.perform(patch("/api/v1/users/me/balance")
                        .header("Authorization", authorization(1L))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":0}"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(userService);
    }

    @Test
    @DisplayName("演示用余额充值功能被禁用时应返回 403 状态码")
    void should_reject_when_demo_charge_is_disabled() throws Exception {
        // given: 关闭演示用余额充值开关
        ReflectionTestUtils.setField(
                userController, "balanceChargeEnabled", false);

        try {
            // when & then: 调用 API 验证返回 403 且未调用服务
            mockMvc.perform(patch("/api/v1/users/me/balance")
                            .header("Authorization", authorization(1L))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"amount\":100}"))
                    .andExpect(status().isForbidden());

            verifyNoInteractions(userService);
        } finally {
            ReflectionTestUtils.setField(
                    userController, "balanceChargeEnabled", true);
        }
    }
}