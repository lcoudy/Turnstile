package com.turnstile.backend.global;

import com.turnstile.backend.global.exception.ErrorCode;
import com.turnstile.backend.global.exception.ErrorResponse;
import com.turnstile.backend.global.exception.TurnstileException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证异常处理基础设施规范及对象映射行为的测试。
 */
class ExceptionInfrastructureTest {

    @Test
    @DisplayName("TurnstileException 创建时应准确持有传入的 ErrorCode 信息")
    void turnstileExceptionShouldHoldErrorCode() {
        // given: 给定特定领域的错误码
        ErrorCode errorCode = ErrorCode.INSUFFICIENT_BALANCE;

        // when: 创建异常对象
        TurnstileException exception = new TurnstileException(errorCode);

        // then: 传入的错误码与默认消息应保持一致
        assertThat(exception.getErrorCode()).isEqualTo(errorCode);
        assertThat(exception.getMessage()).isEqualTo(errorCode.getMessage());
    }

    @Test
    @DisplayName("包含详细消息的 TurnstileException 应优先持有传入的消息")
    void turnstileExceptionShouldHoldDetailMessage() {
        // given: 给定错误码与用于调试的详细消息
        ErrorCode errorCode = ErrorCode.INVALID_INPUT_VALUE;
        String detailMessage = "입력 필드가 누락되었습니다.";

        // when: 携带详细消息创建异常
        TurnstileException exception = new TurnstileException(errorCode, detailMessage);

        // then: 错误码保持不变，但消息应被详细消息替代
        assertThat(exception.getErrorCode()).isEqualTo(errorCode);
        assertThat(exception.getMessage()).isEqualTo(detailMessage);
    }

    @Test
    @DisplayName("ErrorResponse.of() 应基于 ErrorCode 信息生成符合规范的响应对象")
    void errorResponseOfShouldMapCorrectly() {
        // given: 给定锁座冲突错误码
        ErrorCode errorCode = ErrorCode.SEAT_ALREADY_HELD;

        // when: 转换为响应 DTO
        ErrorResponse response = ErrorResponse.of(errorCode);

        // then: HTTP 状态码、内部错误码及消息应与规范一致
        assertThat(response.getStatus()).isEqualTo(HttpStatus.CONFLICT.value());
        assertThat(response.getCode()).isEqualTo("S004");
        assertThat(response.getMessage()).isEqualTo("이미 선택되었거나 판매 완료된 좌석입니다.");
    }
}