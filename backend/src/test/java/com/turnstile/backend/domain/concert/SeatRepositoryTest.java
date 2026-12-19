package com.turnstile.backend.domain.concert;

import com.turnstile.backend.domain.concert.entity.Concert;
import com.turnstile.backend.domain.concert.entity.ConcertSchedule;
import com.turnstile.backend.domain.concert.entity.Seat;
import com.turnstile.backend.domain.concert.entity.SeatStatus;
import com.turnstile.backend.domain.concert.repository.ConcertRepository;
import com.turnstile.backend.domain.concert.repository.ConcertScheduleRepository;
import com.turnstile.backend.domain.concert.repository.SeatRepository;
import com.turnstile.backend.domain.user.entity.User;
import com.turnstile.backend.domain.user.repository.UserRepository;
import com.turnstile.backend.support.RepositoryIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SeatRepositoryTest extends RepositoryIntegrationTest {

    @Autowired SeatRepository repository;
    @Autowired UserRepository userRepository;
    @Autowired ConcertRepository concertRepository;
    @Autowired ConcertScheduleRepository scheduleRepository;

    private Long seatId;
    private Long userId;
    private Long scheduleId;

    @BeforeEach
    void createData() {
        var now = LocalDateTime.now(ZoneId.of("Asia/Seoul"));
        var user = userRepository.save(User.builder().username("seat-query-user").name("테스트").balance(0L).build());
        var concert = concertRepository.save(Concert.builder().title("쿼리 테스트").ticketingStartAt(now.minusDays(1)).build());
        var schedule = scheduleRepository.save(ConcertSchedule.builder()
                .concertId(concert.getId())
                .concertDate(now.plusDays(1))
                .totalSeats(1)
                .build());
        var seat = repository.save(Seat.builder()
                .scheduleId(schedule.getId())
                .seatNo(1)
                .price(1000L)
                .status(SeatStatus.AVAILABLE)
                .build());
        seatId = seat.getId();
        userId = user.getId();
        scheduleId = schedule.getId();
    }

    @Test
    @DisplayName("좌석이 AVAILABLE 상태일 때만 HOLD로 상태가 안전하게 업데이트되어야 한다")
    void should_update_status_to_hold_when_seat_is_available() {
        assertThat(repository.holdSeatsConditionally(List.of(seatId), userId, LocalDateTime.now().plusMinutes(5))).isEqualTo(1);
        assertThat(repository.findById(seatId).orElseThrow().getStatus()).isEqualTo(SeatStatus.HOLD);
    }

    @Test
    @DisplayName("이미 누군가 점유한 HOLD 상태인 좌석에 접근하면 업데이트를 거부하고 0을 반환해야 한다")
    void should_return_zero_when_seat_is_already_held() {
        var expiry = LocalDateTime.now().plusMinutes(5);
        repository.holdSeatsConditionally(List.of(seatId), userId, expiry);

        assertThat(repository.holdSeatsConditionally(List.of(seatId), userId + 1, expiry)).isZero();
    }

    @Test
    @DisplayName("만료 시간이 지난 HOLD 상태의 좌석을 AVAILABLE 상태로 일괄 변경해야 한다")
    void should_release_expired_seats() {
        repository.holdSeatsConditionally(List.of(seatId), userId, LocalDateTime.now().minusMinutes(10));

        assertThat(repository.releaseExpiredSeats(LocalDateTime.now())).isEqualTo(1);
        var seat = repository.findById(seatId).orElseThrow();
        assertThat(seat.getStatus()).isEqualTo(SeatStatus.AVAILABLE);
        assertThat(seat.getHoldUserId()).isNull();
        assertThat(seat.getHoldExpiresAt()).isNull();
    }

    @Test
    @DisplayName("만료된 좌석이 존재하는 회차(Schedule) ID 목록을 정확히 식별해야 한다")
    void should_find_schedule_ids_by_expired_seats() {
        repository.holdSeatsConditionally(List.of(seatId), userId, LocalDateTime.now().minusMinutes(10));

        assertThat(repository.findScheduleIdsByExpiredSeats(LocalDateTime.now())).containsExactly(scheduleId);
    }
}
