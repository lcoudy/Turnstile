package com.turnstile.backend.global.config;

import com.baomidou.mybatisplus.core.handlers.MetaObjectHandler;
import org.apache.ibatis.reflection.MetaObject;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;

@Configuration
@MapperScan("com.turnstile.backend.domain.**.mapper")
public class MybatisPlusConfig {

    private static final ZoneId SEOUL_ZONE = ZoneId.of("Asia/Seoul");

    public static LocalDateTime nowMicros() {
        return LocalDateTime.now(SEOUL_ZONE).truncatedTo(ChronoUnit.MICROS);
    }

    @Bean
    public MetaObjectHandler auditMetaObjectHandler() {
        return new MetaObjectHandler() {
            @Override
            public void insertFill(MetaObject metaObject) {
                LocalDateTime now = nowMicros();
                if (getFieldValByName("createdAt", metaObject) == null) {
                    strictInsertFill(metaObject, "createdAt", LocalDateTime.class, now);
                }
                if (getFieldValByName("updatedAt", metaObject) == null) {
                    strictInsertFill(metaObject, "updatedAt", LocalDateTime.class, now);
                }
            }

            @Override
            public void updateFill(MetaObject metaObject) {
                setFieldValByName("updatedAt", nowMicros(), metaObject);
            }
        };
    }
}
