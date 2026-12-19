package com.turnstile.backend.domain.concert.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.turnstile.backend.domain.concert.entity.Concert;

import java.util.List;

public interface ConcertMapper extends BaseMapper<Concert> {

    List<Concert> selectAllOrdered();

    int deleteAll();
}
