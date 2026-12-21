package com.turnstile.backend.domain.auth.interceptor;

import com.turnstile.backend.domain.auth.enums.TokenType;
import com.turnstile.backend.domain.auth.provider.JwtProvider;
import com.turnstile.backend.global.exception.ErrorCode;
import com.turnstile.backend.global.exception.TurnstileException;
import io.jsonwebtoken.Claims;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * 拦截所有受保护的 API 请求，校验令牌有效性及三级权限（IDENTITY、QUEUE、PAYMENT）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AuthInterceptor implements HandlerInterceptor {

    private final JwtProvider jwtProvider;
    private static final String AUTHORIZATION_HEADER = "Authorization";
    private static final String BEARER_PREFIX = "Bearer ";

    /**
     * 拦截 HTTP 请求并执行令牌校验及基于 URI 的权限鉴权。
     *
     * @param request  HTTP 请求对象
     * @param response HTTP 响应对象
     * @param handler  待执行的处理器
     * @return 鉴权成功时返回 true，失败时抛出异常
     */
    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        // CORS 预检（Preflight）请求直接放行，跳过鉴权处理
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }

        String token = resolveToken(request);
        if (!StringUtils.hasText(token)) {
            log.warn("[Auth] Verify Access | Fail - Token is missing (URI: {})", request.getRequestURI());
            throw new TurnstileException(ErrorCode.INVALID_TOKEN);
        }

        Claims claims = jwtProvider.parseClaims(token);

        Long userId = Long.valueOf(claims.getSubject());

        String typeStr = claims.get("type", String.class);
        if (typeStr == null) {
            throw new TurnstileException(ErrorCode.INVALID_TOKEN);
        }

        TokenType tokenType;
        try {
            tokenType = TokenType.valueOf(typeStr);
        } catch (IllegalArgumentException e) {
            throw new TurnstileException(ErrorCode.INVALID_TOKEN);
        }

        String uri = request.getRequestURI();

        // 按端点（URI）性质应用三级鉴权策略（Fail-Fast）
        if (uri.startsWith("/api/v1/payments")) {
            // LEVEL 3：支付领域仅允许携带 PAYMENT 令牌且包含有效预约组声明的请求
            if (!tokenType.hasAccess(TokenType.PAYMENT)) {
                log.warn("[Auth] Verify Access | Fail - Access Denied for Payment API (userId: {}, type: {})", userId, tokenType.name());
                throw new TurnstileException(
                        ErrorCode.ACCESS_DENIED,
                        "결제 API 접근 권한이 부족합니다."
                );
            }

            String paymentGroupId = claims.get("groupId", String.class);

            if (!StringUtils.hasText(paymentGroupId)) {
                log.warn("[Auth] Verify Access | Fail - GroupId claim is missing in Payment Token (userId: {})", userId);
                throw new TurnstileException(
                        ErrorCode.INVALID_TOKEN,
                        "결제 토큰에 예약 그룹 정보가 없습니다."
                );
            }

            request.setAttribute("paymentGroupId", paymentGroupId);
        } else if (uri.equals("/api/v1/reservations/my")) {
            // LEVEL 1：查询我的购票记录无需通过队列，允许 IDENTITY 及以上令牌
            if (!tokenType.hasAccess(TokenType.IDENTITY)) {
                log.warn("[Auth] Verify Access | Fail - Access Denied for My Reservations API (userId: {}, type: {})", userId, tokenType.name());
                throw new TurnstileException(ErrorCode.ACCESS_DENIED, "마이페이지 접근 권한이 부족합니다.");
            }
        } else if (uri.startsWith("/api/v1/reservations") || uri.startsWith("/api/v1/schedules")) {
            // LEVEL 2：座位查询与预约领域允许 QUEUE 及以上令牌
            if (!tokenType.hasAccess(TokenType.QUEUE)) {
                log.warn("[Auth] Verify Access | Fail - Access Denied for Queue/Reservation API (userId: {}, type: {})", userId, tokenType.name());
                throw new TurnstileException(ErrorCode.ACCESS_DENIED, "대기열 통과 또는 예매 권한이 부족합니다.");
            }
        } else {
            // LEVEL 1：队列轮询与演唱会查询等基础领域允许 IDENTITY 及以上令牌
            if (!tokenType.hasAccess(TokenType.IDENTITY)) {
                log.warn("[Auth] Verify Access | Fail - Access Denied for Base API (userId: {}, type: {})", userId, tokenType.name());
                throw new TurnstileException(ErrorCode.ACCESS_DENIED, "기본 접근 권한이 부족합니다.");
            }
        }

        request.setAttribute("userId", userId);

        return true;
    }

    /**
     * 从 HTTP 请求头中安全提取 Bearer 格式的令牌。
     */
    private String resolveToken(HttpServletRequest request) {
        String bearerToken = request.getHeader(AUTHORIZATION_HEADER);
        if (StringUtils.hasText(bearerToken) && bearerToken.startsWith(BEARER_PREFIX)) {
            return bearerToken.substring(BEARER_PREFIX.length());
        }
        return null;
    }
}