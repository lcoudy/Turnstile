package com.turnstile.backend.domain.auth.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 定义混合令牌鉴权架构中使用的权限级别与类型。
 */
@Getter
@RequiredArgsConstructor
public enum TokenType {
    IDENTITY(1),
    QUEUE(2),
    PAYMENT(3);

    private final int level;

    /**
     * 校验当前令牌的权限级别是否满足所请求 API 的级别要求。
     * PAYMENT 专用 API 仅允许使用 PAYMENT 令牌，其余 API 允许达到或高于要求级别的令牌。
     */
    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    public boolean hasAccess(TokenType required) {
        if (required == PAYMENT) {
            return this == PAYMENT;
        }
        return this.level >= required.level;
    }
}
