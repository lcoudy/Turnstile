package com.turnstile.backend.domain.payment;

import com.turnstile.backend.domain.payment.entity.Payment;
import com.turnstile.backend.domain.payment.entity.PaymentStatus;
import com.turnstile.backend.domain.payment.repository.PaymentRepository;
import com.turnstile.backend.support.RepositoryIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证支付记录实体 JPA 持久化保存的数据层测试。
 */
class PaymentRepositoryTest extends RepositoryIntegrationTest {

    @Autowired private PaymentRepository paymentRepository;

    @Test
    @DisplayName("保存支付记录时应生成标识符并自动记录创建时间")
    void should_persist_payment_history_correctly() {
        // given: 创建支付实体
        Payment payment = Payment.builder()
                .groupId("group-1")
                .amount(150000L)
                .status(PaymentStatus.PAID)
                .paidAt(LocalDateTime.now())
                .build();

        // when: 保存至 DB
        Payment saved = paymentRepository.save(payment);

        // then: 验证标识符及创建日期
        assertThat(saved.getId()).isNotNull();
        assertThat(saved.getCreatedAt()).isNotNull();
    }
}