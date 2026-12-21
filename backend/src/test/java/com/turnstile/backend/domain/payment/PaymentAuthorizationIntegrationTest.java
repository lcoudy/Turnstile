package com.turnstile.backend.domain.payment;

import com.turnstile.backend.domain.auth.enums.TokenType;
import com.turnstile.backend.domain.concert.entity.*;
import com.turnstile.backend.domain.concert.repository.*;
import com.turnstile.backend.domain.reservation.dto.ReservationResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import static org.mockito.Mockito.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import com.turnstile.backend.support.ReservationPaymentTestSupport;

/**
 * 验证调用支付 API 时对支付令牌预约组匹配性、Claim 规范及预约所有者权限校验的集成测试。
 */
class PaymentAuthorizationIntegrationTest extends ReservationPaymentTestSupport {

    @Test
    @DisplayName("根据支付令牌的预约组、必需 Claim 及预约所有者是否一致来鉴权放行或拦截支付请求")
    void paymentHttpChecksTokenGroupAndOwner() throws Exception {
        // given: userA 临时锁定 2 个座位并获取支付令牌的状态
        ReservationResponse reserved = reserve(userA, seatIds.subList(0, 2));

        // when & then: 验证令牌预约组与请求体组 ID 不一致时返回 403 响应
        mockMvc.perform(post("/api/v1/payments")
                        .header("Authorization", "Bearer " + reserved.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                paymentRequest("different-group", 2000L))))
                .andExpect(status().isForbidden());

        // when & then: 验证使用缺少组 Claim 的旧版 PAYMENT 令牌请求时返回 401 响应
        String legacyToken = jwtProvider.generateToken(userA.getId(), TokenType.PAYMENT);

        mockMvc.perform(post("/api/v1/payments")
                        .header("Authorization", "Bearer " + legacyToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                paymentRequest(reserved.groupId(), 2000L))))
                .andExpect(status().isUnauthorized());

        // when & then: 即使签名和预约组有效，验证预约所有者不一致的令牌请求时返回 403 响应
        String otherUserToken = jwtProvider.generatePaymentToken(
                userB.getId(),
                reserved.groupId(),
                new java.util.Date(System.currentTimeMillis() + 60000)
        );

        mockMvc.perform(post("/api/v1/payments")
                        .header("Authorization", "Bearer " + otherUserToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                paymentRequest(reserved.groupId(), 2000L))))
                .andExpect(status().isForbidden());

        assertThat(payments.count()).isZero();
        assertThat(users.findById(userA.getId()).orElseThrow().getBalance()).isEqualTo(10000L);

        // when & then: 验证预约所有者与预约组信息均一致的正常令牌请求返回 200 响应并完成支付
        mockMvc.perform(post("/api/v1/payments")
                        .header("Authorization", "Bearer " + reserved.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                paymentRequest(reserved.groupId(), 2000L))))
                .andExpect(status().isOk());

        assertThat(payments.count()).isEqualTo(1);
    }
}