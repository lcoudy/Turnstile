package com.turnstile.backend.domain.auth.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 하이브리드 토큰 인가 아키텍처에서 사용하는 권한 레벨 및 타입을 정의합니다.
 */
@Getter
@RequiredArgsConstructor
public enum TokenType {
    IDENTITY(1),
    QUEUE(2),
    PAYMENT(3);

    private final int level;

    /**
     * 현재 토큰의 레벨이 요청된 API의 요구 레벨을 충족하는지 검증합니다.
     * PAYMENT 전용 API는 PAYMENT 토큰만 허용하며, 그 외 API는 요구 레벨 이상의 토큰을 허용합니다.
     */
    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    public boolean hasAccess(TokenType required) {
        if (required == PAYMENT) {
            return this == PAYMENT;
        }
        return this.level >= required.level;
    }
}
