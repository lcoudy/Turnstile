package com.turnstile.backend.domain.reservation.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.util.List;

/**
 * 客户端发起座位预约请求时的输入数据。
 */
public record ReservationRequest(
        @NotNull(message = "concertId 为必填项。")
        @Positive(message = "concertId 必须为正数。")
        Long concertId,

        @NotEmpty(message = "请至少选择 1 个座位。")
        List<
                @NotNull(message = "座位 ID 为必填项。")
                @Positive(message = "座位 ID 必须为正数。")
                        Long
                > seatIds
) {}