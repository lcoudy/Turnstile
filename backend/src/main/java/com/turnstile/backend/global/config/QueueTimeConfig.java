package com.turnstile.backend.global.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * 用于注册队列过期时间计算及状态判定基准时钟 (Clock) Bean 的配置类。
 */
@Configuration
public class QueueTimeConfig {

    @Bean
    public Clock queueClock() {
        return Clock.systemUTC();
    }
}