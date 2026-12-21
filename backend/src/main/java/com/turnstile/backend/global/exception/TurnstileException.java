package com.turnstile.backend.global.exception;

import lombok.Getter;

/**
 * 项目业务逻辑全局使用的顶层自定义异常类。
 */
@Getter
public class TurnstileException extends RuntimeException {
    private final ErrorCode errorCode;

    public TurnstileException(ErrorCode errorCode) {
        super(errorCode.getMessage());
        this.errorCode = errorCode;
    }

    /**
     * 为便于日志记录，在标准消息之外附带具体详细信息以创建异常。
     * @param errorCode 预定义的错误码对象
     * @param detailMessage 用于调试的详细错误消息
     */
    public TurnstileException(ErrorCode errorCode, String detailMessage) {
        super(detailMessage);
        this.errorCode = errorCode;
    }
}