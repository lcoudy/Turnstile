package com.turnstile.backend.domain.payment.dto;

import java.time.LocalDateTime;

/**
 * 支付完成后返回给用户的详细响应数据。
 */
public record PaymentResponse(
        Long paymentId,
        String status,
        LocalDateTime paidAt,
        Long balance
) {}