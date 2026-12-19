package com.turnstile.backend.domain.user.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.turnstile.backend.domain.user.entity.User;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;

public interface UserMapper extends BaseMapper<User> {

    User selectByUsername(@Param("username") String username);

    User selectByIdForUpdate(@Param("userId") Long userId);

    int deductBalance(
            @Param("userId") Long userId,
            @Param("amount") Long amount,
            @Param("updatedAt") LocalDateTime updatedAt
    );

    int chargeBalance(
            @Param("userId") Long userId,
            @Param("amount") Long amount,
            @Param("updatedAt") LocalDateTime updatedAt
    );

    int deleteAll();
}
