package com.turnstile.backend.domain.concert.dto;

import com.turnstile.backend.domain.concert.entity.Concert;

import java.time.LocalDateTime;

/**
 * 演唱会基本信息响应数据。
 */
public record ConcertResponse(
        Long id,
        String title,
        String description,
        LocalDateTime ticketingStartAt
) {
    public static ConcertResponse from(Concert concert) {
        return new ConcertResponse(
                concert.getId(),
                concert.getTitle(),
                concert.getDescription(),
                concert.getTicketingStartAt()
        );
    }
}