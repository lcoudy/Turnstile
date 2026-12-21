package com.turnstile.backend.global.exception;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

/**
 * 定义系统全局使用的错误码、HTTP 状态码及响应消息的枚举类。
 */
@Getter
@RequiredArgsConstructor
public enum ErrorCode {

    // 通用及基础设施故障
    INVALID_INPUT_VALUE(HttpStatus.BAD_REQUEST, "C001", "输入参数无效。"),
    INTERNAL_SERVER_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "C002", "服务器内部发生错误。"),
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "C003", "不支持的 HTTP 请求方法。"),
    RESOURCE_NOT_FOUND(HttpStatus.NOT_FOUND, "C004", "未找到请求的资源。"),
    TOO_MANY_REQUESTS(HttpStatus.TOO_MANY_REQUESTS, "C005", "当前请求过于集中，请稍后重试。"),

    // 认证及用户相关
    USER_NOT_FOUND(HttpStatus.NOT_FOUND, "U001", "未找到该用户。"),
    INSUFFICIENT_BALANCE(HttpStatus.BAD_REQUEST, "U002", "余额不足。"),
    INVALID_TOKEN(HttpStatus.UNAUTHORIZED, "A001", "无效的令牌。"),
    EXPIRED_TOKEN(HttpStatus.UNAUTHORIZED, "A002", "令牌已过期。"),
    ACCESS_DENIED(HttpStatus.FORBIDDEN, "A003", "没有该 API 的访问权限。"),

    // 队列领域
    TICKETING_NOT_OPEN(HttpStatus.BAD_REQUEST, "Q001", "尚未开放购票。"),
    QUEUE_NOT_ACTIVE(HttpStatus.FORBIDDEN, "Q002", "没有队列准入权限或权限已过期。"),

    // 演唱会及座位领域
    CONCERT_NOT_FOUND(HttpStatus.NOT_FOUND, "S001", "演唱会不存在。"),
    SCHEDULE_NOT_FOUND(HttpStatus.NOT_FOUND, "S002", "场次不存在。"),
    SEAT_NOT_FOUND(HttpStatus.NOT_FOUND, "S003", "座位不存在。"),
    SEAT_ALREADY_HELD(HttpStatus.CONFLICT, "S004", "该座位已被锁定或已售出。"),
    TICKETING_CLOSED(HttpStatus.BAD_REQUEST, "S005", "当前演出场次不可购票。"),

    // 预约及支付领域
    RESERVATION_NOT_FOUND(HttpStatus.NOT_FOUND, "P001", "未找到预约信息。"),
    ALREADY_PAID(HttpStatus.BAD_REQUEST, "P002", "该预约已完成支付。"),
    PAYMENT_AMOUNT_MISMATCH(HttpStatus.BAD_REQUEST, "P003", "支付金额不一致。"),
    CONCURRENCY_CONFLICT(HttpStatus.CONFLICT, "P004", "因并发请求导致处理失败。"),
    FORBIDDEN_USER(HttpStatus.FORBIDDEN, "P005", "没有支付权限。"),
    ALREADY_HAS_PENDING_RESERVATION(HttpStatus.BAD_REQUEST, "P006", "已存在待支付的预约记录。"),
    INVALID_SEAT_HOLD(HttpStatus.CONFLICT, "P007", "无法确认有效的座位锁定状态。");;

    private final HttpStatus status;
    private final String code;
    private final String message;
}