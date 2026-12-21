package com.turnstile.backend.domain.payment.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/**
 * 用于请求支付确认的数据传输对象。
 */
public record PaymentRequest(
        @NotBlank(message = "groupId 为必填项。")
        String groupId,

        @NotNull(message = "支付金额为必填项。")
        @Positive(message = "支付金额必须大于 0。")
        Long amount,

        @NotNull(message = "演唱会 ID 为必填项。")
        @Positive(message = "无效的演唱会 ID。")
        Long concertId
) {}