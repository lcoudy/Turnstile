package com.turnstile.backend.domain.auth.service;

import com.turnstile.backend.domain.auth.dto.LoginRequest;
import com.turnstile.backend.domain.auth.dto.LoginResponse;
import com.turnstile.backend.domain.auth.enums.TokenType;
import com.turnstile.backend.domain.auth.provider.JwtProvider;
import com.turnstile.backend.domain.user.entity.User;
import com.turnstile.backend.domain.user.repository.UserRepository;
import com.turnstile.backend.global.exception.ErrorCode;
import com.turnstile.backend.global.exception.TurnstileException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 负责用户认证流程与登录业务逻辑的服务。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {

    private final UserRepository userRepository;
    private final JwtProvider jwtProvider;

    /**
     * 校验用户凭据并生成登录响应信息。
     * @param request 登录请求信息
     * @return 登录结果信息
     */
    public LoginResponse login(LoginRequest request) {
        User user = userRepository.findByUsername(request.username())
                .orElseThrow(() -> new TurnstileException(ErrorCode.USER_NOT_FOUND, "요청 아이디: " + request.username()));

        // 签发 IDENTITY 令牌
        String accessToken = jwtProvider.generateToken(user.getId(), TokenType.IDENTITY);
        log.info("[Auth] Login | Success (userId: {}, username: {})", user.getId(), user.getUsername());

        return new LoginResponse(
                user.getId(),
                user.getUsername(),
                user.getName(),
                user.getBalance(),
                accessToken
        );
    }
}