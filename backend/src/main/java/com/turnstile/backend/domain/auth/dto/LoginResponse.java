package com.turnstile.backend.domain.auth.dto;

/**
 * 登录成功时返回的用户标识信息及 IDENTITY 访问令牌。
 */
public record LoginResponse(
        Long userId,
        String username,
        String name,
        Long balance,
        String accessToken
) {}