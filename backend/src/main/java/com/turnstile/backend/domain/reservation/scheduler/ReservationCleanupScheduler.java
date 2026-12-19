package com.turnstile.backend.domain.reservation.scheduler;

import com.turnstile.backend.domain.reservation.repository.ReservationRepository;
import com.turnstile.backend.global.config.MybatisPlusConfig;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

@Slf4j
@Component
@RequiredArgsConstructor
public class ReservationCleanupScheduler {

    private final ReservationRepository reservationRepository;

    @Scheduled(cron = "0 0 3 * * *")
    @Transactional
    public void cleanupOldExpiredReservations() {
        LocalDateTime targetTime = MybatisPlusConfig.nowMicros().minusHours(24);
        log.info("[Reservation] Cleanup Scheduler | Started (Target Time: before {})", targetTime);

        int deletedCount = reservationRepository.deleteExpiredReservationsOlderThan(targetTime);
        log.info("[Reservation] Cleanup Scheduler | Completed (Deleted: {} rows)", deletedCount);
    }
}
