package com.turnstile.backend.domain.auth;

import com.turnstile.backend.domain.auth.enums.TokenType;
import com.turnstile.backend.domain.auth.provider.JwtProvider;
import com.turnstile.backend.global.exception.ErrorCode;
import com.turnstile.backend.global.exception.TurnstileException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.support.PropertySourcesPlaceholderConfigurer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 验证 JWT 令牌生成、解析与有效性校验逻辑的单元测试。
 */
class JwtProviderUnitTest {

    private JwtProvider jwtProvider;
    private final String secretKey = "test-secret-key-must-be-at-least-32-bytes";

    @BeforeEach
    void setUp() {
        jwtProvider = new JwtProvider(secretKey);
    }

    @Test
    @DisplayName("成功生成并提取包含用户标识符和类型的令牌")
    void generateAndExtractTokenSuccess() {
        // given: 设置用户标识符和过期时间
        Long userId = 100L;
        Date expiryDate = new Date(System.currentTimeMillis() + 3600000);

        // when: 生成令牌时指定 TokenType
        String token = jwtProvider.generateToken(userId, TokenType.IDENTITY, expiryDate);
        Long extractedUserId = jwtProvider.extractUserId(token);

        // then: 生成的令牌非空，且提取出的 ID 应一致
        assertThat(token).isNotBlank();
        assertThat(extractedUserId).isEqualTo(userId);
    }

