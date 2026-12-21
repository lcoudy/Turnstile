package com.turnstile.backend.domain.auth;

import com.turnstile.backend.domain.auth.dto.LoginRequest;
import com.turnstile.backend.domain.auth.dto.LoginResponse;
import com.turnstile.backend.domain.auth.enums.TokenType;
import com.turnstile.backend.domain.auth.provider.JwtProvider;
import com.turnstile.backend.domain.auth.service.AuthService;
import com.turnstile.backend.domain.user.entity.User;
import com.turnstile.backend.domain.user.repository.UserRepository;
import com.turnstile.backend.global.exception.ErrorCode;
import com.turnstile.backend.global.exception.TurnstileException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.BDDMockito.given;

/**
 * 验证用户认证与登录业务逻辑的单元测试。
 */
@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock private UserRepository userRepository;
    @Mock private JwtProvider jwtProvider;

    @InjectMocks private AuthService authService;

    @Test
    @DisplayName("使用已注册用户名发起登录请求时，应查询并返回用户信息")
    void should_return_user_info_when_login_with_valid_username() {
        // given: Mock 正常登录请求及 DB 中存在的用户
        String targetUsername = "tester";
        LoginRequest request = new LoginRequest(targetUsername);

        User mockUser = User.builder()
                .username(targetUsername)
                .name("실제 유저")
                .balance(50000L)
                .build();
        ReflectionTestUtils.setField(mockUser, "id", 1L);

        given(userRepository.findByUsername(targetUsername)).willReturn(Optional.of(mockUser));
        given(jwtProvider.generateToken(1L, TokenType.IDENTITY)).willReturn("mock-identity-token");

        // when: 执行登录
        LoginResponse response = authService.login(request);

        // then: 验证从 DB 查询出的真实信息是否正确映射
        assertThat(response.userId()).isEqualTo(1L);
        assertThat(response.username()).isEqualTo(targetUsername);
        assertThat(response.name()).isEqualTo("실제 유저");
        assertThat(response.balance()).isEqualTo(50000L);
        assertThat(response.accessToken()).isEqualTo("mock-identity-token");
    }

    @Test
    @DisplayName("使用未注册用户名发起登录请求时，应抛出 USER_NOT_FOUND 异常")
    void should_throw_exception_when_login_with_invalid_username() {
        // given: 设置 DB 中不存在的用户名
        String invalidUsername = "unknown_user";
        LoginRequest request = new LoginRequest(invalidUsername);

        given(userRepository.findByUsername(invalidUsername)).willReturn(Optional.empty());

        // when & then: 验证尝试登录时抛出异常
        TurnstileException exception = assertThrows(TurnstileException.class,
                () -> authService.login(request));
        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.USER_NOT_FOUND);
    }
}