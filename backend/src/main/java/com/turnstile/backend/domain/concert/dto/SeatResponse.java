package com.turnstile.backend.domain.concert.dto;

import com.turnstile.backend.domain.concert.entity.Seat;

/**
 * 单个座位的状态及价格信息响应数据。
 */
public record SeatResponse(
        Long seatId,
        Integer seatNo,
        String status,
        Long price
) {
    public static SeatResponse from(Seat seat) {
        return new SeatResponse(
                seat.getId(),
                seat.getSeatNo(),
                seat.getStatus().name(),
                seat.getPrice()
        );
    }
}