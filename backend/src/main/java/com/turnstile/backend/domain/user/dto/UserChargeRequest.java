package com.turnstile.backend.domain.user.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/**
 * 用于用户余额充值的请求数据。
 */
public record UserChargeRequest(
        @NotNull(message = "充值金额为必填项。")
        @Positive(message = "充值金额必须大于 0。")
        Long amount
) {}