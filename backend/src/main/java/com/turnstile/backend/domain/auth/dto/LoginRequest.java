package com.turnstile.backend.domain.auth.dto;

import jakarta.validation.constraints.NotBlank;

public record LoginRequest(
        @NotBlank(message = "账号为必填项。")
        String username
) {}