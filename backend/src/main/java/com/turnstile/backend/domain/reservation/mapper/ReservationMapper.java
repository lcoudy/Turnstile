package com.turnstile.backend.domain.reservation.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.turnstile.backend.domain.reservation.dto.MyReservationResponse;
import com.turnstile.backend.domain.reservation.dto.ReservationPaymentDetailDto;
import com.turnstile.backend.domain.reservation.entity.Reservation;
import com.turnstile.backend.domain.reservation.entity.ReservationStatus;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

public interface ReservationMapper extends BaseMapper<Reservation> {

    int insertBatch(List<Reservation> reservations);

    List<ReservationPaymentDetailDto> selectPaymentDetailsByGroupId(@Param("groupId") String groupId);

    List<Reservation> selectAllByGroupId(@Param("groupId") String groupId);

    int expirePendingReservations(@Param("now") LocalDateTime now);

    int confirmReservations(
            @Param("groupId") String groupId,
            @Param("updatedAt") LocalDateTime updatedAt
    );

    List<MyReservationResponse> selectMyReservationsByUserId(@Param("userId") Long userId);

    int deleteExpiredReservationsOlderThan(@Param("targetTime") LocalDateTime targetTime);

    boolean existsByUserIdAndConcertIdAndStatus(
            @Param("userId") Long userId,
            @Param("concertId") Long concertId,
            @Param("status") ReservationStatus status
    );

    int deleteAll();
}
