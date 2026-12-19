package com.turnstile.backend.support;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import com.turnstile.backend.domain.concert.repository.ConcertRepository;
import com.turnstile.backend.domain.concert.repository.ConcertScheduleRepository;
import com.turnstile.backend.domain.concert.repository.SeatRepository;
import com.turnstile.backend.domain.payment.repository.PaymentRepository;
import com.turnstile.backend.domain.reservation.repository.ReservationRepository;
import com.turnstile.backend.domain.user.repository.UserRepository;
import com.turnstile.backend.global.config.MybatisPlusConfig;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.jdbc.JdbcTest;
import org.springframework.context.annotation.Import;

@JdbcTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ImportAutoConfiguration(MybatisPlusAutoConfiguration.class)
@Import({
        MybatisPlusConfig.class,
        UserRepository.class,
        ConcertRepository.class,
        ConcertScheduleRepository.class,
        SeatRepository.class,
        ReservationRepository.class,
        PaymentRepository.class
})
public abstract class RepositoryIntegrationTest extends IsolatedIntegrationTest {
}
