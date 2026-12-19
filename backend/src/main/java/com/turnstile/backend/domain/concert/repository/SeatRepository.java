package com.turnstile.backend.domain.concert.repository;

import com.turnstile.backend.domain.concert.dto.SeatBookingDetailDto;
import com.turnstile.backend.domain.concert.entity.Seat;
import com.turnstile.backend.domain.concert.mapper.SeatMapper;
import com.turnstile.backend.global.config.MybatisPlusConfig;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
@RequiredArgsConstructor
public class SeatRepository {

    private final SeatMapper seatMapper;

    public Seat save(Seat seat) {
        if (seat.getId() == null) {
            seatMapper.insert(seat);
        } else {
            seatMapper.updateById(seat);
        }
        return seat;
    }

    public Optional<Seat> findById(Long id) {
        return Optional.ofNullable(seatMapper.selectById(id));
    }

    public List<Seat> findAll() {
        return seatMapper.selectList(null);
    }

    public List<Seat> findAllById(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        return seatMapper.selectByIds(ids);
    }

    public List<Seat> findAllByScheduleId(Long scheduleId) {
        return seatMapper.selectAllByScheduleId(scheduleId);
    }

    public List<SeatBookingDetailDto> findBookingDetailsByIds(List<Long> seatIds) {
        if (seatIds == null || seatIds.isEmpty()) {
            return List.of();
        }
        return seatMapper.selectBookingDetailsByIds(seatIds);
    }

    public int holdSeatsConditionally(List<Long> seatIds, Long userId, LocalDateTime expiresAt) {
        if (seatIds == null || seatIds.isEmpty()) {
            return 0;
        }
        return seatMapper.holdSeatsConditionally(seatIds, userId, expiresAt, MybatisPlusConfig.nowMicros());
    }

    public int releaseExpiredSeats(LocalDateTime now) {
        return seatMapper.releaseExpiredSeats(now, MybatisPlusConfig.nowMicros());
    }

    public List<Long> findScheduleIdsByExpiredSeats(LocalDateTime now) {
        return seatMapper.selectScheduleIdsByExpiredSeats(now);
    }

    public int confirmSeats(List<Long> seatIds, Long userId, LocalDateTime now) {
        if (seatIds == null || seatIds.isEmpty()) {
            return 0;
        }
        return seatMapper.confirmSeats(seatIds, userId, now, MybatisPlusConfig.nowMicros());
    }

    public long count() {
        Long count = seatMapper.selectCount(null);
        return count != null ? count : 0L;
    }

    public void deleteAllInBatch() {
        seatMapper.deleteAll();
    }
}
