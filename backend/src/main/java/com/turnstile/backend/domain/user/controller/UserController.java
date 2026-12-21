package com.turnstile.backend.domain.user.controller;

import com.turnstile.backend.domain.auth.annotation.LoginUser;
import com.turnstile.backend.domain.user.dto.UserBalanceResponse;
import com.turnstile.backend.domain.user.dto.UserChargeRequest;
import com.turnstile.backend.domain.user.service.UserService;
import com.turnstile.backend.global.exception.ErrorCode;
import com.turnstile.backend.global.exception.TurnstileException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.beans.factory.annotation.Value;

@Slf4j
@Tag(name = "2. User", description = "用户信息及余额管理 API")
@RestController
@RequestMapping("/api/v1/users")
@RequiredArgsConstructor
public class UserController {

    private final UserService userService;

    @Value("${demo.balance-charge-enabled:false}")
    private boolean balanceChargeEnabled; // 是否启用演示用余额充值

    /**
     * 查询当前登录用户的余额。
     */
    @Operation(summary = "查询我的余额", description = "所需权限：**LEVEL 1 (IDENTITY)** 及以上\n\n查询当前登录用户的余额。")
    @GetMapping("/me/balance")
    public ResponseEntity<UserBalanceResponse> getMyBalance(@LoginUser Long userId) {
        log.info("[User] API Request | Get Balance (userId: {})", userId);
        Long balance = userService.getBalance(userId);
        return ResponseEntity.ok(new UserBalanceResponse(userId, balance));
    }

    /**
     * 为当前登录用户的账户充值指定金额。（仅在启用演示用配置的环境中允许）
     */
    @Operation(
            summary = "为我的余额充值（演示用）",
            description = "所需权限：**LEVEL 1 (IDENTITY)** 及以上\n\n"
                    + "仅在启用演示用充值的环境中为当前登录用户本人充值余额。"
    )
    @PatchMapping("/me/balance")
    public ResponseEntity<UserBalanceResponse> chargeBalance(
            @LoginUser Long loginUserId,
            @Valid @RequestBody UserChargeRequest request) {
        if (!balanceChargeEnabled) {
            log.warn("[User] API Request | Charge Balance Denied - Feature is disabled (userId: {}, code: {})", loginUserId, ErrorCode.ACCESS_DENIED.getCode());
            throw new TurnstileException(
                    ErrorCode.ACCESS_DENIED,
                    "시연용 잔액 충전이 비활성화되어 있습니다."
            );
        }

        log.info("[User] API Request | Charge Balance (userId: {}, amount: {})", loginUserId, request.amount());

        Long updatedBalance =
                userService.chargeBalance(loginUserId, request.amount());

        return ResponseEntity.ok(
                new UserBalanceResponse(loginUserId, updatedBalance)
        );
    }
}