package com.turnstile.backend.domain.payment.entity;

public enum PaymentStatus {
    PAID,      // 支付成功
    REFUNDED   // 已退款（支付取消）
}
