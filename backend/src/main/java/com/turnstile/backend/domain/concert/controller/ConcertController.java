package com.turnstile.backend.domain.concert.controller;

import com.turnstile.backend.domain.concert.dto.ConcertResponse;
import com.turnstile.backend.domain.concert.dto.ConcertScheduleResponse;
import com.turnstile.backend.domain.concert.dto.SeatListResponse;
import com.turnstile.backend.domain.concert.service.ConcertService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 负责演唱会、场次与座位信息查询的控制器。
 */
@Slf4j
@Tag(name = "4. Concert", description = "演唱会、场次、座位信息查询 API")
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class ConcertController {

    private final ConcertService concertService;

    /**
     * 查询所有可购票的演唱会列表。
     */
    @Operation(summary = "查询全部演唱会列表", description = "所需权限：**无（Public）**\n\n查询所有可购票的演唱会列表。")
    @GetMapping("/concerts")
    public ResponseEntity<List<ConcertResponse>> getConcerts() {
        log.info("[Concert] API Request | Get Concerts");
        return ResponseEntity.ok(concertService.getConcerts());
    }

    /**
     * 查询指定演唱会的详细日程（场次）列表。
     */
    @Operation(summary = "查询演唱会详细日程（场次）", description = "所需权限：**无（Public）**\n\n查询指定演唱会的详细日程列表。")
    @GetMapping("/concerts/{concertId}/schedules")
    public ResponseEntity<List<ConcertScheduleResponse>> getSchedules(
            @PathVariable("concertId") Long concertId) {
        log.info("[Concert] API Request | Get Schedules (concertId: {})", concertId);
        return ResponseEntity.ok(concertService.getSchedules(concertId));
    }

    /**
     * 查询指定场次的全部座位状态列表。
     */
    @Operation(summary = "按场次查询全部座位状态", description = "所需权限：**LEVEL 2 (QUEUE)** 及以上\n\n仅通过队列的用户可访问，用于查询指定场次的实时座位状态。")
    @GetMapping("/schedules/{scheduleId}/seats")
    public ResponseEntity<SeatListResponse> getSeats(
            @PathVariable("scheduleId") Long scheduleId) {
        log.info("[Concert] API Request | Get Seats (scheduleId: {})", scheduleId);
        return ResponseEntity.ok(concertService.getSeats(scheduleId));
    }
}