package com.turnstile.backend.domain.reservation.scheduler;

import com.turnstile.backend.domain.concert.repository.SeatRepository;
import com.turnstile.backend.domain.reservation.repository.ReservationRepository;
import com.turnstile.backend.global.config.MybatisPlusConfig;
import com.turnstile.backend.global.event.SeatCacheEvictEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
public class SeatHoldScheduler {

    private final SeatRepository seatRepository;
    private final ReservationRepository reservationRepository;
    private final ApplicationEventPublisher eventPublisher;

    @Transactional
    @Scheduled(fixedDelay = 60000)
    public void recoverExpiredSeats() {
        LocalDateTime now = MybatisPlusConfig.nowMicros();

        List<Long> affectedScheduleIds = seatRepository.findScheduleIdsByExpiredSeats(now);
        if (affectedScheduleIds.isEmpty()) {
            return;
        }

        int expiredReservationCount = reservationRepository.expirePendingReservations(now);
        int releasedSeatCount = seatRepository.releaseExpiredSeats(now);

        for (Long scheduleId : affectedScheduleIds) {
            eventPublisher.publishEvent(new SeatCacheEvictEvent(scheduleId));
        }
        log.info("[Reservation] Scheduler Cleanup | Executed (releasedSeats: {}, expiredReservations: {}, evictionEvents: {})",
                releasedSeatCount, expiredReservationCount, affectedScheduleIds.size());
    }
}
