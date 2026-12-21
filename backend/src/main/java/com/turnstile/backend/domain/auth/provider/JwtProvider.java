package com.turnstile.backend.domain.auth.provider;

import com.turnstile.backend.domain.auth.enums.TokenType;
import com.turnstile.backend.global.exception.ErrorCode;
import com.turnstile.backend.global.exception.TurnstileException;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Date;
import java.util.HexFormat;
import java.util.Set;

/**
 * 负责 JWT 令牌生成、签名校验与解析的工具类。
 */
@Slf4j
@Component
public class JwtProvider {

    private static final int MIN_SECRET_BYTES = 32; // 最小密钥长度（32 字节）

    // 历史公开默认密钥及含双引号的旧兜底值的 SHA-256 指纹（用于拦截禁用）
    private static final Set<String> REJECTED_SECRET_FINGERPRINTS = Set.of(
            "0c44a3ac2062998acec60215c55fa1a9bbdf885484900366e461e7a3dcfb3f8f",
            "92a57fed863e863e59389dd9868a7c5804453e842b9c697b0ba1ffd085319ce4"
    );

    private final SecretKey key;

    public JwtProvider(@Value("${jwt.secret}") String secret) {
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException("JWT secret must be configured.");
        }

        if (secret.codePoints().anyMatch(
                codePoint -> Character.isWhitespace(codePoint)
                        || Character.isSpaceChar(codePoint))) {
            throw new IllegalStateException("JWT secret must not contain whitespace.");
        }

        byte[] secretBytes = secret.getBytes(StandardCharsets.UTF_8);

        if (secretBytes.length < MIN_SECRET_BYTES) {
            throw new IllegalStateException(
                    "JWT secret must contain at least 32 UTF-8 bytes.");
        }

        if (REJECTED_SECRET_FINGERPRINTS.contains(fingerprint(secretBytes))) {
            throw new IllegalStateException(
                    "The previously published JWT secret must not be reused.");
        }

        this.key = Keys.hmacShaKeyFor(secretBytes);
    }

    /**
     * 计算密钥字节数组的 SHA-256 哈希指纹。
    */
    private static String fingerprint(byte[] secretBytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(secretBytes);
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable.");
        }
    }

    /**
     * 使用默认过期时间生成指定类型的 JWT 令牌。
     */
    public String generateToken(Long userId, TokenType type) {
        long now = (new Date()).getTime();
        long defaultValidityInMs = 3600000L; // 默认过期时间（1 小时）
        Date validity = new Date(now + defaultValidityInMs);
        return generateToken(userId, type, validity);
    }

    /**
     * 使用指定过期时间生成指定类型的 JWT 令牌。
     */
    public String generateToken(Long userId, TokenType type, Date expiryDate) {
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .claim("type", type.name())
                .expiration(expiryDate)
                .signWith(key)
                .compact();
    }

    /**
     * 生成包含预约组标识（groupId）的支付专用 JWT 令牌。
     */
    public String generatePaymentToken(
            Long userId,
            String groupId,
            Date expiryDate
    ) {
        if (groupId == null || groupId.isBlank()) {
            throw new IllegalArgumentException("Payment groupId is required.");
        }

        return Jwts.builder()
                .subject(String.valueOf(userId))
                .claim("type", TokenType.PAYMENT.name())
                .claim("groupId", groupId)
                .expiration(expiryDate)
                .signWith(key)
                .compact();
    }

    /**
     * 校验令牌签名并解析返回 Payload（Claims）。
     */
    public Claims parseClaims(String token) {
        try {
            return Jwts.parser()
                    .verifyWith(key)
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
        } catch (ExpiredJwtException e) {
            log.warn("[Auth] Parse Claims | Fail - Token is expired (code: {}, message: {})", ErrorCode.EXPIRED_TOKEN.getCode(), e.getMessage());
            throw new TurnstileException(ErrorCode.EXPIRED_TOKEN);
        } catch (JwtException | IllegalArgumentException e) {
            log.warn("[Auth] Parse Claims | Fail - Token is invalid (code: {}, message: {})", ErrorCode.INVALID_TOKEN.getCode(), e.getMessage());
            throw new TurnstileException(ErrorCode.INVALID_TOKEN);
        }
    }

    /**
     * 校验令牌有效性。
     */
    public void validateToken(String token) {
        parseClaims(token);
    }

    /**
     * 从令牌中提取用户标识。
     */
    public Long extractUserId(String token) {
        return Long.valueOf(parseClaims(token).getSubject());
    }

    /**
     * 从令牌中安全提取并校验权限类型（TokenType）。
     */
    public TokenType extractTokenType(String token) {
        String typeStr = parseClaims(token).get("type", String.class);

        if (typeStr == null) {
            log.warn("[Auth] Extract Token Type | Fail - Type claim is missing");
            throw new TurnstileException(ErrorCode.INVALID_TOKEN);
        }

        try {
            return TokenType.valueOf(typeStr);
        } catch (IllegalArgumentException e) {
            log.warn("[Auth] Extract Token Type | Fail - Unknown Token Type: {}", typeStr);
            throw new TurnstileException(ErrorCode.INVALID_TOKEN);
        }
    }
}