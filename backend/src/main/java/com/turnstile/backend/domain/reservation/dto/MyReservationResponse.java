package com.turnstile.backend.domain.reservation.dto;

import com.turnstile.backend.domain.reservation.entity.ReservationStatus;
import java.time.LocalDateTime;

/**
 * 用于个人中心查看预约记录的详细响应数据。
 */
public record MyReservationResponse(
        Long reservationId,
        String groupId,
        String concertTitle,
        LocalDateTime concertDate,
        int seatNo,
        ReservationStatus status,
        long price,
        LocalDateTime reservedAt
) {}