    @Test
    @DisplayName("校验过期令牌时抛出 EXPIRED_TOKEN 异常")
    void validateTokenFailExpired() {
        // given: 使用已过期时间生成令牌
        Date expiredDate = new Date(System.currentTimeMillis() - 1000);
        String token = jwtProvider.generateToken(1L, TokenType.QUEUE, expiredDate);

        // when & then: 验证校验时抛出过期异常
        TurnstileException exception = assertThrows(TurnstileException.class,
                () -> jwtProvider.validateToken(token));
        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.EXPIRED_TOKEN);
    }

    @Test
    @DisplayName("校验伪造令牌时抛出 INVALID_TOKEN 异常")
    void validateTokenFailInvalid() {
        // given: 准备格式错误的令牌字符串
        String invalidToken = "invalid.token.string";

        // when & then: 验证校验时抛出无效令牌异常
        TurnstileException exception = assertThrows(TurnstileException.class,
                () -> jwtProvider.validateToken(invalidToken));
        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_TOKEN);
    }

    @Test
    @DisplayName("从正常令牌中成功提取权限类型")
    void extractTokenTypeSuccess() {
        // given: 生成 PAYMENT 类型令牌
        String token = jwtProvider.generateToken(1L, TokenType.PAYMENT);

        // when: 从令牌中提取权限类型
        TokenType extractedType = jwtProvider.extractTokenType(token);

        // then: 提取出的类型应与 PAYMENT 一致
        assertThat(extractedType).isEqualTo(TokenType.PAYMENT);
    }

    @Test
    @DisplayName("令牌缺少权限类型时抛出 INVALID_TOKEN 异常")
    void extractTokenTypeFailMissingType() {
        // given: 生成缺少权限类型 (type) Claim 的任意令牌
        String tokenWithoutType = Jwts.builder()
                .subject("1")
                .expiration(new Date(System.currentTimeMillis() + 3600000))
                .signWith(Keys.hmacShaKeyFor(secretKey.getBytes(StandardCharsets.UTF_8)))
                .compact();

        // when & then: 验证提取类型时抛出异常及对应错误码
        TurnstileException exception = assertThrows(TurnstileException.class,
                () -> jwtProvider.extractTokenType(tokenWithoutType));
        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_TOKEN);
    }

    @Test
    @DisplayName("提取被篡改为未知权限类型的令牌时抛出 INVALID_TOKEN 异常")
    void extractTokenTypeFailUnknownType() {
        // given: 生成包含不存在权限类型 (HACKER_ADMIN) 的伪造令牌
        String tokenWithUnknownType = Jwts.builder()
                .subject("1")
                .claim("type", "HACKER_ADMIN")
                .expiration(new Date(System.currentTimeMillis() + 3600000))
                .signWith(Keys.hmacShaKeyFor(secretKey.getBytes(StandardCharsets.UTF_8)))
                .compact();

        // when & then: 验证提取类型时抛出异常及对应错误码
        TurnstileException exception = assertThrows(TurnstileException.class,
                () -> jwtProvider.extractTokenType(tokenWithUnknownType));
        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_TOKEN);
    }

    @Test
    @DisplayName("缺失或不合法的 JWT 密钥在构造时应被拒绝")
    void rejectMissingOrInvalidSecrets() {
        // when & then: 验证使用 null、空值、长度不足及含空白字符的密钥构造时抛出异常
        assertThrows(IllegalStateException.class, () -> new JwtProvider(null));
        assertThrows(IllegalStateException.class, () -> new JwtProvider(""));
        assertThrows(IllegalStateException.class, () -> new JwtProvider(" ".repeat(40)));
        assertThrows(IllegalStateException.class, () -> new JwtProvider("a".repeat(31)));

        assertThrows(IllegalStateException.class,
                () -> new JwtProvider("a".repeat(32) + " "));
        assertThrows(IllegalStateException.class,
                () -> new JwtProvider("a".repeat(16) + "\t" + "b".repeat(16)));
        assertThrows(IllegalStateException.class,
                () -> new JwtProvider("a".repeat(16) + "\u00A0" + "b".repeat(16)));
    }

    @Test
    @DisplayName("使用其他签名密钥签发的令牌应以 INVALID_TOKEN 拒绝")
    void rejectTokenSignedWithDifferentKey() {
        // given: 使用不同密钥的 JwtProvider 生成令牌
        JwtProvider otherProvider = new JwtProvider("different-test-key-for-signature-check-2026");

        String token = otherProvider.generateToken(1L, TokenType.IDENTITY);

        // when & then: 验证使用原 Provider 校验时抛出无效令牌异常及错误码
        TurnstileException exception = assertThrows(
                TurnstileException.class,
                () -> jwtProvider.validateToken(token));

        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_TOKEN);
    }

    @Test
    @DisplayName("签名后 payload 被篡改的令牌应被拒绝")
    void rejectTamperedPayload() {
        // given: 任意篡改正常签发令牌的 payload 部分
        String token = jwtProvider.generateToken(1L, TokenType.IDENTITY);
        String[] parts = token.split("\\.");

        String changedPayload = java.util.Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(
                        "{\"sub\":\"999\",\"type\":\"PAYMENT\"}"
                                .getBytes(StandardCharsets.UTF_8));

        String tamperedToken =
                parts[0] + "." + changedPayload + "." + parts[2];

        // when & then: 验证校验被篡改令牌时抛出异常及错误码
        TurnstileException exception = assertThrows(
                TurnstileException.class,
                () -> jwtProvider.validateToken(tamperedToken));

        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_TOKEN);
    }

    @Test
    @DisplayName("未配置 jwt.secret 时 Spring 上下文初始化失败")
    void failContextWhenSecretIsMissing() {
        // when & then: 验证缺少 jwt.secret 属性运行上下文时初始化失败
        new ApplicationContextRunner()
                .withBean(
                        PropertySourcesPlaceholderConfigurer.class,
                        PropertySourcesPlaceholderConfigurer::new)
                .withUserConfiguration(JwtProvider.class)
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    @DisplayName("配置正常 JWT 密钥时 Spring 上下文初始化成功")
    void startContextWhenSecretIsConfigured() {
        // when & then: 验证配置有效 jwt.secret 属性时 Bean 注册及上下文初始化成功
        new ApplicationContextRunner()
                .withBean(
                        PropertySourcesPlaceholderConfigurer.class,
                        PropertySourcesPlaceholderConfigurer::new)
                .withUserConfiguration(JwtProvider.class)
                .withPropertyValues("jwt.secret=" + secretKey)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(JwtProvider.class);
                });
    }
}