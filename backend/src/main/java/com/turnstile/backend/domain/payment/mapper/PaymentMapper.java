package com.turnstile.backend.domain.payment.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.turnstile.backend.domain.payment.entity.Payment;
import org.apache.ibatis.annotations.Param;

import java.util.List;

public interface PaymentMapper extends BaseMapper<Payment> {

    List<Payment> selectAllByGroupId(@Param("groupId") String groupId);

    int deleteAll();
}
