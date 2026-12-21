package com.turnstile.backend.domain.concert.entity;

public enum SeatStatus {
    AVAILABLE, // 可预约
    HOLD,      // 临时锁座（待支付）
    SOLD       // 已售出
}
