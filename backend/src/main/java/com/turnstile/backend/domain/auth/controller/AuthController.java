package com.turnstile.backend.domain.auth.controller;

import com.turnstile.backend.domain.auth.dto.LoginRequest;
import com.turnstile.backend.domain.auth.dto.LoginResponse;
import com.turnstile.backend.domain.auth.service.AuthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 处理用户认证与权限相关请求的控制器。
 */
@Slf4j
@Tag(name = "1. Auth", description = "用户认证与令牌签发 API")
@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    /**
     * 执行用户登录并返回包含认证令牌的信息。
     * @param request 登录请求信息
     * @return 登录成功结果响应
     */
    @Operation(summary = "用户登录", description = "输入用户标识完成登录并获取 **LEVEL 1 (IDENTITY)** 令牌。")
    @PostMapping("/login")
    public ResponseEntity<LoginResponse> login(@Valid @RequestBody LoginRequest request) {
        log.info("[Auth] Login Attempt | (username: {})", request.username());
        LoginResponse response = authService.login(request);
        return ResponseEntity.ok(response);
    }
}