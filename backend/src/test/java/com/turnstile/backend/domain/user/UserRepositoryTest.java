package com.turnstile.backend.domain.user;

import com.turnstile.backend.domain.user.entity.User;
import com.turnstile.backend.domain.user.repository.UserRepository;
import com.turnstile.backend.support.RepositoryIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证用户实体的 JPA 持久化及 Auditing 行为的数据层测试。
 */
class UserRepositoryTest extends RepositoryIntegrationTest {

    @Autowired private UserRepository userRepository;

    @Test
    @DisplayName("保存新用户时，应自动记录创建时间与更新时间")
    void should_auto_populate_auditing_fields_on_save() {
        // given: 创建尚未持久化的用户对象
        User user = User.builder()
                .username("test_username")
                .name("test_name")
                .balance(0L)
                .build();

        // when: 保存至数据库（同步到持久化上下文）
        User savedUser = userRepository.save(user);

        // then: 验证 JPA Auditing 已填充时间字段
        assertThat(savedUser.getCreatedAt()).isNotNull();
        assertThat(savedUser.getUpdatedAt()).isNotNull();
    }
}