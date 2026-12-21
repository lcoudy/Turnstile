package com.turnstile.backend.domain.user;

import com.turnstile.backend.domain.user.entity.User;
import com.turnstile.backend.domain.user.repository.UserRepository;
import com.turnstile.backend.domain.user.service.UserService;
import com.turnstile.backend.global.exception.ErrorCode;
import com.turnstile.backend.global.exception.TurnstileException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.BDDMockito.given;

/**
 * 验证用户服务业务逻辑及资源校验异常处理的单元测试。
 */
@ExtendWith(MockitoExtension.class)
class UserServiceTest {

    @Mock private UserRepository userRepository;

    @InjectMocks private UserService userService;

    @Test
    @DisplayName("充值金额小于等于 0 时，应抛出 INVALID_INPUT_VALUE 异常")
    void should_throw_exception_when_charge_amount_is_invalid() {
        // given: 设置无效的充值金额
        Long userId = 1L;
        Long invalidAmount = -5000L;

        // when & then: 验证抛出异常及错误码
        TurnstileException exception = assertThrows(TurnstileException.class,
                () -> userService.chargeBalance(userId, invalidAmount));
        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
    }

    @Test
    @DisplayName("尝试扣减超过持有余额的金额时，应抛出 INSUFFICIENT_BALANCE 异常")
    void should_throw_exception_when_balance_is_insufficient() {
        // given: 准备用户信息，并模拟扣减查询更新 0 行（失败）
        Long userId = 1L;
        Long deductAmount = 10000L;
        User user = User.builder().id(userId).balance(5000L).build();
        given(userRepository.findById(userId)).willReturn(Optional.of(user));
        given(userRepository.deductBalance(userId, deductAmount)).willReturn(0);

        // when & then: 验证抛出余额不足异常
        TurnstileException exception = assertThrows(TurnstileException.class,
                () -> userService.deductBalance(userId, deductAmount));
        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INSUFFICIENT_BALANCE);
    }

    @Test
    @DisplayName("查询不存在用户的余额时，应抛出 USER_NOT_FOUND 异常")
    void should_throw_exception_when_user_not_found_on_get_balance() {
        // given: 模拟用户不存在
        Long invalidUserId = 999L;
        given(userRepository.findById(invalidUserId)).willReturn(Optional.empty());

        // when & then: 验证抛出用户不存在异常
        TurnstileException exception = assertThrows(TurnstileException.class,
                () -> userService.getBalance(invalidUserId));
        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.USER_NOT_FOUND);
    }
}