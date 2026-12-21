package com.turnstile.backend.domain.queue.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 响应客户端轮询请求的排队位置或准入令牌数据。
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record QueueStatusResponse(
        Long concertId,
        Long rank,
        String status,
        String accessToken
) {}