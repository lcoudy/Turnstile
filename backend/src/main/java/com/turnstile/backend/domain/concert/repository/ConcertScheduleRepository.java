package com.turnstile.backend.domain.concert.repository;

import com.turnstile.backend.domain.concert.entity.ConcertSchedule;
import com.turnstile.backend.domain.concert.mapper.ConcertScheduleMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
@RequiredArgsConstructor
public class ConcertScheduleRepository {

    private final ConcertScheduleMapper concertScheduleMapper;

    public ConcertSchedule save(ConcertSchedule schedule) {
        if (schedule.getId() == null) {
            concertScheduleMapper.insert(schedule);
        } else {
            concertScheduleMapper.updateById(schedule);
        }
        return schedule;
    }

    public Optional<ConcertSchedule> findById(Long id) {
        return Optional.ofNullable(concertScheduleMapper.selectById(id));
    }

    public List<ConcertSchedule> findAllByConcertId(Long concertId) {
        return concertScheduleMapper.selectAllByConcertId(concertId);
    }

    public boolean existsByConcertIdAndConcertDateAfter(Long concertId, LocalDateTime now) {
        return concertScheduleMapper.existsByConcertIdAndConcertDateAfter(concertId, now);
    }

    public List<ConcertSchedule> findAll() {
        return concertScheduleMapper.selectList(null);
    }

    public long count() {
        Long count = concertScheduleMapper.selectCount(null);
        return count != null ? count : 0L;
    }

    public void deleteAllInBatch() {
        concertScheduleMapper.deleteAll();
    }
}
