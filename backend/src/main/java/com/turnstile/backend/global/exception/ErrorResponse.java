package com.turnstile.backend.global.exception;

import lombok.Builder;
import lombok.Getter;

/**
 * 定义发生异常时返回给客户端的统一错误响应结构的数据对象。
 */
@Getter
@Builder
public class ErrorResponse {
    private final int status;
    private final String code;
    private final String message;

    /**
     * 根据错误码创建响应对象。
     * @param errorCode 预定义的错误码对象
     * @return 创建的错误响应对象
     */
    public static ErrorResponse of(ErrorCode errorCode) {
        return ErrorResponse.builder()
                .status(errorCode.getStatus().value())
                .code(errorCode.getCode())
                .message(errorCode.getMessage())
                .build();
    }
}