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
    @DisplayName("예매 오픈 시각 정각부터 예매가 가능하고 직전 시각에는 불가능해야 한다")
    void should_include_opening_time_as_reservable() {
        ConcertSchedule schedule = schedule();

        assertThat(schedule.isReservable(open, open.minusNanos(1))).isFalse();
        assertThat(schedule.isReservable(open, open)).isTrue();
        assertThat(schedule.isReservable(open, open.plusNanos(1))).isTrue();
    }

    @Test
    @DisplayName("공연 시작 시각 정각부터는 예매가 불가능하고 직전 시각까지만 가능해야 한다")
    void should_exclude_concert_start_time_from_reservable() {
        ConcertSchedule schedule = schedule();

        assertThat(schedule.isReservable(open, start.minusNanos(1))).isTrue();
        assertThat(schedule.isReservable(open, start)).isFalse();
        assertThat(schedule.isReservable(open, start.plusNanos(1))).isFalse();
    }
}
