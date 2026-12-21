package com.turnstile.backend.domain.payment.controller;

import com.turnstile.backend.domain.auth.annotation.LoginUser;
import com.turnstile.backend.domain.payment.dto.PaymentRequest;
import com.turnstile.backend.domain.payment.dto.PaymentResponse;
import com.turnstile.backend.domain.payment.service.PaymentService;
import com.turnstile.backend.global.exception.ErrorCode;
import com.turnstile.backend.global.exception.TurnstileException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * 提供座位预约最终支付处理接口的控制器。
 */
@Slf4j
@Tag(name = "6. Payment", description = "座位预约最终支付处理 API")
@RestController
@RequestMapping("/api/v1/payments")
@RequiredArgsConstructor
public class PaymentController {

    private final PaymentService paymentService;

    /**
     * 对临时锁座中的预约订单执行支付。
     */
    @Operation(summary = "执行支付（确认预约）", description = "所需权限：**仅限 LEVEL 3 (PAYMENT)**\n\n使用签发的支付专用令牌扣减余额，并将座位状态最终确认为已售出（SOLD）。")
    @PostMapping
    public ResponseEntity<PaymentResponse> processPayment(
            @LoginUser Long loginUserId,
            @RequestAttribute("paymentGroupId") String paymentGroupId,
            @Valid @RequestBody PaymentRequest request) {
        // 校验支付令牌绑定的预约组与请求体中的预约组是否一致
        if (!paymentGroupId.equals(request.groupId())) {
            log.warn("[Payment] API Request | Process Payment Denied - GroupId mismatch (userId: {}, tokenGroupId: {}, requestGroupId: {})",
                    loginUserId, paymentGroupId, request.groupId());
            throw new TurnstileException(
                    ErrorCode.ACCESS_DENIED,
                    "결제 토큰의 예약 그룹이 일치하지 않습니다."
            );
        }

        log.info("[Payment] API Request | Process Payment (userId: {}, groupId: {}, requestAmount: {})", loginUserId, request.groupId(), request.amount());

        PaymentResponse response = paymentService.processPayment(loginUserId, request);
        return ResponseEntity.ok(response);
    }
}