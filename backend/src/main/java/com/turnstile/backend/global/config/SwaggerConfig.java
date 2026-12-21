package com.turnstile.backend.global.config;

import com.turnstile.backend.domain.auth.annotation.LoginUser;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springdoc.core.utils.SpringDocUtils;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 用于 Swagger API 文档自动化的全局配置类。
 * 将基于 JWT 令牌的认证体系集成到 UI 中，并避免暴露不必要的参数。
 */
@Configuration
public class SwaggerConfig {

    // 在类加载时介入 SpringDoc 配置，排除由 ArgumentResolver 在运行时注入的 @LoginUser 参数
    static {
        SpringDocUtils.getConfig().addAnnotationsToIgnore(LoginUser.class);
    }

    @Bean
    public OpenAPI openAPI() {
        String jwtSchemeName = "jwtAuth";

        // 对所有 API 端点全局应用 Authorization 请求头要求
        SecurityRequirement securityRequirement = new SecurityRequirement().addList(jwtSchemeName);

        // 定义 Bearer 方式的 JWT SecurityScheme
        Components components = new Components()
                .addSecuritySchemes(jwtSchemeName, new SecurityScheme()
                        .name(jwtSchemeName)
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT"));

        return new OpenAPI()
                .info(apiInfo())
                .addSecurityItem(securityRequirement)
                .components(components);
    }

    private Info apiInfo() {
        return new Info()
                .title("Turnstile API Document")
                .description("基于高并发流量控制的座位购票系统 Turnstile 的 API 规范文档。<br><br>" +
                        "<b>[鉴权说明]</b><br>" +
                        "Turnstile 采用三级混合令牌策略。请确认各 API 说明中标注的令牌权限后，" +
                        "通过 <b>'Authorize'</b> 注入对应的令牌。<br>" +
                        "<ul>" +
                        "<li><b>LEVEL 1 (IDENTITY)</b> : 登录时签发的基础令牌（用于进入队列）</li>" +
                        "<li><b>LEVEL 2 (QUEUE)</b> : 通过队列时签发的购票令牌（用于锁定座位）</li>" +
                        "<li><b>LEVEL 3 (PAYMENT)</b> : 锁定座位时签发的一次性令牌（用于最终支付）</li>" +
                        "</ul>")
                .version("v1.0.0");
    }
}