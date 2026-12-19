package com.turnstile.backend.domain.concert.dto;

import com.turnstile.backend.domain.concert.entity.ConcertSchedule;
import com.turnstile.backend.domain.concert.entity.SeatStatus;

import java.time.LocalDateTime;

public record SeatBookingDetailDto(
        Long seatId,
        Long scheduleId,
        Long concertId,
        Integer seatNo,
        Long price,
        SeatStatus status,
        LocalDateTime ticketingStartAt,
        LocalDateTime concertDate
) {
    public boolean isReservable(LocalDateTime now) {
        return ConcertSchedule.isReservable(ticketingStartAt, concertDate, now);
    }
}
