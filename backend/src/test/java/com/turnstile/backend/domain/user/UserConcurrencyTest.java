package com.turnstile.backend.domain.user;

import com.turnstile.backend.domain.user.service.UserService;
import com.turnstile.backend.global.exception.ErrorCode;
import com.turnstile.backend.global.exception.TurnstileException;
import com.turnstile.backend.support.ConcurrentTestSupport;
import com.turnstile.backend.support.DatabaseIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证多线程环境下用户余额原子充值及防超额扣减逻辑的集成测试。
 */
class UserConcurrencyTest extends DatabaseIntegrationTest {
    @Autowired UserService userService;

    @Test
    @DisplayName("同时发起 100 次充值请求时，应在无竞态条件(Race Condition)的情况下准确累计余额")
    void oneHundredConcurrentChargesAreAllApplied() throws Exception {
        // given: 将测试目标用户的初始余额设为 0
        jdbc.update("UPDATE users SET balance = 0 WHERE id = ?", userA.getId());

        // when: 100 个线程同时发起每次 1,000 的充值请求
        var results = ConcurrentTestSupport.run(100, index -> userService.chargeBalance(userA.getId(), 1000L));

        // then: 验证基础余额 0 + (100 * 1000) = 100,000
        assertThat(results).hasSize(100).allMatch(balance -> balance > 0);
        assertThat(userService.getBalance(userA.getId())).isEqualTo(100000L);
    }

    @Test
    @DisplayName("持有余额(5,000)面对 10 次并发 1,000 扣减请求时，应仅成功 5 次并拦截超额扣减")
    void concurrentDeductionsNeverOverdrawBalance() throws Exception {
        // given: 为扣减测试将目标用户余额设为 5,000
        jdbc.update("UPDATE users SET balance = 5000 WHERE id = ?", userA.getId());

        // when: 10 个线程同时尝试每次扣减 1,000
        var results = ConcurrentTestSupport.run(10, index -> {
            try {
                userService.deductBalance(userA.getId(), 1000L);
                return true;
            } catch (TurnstileException e) {
                assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INSUFFICIENT_BALANCE); // 抛出 INSUFFICIENT_BALANCE 异常
                return false;
            }
        });

        // then: 验证恰好 5 次成功、5 次失败（异常），且最终余额为 0
        assertThat(results.stream().filter(Boolean::booleanValue).count()).isEqualTo(5);
        assertThat(results.stream().filter(success -> !success).count()).isEqualTo(5);
        assertThat(userService.getBalance(userA.getId())).isZero();
    }
}