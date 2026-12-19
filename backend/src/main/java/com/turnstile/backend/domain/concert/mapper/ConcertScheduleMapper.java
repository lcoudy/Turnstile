package com.turnstile.backend.domain.concert.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.turnstile.backend.domain.concert.entity.ConcertSchedule;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

public interface ConcertScheduleMapper extends BaseMapper<ConcertSchedule> {

    List<ConcertSchedule> selectAllByConcertId(@Param("concertId") Long concertId);

    boolean existsByConcertIdAndConcertDateAfter(
            @Param("concertId") Long concertId,
            @Param("now") LocalDateTime now
    );

    int deleteAll();
}
