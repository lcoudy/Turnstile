package com.turnstile.backend.domain.user.dto;

/**
 * 返回用户标识与当前余额信息的响应数据。
 */
public record UserBalanceResponse(
        Long userId,
        Long balance
) {}