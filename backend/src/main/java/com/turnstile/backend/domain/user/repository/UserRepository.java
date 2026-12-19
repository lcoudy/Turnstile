package com.turnstile.backend.domain.user.repository;

import com.turnstile.backend.domain.user.entity.User;
import com.turnstile.backend.domain.user.mapper.UserMapper;
import com.turnstile.backend.global.config.MybatisPlusConfig;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
@RequiredArgsConstructor
public class UserRepository {

    private final UserMapper userMapper;

    public User save(User user) {
        if (user.getId() == null) {
            userMapper.insert(user);
        } else {
            userMapper.updateById(user);
        }
        return user;
    }

    public Optional<User> findById(Long id) {
        return Optional.ofNullable(userMapper.selectById(id));
    }

    public Optional<User> findByUsername(String username) {
        return Optional.ofNullable(userMapper.selectByUsername(username));
    }

    public Optional<User> findByIdForUpdate(Long userId) {
        return Optional.ofNullable(userMapper.selectByIdForUpdate(userId));
    }

    public int deductBalance(Long userId, Long amount) {
        return userMapper.deductBalance(userId, amount, MybatisPlusConfig.nowMicros());
    }

    public int chargeBalance(Long userId, Long amount) {
        return userMapper.chargeBalance(userId, amount, MybatisPlusConfig.nowMicros());
    }

    public List<User> findAll() {
        return userMapper.selectList(null);
    }

    public long count() {
        Long count = userMapper.selectCount(null);
        return count != null ? count : 0L;
    }

    public void deleteById(Long id) {
        userMapper.deleteById(id);
    }

    public void deleteAllInBatch() {
        userMapper.deleteAll();
    }
}
