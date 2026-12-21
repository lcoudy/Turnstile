package com.turnstile.backend.domain.reservation.dto;

import java.time.LocalDateTime;

/**
 * 座位临时锁座成功时返回的预约组信息及支付专用令牌数据。
 */
public record ReservationResponse(
        String groupId,
        String status,
        LocalDateTime expiredAt,
        String accessToken
) {}