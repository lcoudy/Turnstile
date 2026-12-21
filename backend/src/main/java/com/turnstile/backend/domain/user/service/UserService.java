package com.turnstile.backend.domain.user.service;

import com.turnstile.backend.domain.user.repository.UserRepository;
import com.turnstile.backend.global.exception.ErrorCode;
import com.turnstile.backend.global.exception.TurnstileException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 负责用户信息查询及余额扣减/充值业务逻辑的服务。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserService {

    private final UserRepository userRepository;

    /**
     * 扣减用户余额。
     * 余额不足时抛出异常。
     * @param userId 用户标识
     * @param amount 待扣减金额
     * @return 扣减后的最新余额
     */
    @Transactional
    public Long deductBalance(Long userId, Long amount) {
        userRepository.findById(userId).orElseThrow(() -> new TurnstileException(ErrorCode.USER_NOT_FOUND));

        int updatedCount = userRepository.deductBalance(userId, amount);
        if (updatedCount == 0) {
            throw new TurnstileException(ErrorCode.INSUFFICIENT_BALANCE);
        }

        // 由于 clearAutomatically = true 选项已清空持久化上下文，从 DB 重新查询最新状态
        Long remainingBalance = userRepository.findById(userId)
                .orElseThrow(() -> new TurnstileException(ErrorCode.USER_NOT_FOUND))
                .getBalance();
        log.info("[User] Deduct Balance | Success (userId: {}, amount: {})", userId, amount);

        return remainingBalance;
    }

    /**
     * 查询用户的当前余额。
     * @param userId 用户标识
     * @return 当前余额
     */
    @Transactional(readOnly = true)
    public Long getBalance(Long userId) {
        Long balance = userRepository.findById(userId)
                .orElseThrow(() -> new TurnstileException(ErrorCode.USER_NOT_FOUND, "요청 유저 ID: " + userId))
                .getBalance();

        log.info("[User] Get Balance | Success (userId: {})", userId);
        return balance;
    }

    /**
     * 为用户账户充值金额。
     * @param userId 用户标识
     * @param amount 待充值金额
     * @return 充值后的最新余额
     */
    @Transactional
    public Long chargeBalance(Long userId, Long amount) {
        if (amount <= 0) {
            throw new TurnstileException(ErrorCode.INVALID_INPUT_VALUE, "충전 금액은 0보다 커야 합니다.");
        }

        int updatedCount = userRepository.chargeBalance(userId, amount);
        if (updatedCount == 0) {
            throw new TurnstileException(ErrorCode.USER_NOT_FOUND);
        }

        log.info("[User] Charge Balance | Success (userId: {}, amount: {})", userId, amount);

        // 由于 clearAutomatically = true 选项已清空持久化上下文，从 DB 重新查询最新状态
        return userRepository.findById(userId)
                .orElseThrow(() -> new TurnstileException(ErrorCode.USER_NOT_FOUND))
                .getBalance();
    }
}