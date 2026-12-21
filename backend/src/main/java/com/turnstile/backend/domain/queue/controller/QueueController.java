package com.turnstile.backend.domain.queue.controller;

import com.turnstile.backend.domain.auth.annotation.LoginUser;
import com.turnstile.backend.domain.queue.service.QueueService;
import com.turnstile.backend.domain.queue.dto.QueueEntryRequest;
import com.turnstile.backend.domain.queue.dto.QueueEntryResponse;
import com.turnstile.backend.domain.queue.dto.QueueStatusResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * 处理演唱会购票的队列入队及状态轮询请求的控制器。
 */
@Slf4j
@Tag(name = "3. Queue", description = "进入队列与状态轮询 API")
@RestController
@RequestMapping("/api/v1/queue")
@RequiredArgsConstructor
public class QueueController {

    private final QueueService queueService;

    /**
     * 将用户加入指定演唱会的等待队列。
     */
    @Operation(summary = "进入队列", description = "所需权限：**LEVEL 1 (IDENTITY)** 及以上\n\n进入所选演唱会的等待队列并获取排队位置。")
    @PostMapping("/entry")
    public ResponseEntity<QueueEntryResponse> enterQueue(
            @LoginUser Long userId,
            @Valid @RequestBody QueueEntryRequest request) {
        log.info("[Queue] API Request | Enter Queue (userId: {}, concertId: {})", userId, request.concertId());
        QueueEntryResponse response = queueService.enterQueue(userId, request);
        return ResponseEntity.ok(response);
    }

    /**
     * 查询用户当前的排队位置或准入状态。
     */
    @Operation(summary = "查询队列状态 (Polling)", description = "所需权限：**LEVEL 1 (IDENTITY)** 及以上\n\n每 3 秒调用一次以确认队列位置，通过队列时返回 **LEVEL 2 (QUEUE)** 令牌。")
    @GetMapping("/status")
    public ResponseEntity<QueueStatusResponse> getQueueStatus(
            @RequestParam Long concertId,
            @LoginUser Long userId) {
        // 由于是轮询请求，设为 debug 级别以防止日常日志刷屏
        log.debug("[Queue] API Request | Get Queue Status (userId: {}, concertId: {})", userId, concertId);
        QueueStatusResponse status = queueService.getQueueStatus(concertId, userId);
        return ResponseEntity.ok(status);
    }
}