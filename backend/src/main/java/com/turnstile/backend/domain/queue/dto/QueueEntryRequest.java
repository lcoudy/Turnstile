package com.turnstile.backend.domain.queue.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/**
 * 进入队列的请求数据。
 */
public record QueueEntryRequest(
        @NotNull(message = "concertId 为必填项。")
        @Positive(message = "concertId 必须为正数。")
        Long concertId
) {}