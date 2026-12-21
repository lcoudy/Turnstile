package com.turnstile.backend.global.exception;

import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * 拦截系统全局发生的异常并转换为统一响应格式的处理器。
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    /**
     * 处理业务逻辑执行期间抛出的领域专用异常。
     */
    @ExceptionHandler(TurnstileException.class)
    protected ResponseEntity<ErrorResponse> handleTurnstileException(TurnstileException e) {
        ErrorCode errorCode = e.getErrorCode();

        if (errorCode == null) {
            log.error("[Global] Internal Error | TurnstileException thrown without ErrorCode (message: {})", e.getMessage());
            return handleException(e);
        }

        log.warn("[Global] Business Exception | Fail - Code: {} (message: {})", errorCode.getCode(), e.getMessage());

        return ResponseEntity
                .status(errorCode.getStatus())
                .body(ErrorResponse.of(errorCode));
    }

    /**
     * 将客户端访问不存在 API 端点的异常以 404 错误响应。
     */
    @ExceptionHandler(NoResourceFoundException.class)
    protected ResponseEntity<ErrorResponse> handleNoResourceFoundException(NoResourceFoundException e) {
        log.warn("[Global] Client Exception | Fail - Code: {} (url: {})", ErrorCode.RESOURCE_NOT_FOUND.getCode(), e.getMessage());

        return ResponseEntity
                .status(ErrorCode.RESOURCE_NOT_FOUND.getStatus())
                .body(ErrorResponse.of(ErrorCode.RESOURCE_NOT_FOUND));
    }

    /**
     * 端点存在但 GET/POST 等请求方法不匹配时，以 405 错误响应。
     */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    protected ResponseEntity<ErrorResponse> handleMethodNotSupportedException(HttpRequestMethodNotSupportedException e) {
        log.warn("[Global] Client Exception | Fail - Code: {} (method: {})", ErrorCode.METHOD_NOT_ALLOWED.getCode(), e.getMethod());

        return ResponseEntity
                .status(ErrorCode.METHOD_NOT_ALLOWED.getStatus())
                .body(ErrorResponse.of(ErrorCode.METHOD_NOT_ALLOWED));
    }

    /**
     * 处理由 {@code @Valid} 注解触发的 DTO 参数校验失败异常。
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    protected ResponseEntity<ErrorResponse> handleValidationException(MethodArgumentNotValidException e) {
        String errorMessage = e.getBindingResult().getFieldErrors().stream()
                .map(error -> error.getField() + ": " + error.getDefaultMessage())
                .findFirst()
                .orElse(ErrorCode.INVALID_INPUT_VALUE.getMessage());

        log.warn("[Global] Validation Exception | Fail - Code: {} (message: {})", ErrorCode.INVALID_INPUT_VALUE.getCode(), errorMessage);

        // 使用 ErrorResponse 的 Builder 注入具体错误消息
        return ResponseEntity
                .status(ErrorCode.INVALID_INPUT_VALUE.getStatus())
                .body(ErrorResponse.builder()
                        .status(ErrorCode.INVALID_INPUT_VALUE.getStatus().value())
                        .code(ErrorCode.INVALID_INPUT_VALUE.getCode())
                        .message(errorMessage)
                        .build());
    }

    /**
     * 将 JSON 解析失败以及必填请求参数缺失或类型不匹配的异常以 400 错误响应。
     */
    @ExceptionHandler({
            HttpMessageNotReadableException.class,
            MethodArgumentTypeMismatchException.class,
            MissingServletRequestParameterException.class
    })
    protected ResponseEntity<ErrorResponse> handleRequestBindingException(
            Exception e
    ) {
        log.warn("[Global] Client Exception | Fail - Code: {} (exception: {})", ErrorCode.INVALID_INPUT_VALUE.getCode(), e.getClass().getSimpleName());
        return ResponseEntity.status(ErrorCode.INVALID_INPUT_VALUE.getStatus()).body(ErrorResponse.of(ErrorCode.INVALID_INPUT_VALUE));
    }


    /**
     * 将因数据库悲观锁竞态导致的并发冲突异常以 409 错误响应。
     */
    @ExceptionHandler(PessimisticLockingFailureException.class)
    protected ResponseEntity<ErrorResponse> handleLockConflict(
            PessimisticLockingFailureException e
    ) {
        log.warn("[Global] Concurrency Exception | Fail - Code: {} (message: {})", ErrorCode.CONCURRENCY_CONFLICT.getCode(), e.getMessage());

        return ResponseEntity
                .status(ErrorCode.CONCURRENCY_CONFLICT.getStatus())
                .body(ErrorResponse.of(ErrorCode.CONCURRENCY_CONFLICT));
    }

    /**
     * 将未处理的顶层系统异常以 500 错误响应。
     */
    @ExceptionHandler(Exception.class)
    protected ResponseEntity<ErrorResponse> handleException(Exception e) {
        log.error("[Global] Internal Error | Unexpected error occurred (message: {})", e.getMessage(), e);

        return ResponseEntity
                .status(ErrorCode.INTERNAL_SERVER_ERROR.getStatus())
                .body(ErrorResponse.of(ErrorCode.INTERNAL_SERVER_ERROR));
    }
}