package com.turnstile.backend.domain.payment.repository;

import com.turnstile.backend.domain.payment.entity.Payment;
import com.turnstile.backend.domain.payment.mapper.PaymentMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
@RequiredArgsConstructor
public class PaymentRepository {

    private final PaymentMapper paymentMapper;

    public Payment save(Payment payment) {
        if (payment.getId() == null) {
            paymentMapper.insert(payment);
        } else {
            paymentMapper.updateById(payment);
        }
        return payment;
    }

    public Optional<Payment> findById(Long id) {
        return Optional.ofNullable(paymentMapper.selectById(id));
    }

    public List<Payment> findAll() {
        return paymentMapper.selectList(null);
    }

    public List<Payment> findAllByGroupId(String groupId) {
        return paymentMapper.selectAllByGroupId(groupId);
    }

    public long count() {
        Long count = paymentMapper.selectCount(null);
        return count != null ? count : 0L;
    }

    public void deleteAllInBatch() {
        paymentMapper.deleteAll();
    }
}
