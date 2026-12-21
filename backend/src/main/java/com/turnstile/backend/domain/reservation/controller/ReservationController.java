package com.turnstile.backend.domain.reservation.controller;

import com.turnstile.backend.domain.auth.annotation.LoginUser;
import com.turnstile.backend.domain.reservation.dto.MyReservationResponse;
import com.turnstile.backend.domain.reservation.dto.ReservationRequest;
import com.turnstile.backend.domain.reservation.dto.ReservationResponse;
import com.turnstile.backend.domain.reservation.service.ReservationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 处理演唱会座位预约及预约记录查询的控制器。
 */
@Slf4j
@Tag(name = "5. Reservation", description = "演唱会座位临时锁座及预约记录查询 API")
@RestController
@RequestMapping("/api/v1/reservations")
@RequiredArgsConstructor
public class ReservationController {

    private final ReservationService reservationService;

    /**
     * 对所选座位发起临时锁座（预约）请求。
     */
    @Operation(summary = "座位临时锁座（预约）", description = "所需权限：**LEVEL 2 (QUEUE)** 及以上\n\n对所选座位进行 5 分 30 秒的临时锁座（HOLD），并签发 **LEVEL 3 (PAYMENT)** 令牌。")
    @PostMapping
    public ResponseEntity<ReservationResponse> reserveSeats(
            @LoginUser Long loginUserId,
            @Valid @RequestBody ReservationRequest request) {

        log.info("[Reservation] API Request | Reserve Seats (userId: {}, concertId: {}, seatCount: {})", loginUserId, request.concertId(), request.seatIds().size());

        ReservationResponse response = reservationService.reserveSeats(loginUserId, request);
        return ResponseEntity.ok(response);
    }

    /**
     * 查询当前登录用户的全部预约记录。
     */
    @Operation(summary = "查询我的预约记录", description = "所需权限：**LEVEL 1 (IDENTITY)** 及以上\n\n按最新顺序查询当前登录用户的全部预约记录。")
    @GetMapping("/my")
    public ResponseEntity<List<MyReservationResponse>> getMyReservations(@LoginUser Long userId) {
        log.info("[Reservation] API Request | Get My Reservations (userId: {})", userId);
        return ResponseEntity.ok(reservationService.getMyReservations(userId));
    }
}