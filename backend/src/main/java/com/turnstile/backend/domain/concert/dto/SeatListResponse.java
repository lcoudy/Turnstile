package com.turnstile.backend.domain.concert.dto;

import java.util.List;

/**
 * 指定场次的全部座位列表响应数据。
 */
public record SeatListResponse(
        Long scheduleId,
        List<SeatResponse> seats
) {}