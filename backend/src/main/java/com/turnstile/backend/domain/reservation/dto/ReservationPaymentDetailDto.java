package com.turnstile.backend.domain.reservation.dto;

import com.turnstile.backend.domain.concert.entity.ConcertSchedule;
import com.turnstile.backend.domain.reservation.entity.ReservationStatus;

import java.time.LocalDateTime;

public record ReservationPaymentDetailDto(
        Long reservationId,
        String groupId,
        Long userId,
        Long seatId,
        Long scheduleId,
        Long concertId,
        ReservationStatus status,
        Long price,
        LocalDateTime ticketingStartAt,
        LocalDateTime concertDate
) {
    public boolean isScheduleReservable(LocalDateTime now) {
        return ConcertSchedule.isReservable(ticketingStartAt, concertDate, now);
    }
}
