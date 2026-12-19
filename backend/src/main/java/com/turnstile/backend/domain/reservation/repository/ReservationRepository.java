package com.turnstile.backend.domain.reservation.repository;

import com.turnstile.backend.domain.reservation.dto.MyReservationResponse;
import com.turnstile.backend.domain.reservation.dto.ReservationPaymentDetailDto;
import com.turnstile.backend.domain.reservation.entity.Reservation;
import com.turnstile.backend.domain.reservation.entity.ReservationStatus;
import com.turnstile.backend.domain.reservation.mapper.ReservationMapper;
import com.turnstile.backend.global.config.MybatisPlusConfig;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
@RequiredArgsConstructor
public class ReservationRepository {

    private final ReservationMapper reservationMapper;

    public Reservation save(Reservation reservation) {
        if (reservation.getId() == null) {
            reservationMapper.insert(reservation);
        } else {
            reservationMapper.updateById(reservation);
        }
        return reservation;
    }

    public List<Reservation> saveAll(List<Reservation> reservations) {
        if (reservations == null || reservations.isEmpty()) {
            return List.of();
        }
        LocalDateTime now = MybatisPlusConfig.nowMicros();
        for (Reservation reservation : reservations) {
            if (reservation.getCreatedAt() == null) {
                reservation.setCreatedAt(now);
            }
            if (reservation.getUpdatedAt() == null) {
                reservation.setUpdatedAt(now);
            }
        }
        reservationMapper.insertBatch(reservations);
        return reservations;
    }

    public Optional<Reservation> findById(Long id) {
        return Optional.ofNullable(reservationMapper.selectById(id));
    }

    public boolean existsById(Long id) {
        return reservationMapper.selectById(id) != null;
    }

    public List<Reservation> findAll() {
        return reservationMapper.selectList(null);
    }

    public List<Reservation> findAllByGroupId(String groupId) {
        return reservationMapper.selectAllByGroupId(groupId);
    }

    public List<ReservationPaymentDetailDto> findPaymentDetailsByGroupId(String groupId) {
        return reservationMapper.selectPaymentDetailsByGroupId(groupId);
    }

    public int expirePendingReservations(LocalDateTime now) {
        return reservationMapper.expirePendingReservations(now);
    }

    public int confirmReservations(String groupId) {
        return reservationMapper.confirmReservations(groupId, MybatisPlusConfig.nowMicros());
    }

    public List<MyReservationResponse> findMyReservationsByUserId(Long userId) {
        return reservationMapper.selectMyReservationsByUserId(userId);
    }

    public int deleteExpiredReservationsOlderThan(LocalDateTime targetTime) {
        return reservationMapper.deleteExpiredReservationsOlderThan(targetTime);
    }

    public boolean existsByUserIdAndConcertIdAndStatus(
            Long userId,
            Long concertId,
            ReservationStatus status
    ) {
        return reservationMapper.existsByUserIdAndConcertIdAndStatus(userId, concertId, status);
    }

    public long count() {
        Long count = reservationMapper.selectCount(null);
        return count != null ? count : 0L;
    }

    public void deleteAllInBatch() {
        reservationMapper.deleteAll();
    }
}
