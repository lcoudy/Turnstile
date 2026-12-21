package com.turnstile.backend.domain.reservation.entity;

public enum ReservationStatus {
    PENDING,   // 待支付（预约申请）
    PAID,      // 已支付（预约确认）
    EXPIRED    // 已过期/取消
}
