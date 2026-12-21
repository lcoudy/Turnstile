package com.turnstile.backend.domain.reservation;

import com.turnstile.backend.domain.concert.entity.*;
import com.turnstile.backend.domain.concert.repository.*;
import com.turnstile.backend.domain.reservation.dto.ReservationResponse;
import com.turnstile.backend.domain.user.entity.User;
import com.turnstile.backend.global.exception.ErrorCode;
import com.turnstile.backend.global.exception.TurnstileException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import static org.mockito.Mockito.*;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import com.turnstile.backend.support.ReservationPaymentTestSupport;

/**
 * 验证多线程环境下座位抢占(CAS)并发控制与原子性的集成测试。
 */
class ReservationConcurrencyTest extends ReservationPaymentTestSupport {

    @RepeatedTest(3)
    @DisplayName("防止同一用户重复预约：同一用户同时请求不同座位组合时，仅应创建 1 个待支付预约组")
    void sameUserCannotCreateTwoPendingGroups() throws Exception {
        // when: 同一用户(userA)同时尝试预约不同的座位组合
        List<Object> results = race(
                () -> reserve(userA, seatIds.subList(0, 2)),
                () -> reserve(userA, seatIds.subList(2, 4))
        );

        // then: 仅 1 笔预约成功，其余应因 ALREADY_HAS_PENDING_RESERVATION 异常被拒绝
        assertThat(results.stream().filter(ReservationResponse.class::isInstance).count()).isEqualTo(1);
        assertThat(results).contains(ErrorCode.ALREADY_HAS_PENDING_RESERVATION);

        // then: 验证生成的预约记录与 HOLD 状态座位均严格保持为 2 个
        assertThat(reservations.count()).isEqualTo(2);
        assertThat(seats.findAll().stream().filter(s -> s.getStatus() == SeatStatus.HOLD).count()).isEqualTo(2);
    }

    @Test
    @DisplayName("并发锁座竞态：两名用户同时请求同一座位时，仅应有 1 人成功抢占")
    void differentUsersCannotHoldSameSeat() throws Exception {
        // given: 指定两名用户共同竞争的同一座位
        List<Long> selected = List.of(seatIds.getFirst());

        // when: userA 与 userB 同时尝试锁定同一座位
        List<Object> results = race(
                () -> reserve(userA, selected),
                () -> reserve(userB, selected)
        );

        // then: 仅 1 人成功抢占，另 1 人应因 SEAT_ALREADY_HELD 异常失败
        assertThat(results.stream().filter(ReservationResponse.class::isInstance).count()).isEqualTo(1);

        assertThat(results).contains(ErrorCode.SEAT_ALREADY_HELD);
        assertThat(reservations.count()).isEqualTo(1);
    }

    @Test
    @DisplayName("并发锁座一致性：100 人同时请求同一座位时，仅应有 1 人成功抢占")
    void oneHundredUsersCompetingForOneSeatHaveOneWinner() throws Exception {
        // given: 创建 100 名同时参与竞争的测试用户
        List<User> participants = new ArrayList<>();
        for (int i = 0; i < 100; i++) participants.add(createUser(10000L));

        // when: 100 名用户同时请求第一个座位
        List<Object> results = com.turnstile.backend.support.ConcurrentTestSupport.run(100, index -> {
            try {
                return reserve(participants.get(index), List.of(seatIds.getFirst()));
            } catch (TurnstileException e) {
                return e.getErrorCode();
            }
        });

        // then: 仅 1 人成功，其余 99 人应因 SEAT_ALREADY_HELD 异常失败
        assertThat(results.stream().filter(ReservationResponse.class::isInstance).count()).isEqualTo(1);
        assertThat(results.stream().filter(ErrorCode.class::isInstance).toList()).hasSize(99).allMatch(code -> code == ErrorCode.SEAT_ALREADY_HELD);
        assertThat(reservations.count()).isEqualTo(1);
        assertThat(seats.findById(seatIds.getFirst()).orElseThrow().getStatus()).isEqualTo(SeatStatus.HOLD);
    }

    @Test
    @DisplayName("连座原子性验证：尝试连座购票时若包含任意已被抢占的座位，应抛出异常并整体回滚")
    void partiallyUnavailableSeatGroupRollsBackAllHolds() {
        // given: 先让 userB 正常锁定(HOLD)第二个座位
        reserve(userB, List.of(seatIds.get(1)));

        // when & then: 验证 userA 同时购票第一个(AVAILABLE)和第二个(HOLD)座位时被拒绝
        TurnstileException error = assertThrows(TurnstileException.class, () -> reserve(userA, seatIds.subList(0, 2)));
        assertThat(error.getErrorCode()).isEqualTo(ErrorCode.SEAT_ALREADY_HELD);

        // then: 验证回滚（第一个座位仍保持 AVAILABLE）
        assertThat(seats.findById(seatIds.getFirst()).orElseThrow().getStatus()).isEqualTo(SeatStatus.AVAILABLE);
        assertThat(seats.findById(seatIds.getFirst()).orElseThrow().getHoldUserId()).isNull();
        assertThat(reservations.count()).isEqualTo(1);
    }

    @Test
    @DisplayName("连座交叉竞态：两名用户以相反顺序同时购票连座(A: 1->2, B: 2->1)时，不应发生死锁(Deadlock)且其中一方事务应安全回滚")
    void oppositeSeatOrderCompletesWithoutDeadlock() throws Exception {
        // given: 构造正向(forward)与反向(reverse)座位请求列表
        List<Long> forward = seatIds.subList(0, 2); // A 正向请求
        List<Long> reverse = List.of(forward.get(1), forward.getFirst()); // B 反向请求

        // when: User A 与 User B 同时以交错顺序调用预约逻辑
        List<Object> results = race(() -> reserve(userA, forward), () -> reserve(userB, reverse));

        // then: 不应发生 DB 死锁，一人成功且另一人抛出异常失败
        assertThat(results.stream().filter(ReservationResponse.class::isInstance).count()).isEqualTo(1);
        assertThat(results).contains(ErrorCode.SEAT_ALREADY_HELD);

        // then: 两个座位必须全部归属同一名用户（保证事务回滚完整性）
        var first = seats.findById(forward.getFirst()).orElseThrow();
        var second = seats.findById(forward.get(1)).orElseThrow();
        assertThat(first.getStatus()).isEqualTo(SeatStatus.HOLD);
        assertThat(second.getStatus()).isEqualTo(SeatStatus.HOLD);
        assertThat(first.getHoldUserId()).isEqualTo(second.getHoldUserId());
        assertThat(reservations.count()).isEqualTo(2);
    }
}