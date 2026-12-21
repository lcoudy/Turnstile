package com.turnstile.backend.domain.queue.dto;

/**
 * 返回入队处理结果及当前状态的响应数据。
 */
public record QueueEntryResponse(
        Long concertId,
        Long rank,
        String status
) {}