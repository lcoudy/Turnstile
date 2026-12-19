package com.turnstile.backend.domain.concert.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.turnstile.backend.domain.concert.dto.SeatBookingDetailDto;
import com.turnstile.backend.domain.concert.entity.Seat;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

public interface SeatMapper extends BaseMapper<Seat> {

    List<Seat> selectAllByScheduleId(@Param("scheduleId") Long scheduleId);

    List<SeatBookingDetailDto> selectBookingDetailsByIds(@Param("seatIds") List<Long> seatIds);

    int holdSeatsConditionally(
            @Param("seatIds") List<Long> seatIds,
            @Param("userId") Long userId,
            @Param("expiresAt") LocalDateTime expiresAt,
            @Param("updatedAt") LocalDateTime updatedAt
    );

    int releaseExpiredSeats(
            @Param("now") LocalDateTime now,
            @Param("updatedAt") LocalDateTime updatedAt
    );

    List<Long> selectScheduleIdsByExpiredSeats(@Param("now") LocalDateTime now);

    int confirmSeats(
            @Param("seatIds") List<Long> seatIds,
            @Param("userId") Long userId,
            @Param("now") LocalDateTime now,
            @Param("updatedAt") LocalDateTime updatedAt
    );

    int deleteAll();
}
