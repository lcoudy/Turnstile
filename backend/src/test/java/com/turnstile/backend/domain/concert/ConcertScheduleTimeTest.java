package com.turnstile.backend.domain.concert;

import com.turnstile.backend.domain.concert.entity.ConcertSchedule;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class ConcertScheduleTimeTest {

    private final LocalDateTime open = LocalDateTime.of(2026, 11, 8, 12, 0);
    private final LocalDateTime start = open.plusHours(1);

    private ConcertSchedule schedule() {
        return ConcertSchedule.builder()
                .concertId(1L)
                .concertDate(start)
                .build();
    }

    @Test
    @DisplayName("开票前不可预约，从开票时刻起允许预约")
    void should_include_opening_time_as_reservable() {
        ConcertSchedule schedule = schedule();

        assertThat(schedule.isReservable(open, open.minusNanos(1))).isFalse();
        assertThat(schedule.isReservable(open, open)).isTrue();
        assertThat(schedule.isReservable(open, open.plusNanos(1))).isTrue();
    }

    @Test
    @DisplayName("仅演出开始前可预约，从演出开始时刻起不可预约")
    void should_exclude_concert_start_time_from_reservable() {
        ConcertSchedule schedule = schedule();

        assertThat(schedule.isReservable(open, start.minusNanos(1))).isTrue();
        assertThat(schedule.isReservable(open, start)).isFalse();
        assertThat(schedule.isReservable(open, start.plusNanos(1))).isFalse();
    }
}
