package com.turnstile.backend.domain.concert.repository;

import com.turnstile.backend.domain.concert.entity.Concert;
import com.turnstile.backend.domain.concert.mapper.ConcertMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
@RequiredArgsConstructor
public class ConcertRepository {

    private final ConcertMapper concertMapper;

    public Concert save(Concert concert) {
        if (concert.getId() == null) {
            concertMapper.insert(concert);
        } else {
            concertMapper.updateById(concert);
        }
        return concert;
    }

    @Cacheable(cacheNames = "concert:info", key = "#id", unless = "#result == null")
    public Optional<Concert> findById(Long id) {
        return Optional.ofNullable(concertMapper.selectById(id));
    }

    public List<Concert> findAll() {
        return concertMapper.selectAllOrdered();
    }

    public long count() {
        Long count = concertMapper.selectCount(null);
        return count != null ? count : 0L;
    }

    public void deleteAllInBatch() {
        concertMapper.deleteAll();
    }
}
