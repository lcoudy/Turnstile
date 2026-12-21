package com.turnstile.backend.global.init;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/**
 * 用于在本地开发及集成测试环境中自动插入基准 (Mock) 数据的初始化类。
 * 配置多场演唱会，以便无需重新构建容器即可验证多种购票场景（开放前、售票中、已结束）。
 */
@Slf4j
@Profile({"local", "perf"}) // 隔离以防止在生产环境中误执行
@Component
@RequiredArgsConstructor
public class DummyDataInitializer implements ApplicationRunner {

    private final JdbcTemplate jdbcTemplate;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        // 若数据已存在则跳过插入逻辑，防止服务器重启时产生重复错误
        Integer userCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM users", Integer.class);
        if (userCount != null && userCount > 0) {
            log.info("[Global] Dummy Data Init | Skipped (reason: Data already exists)");
            return;
        }

        log.info("[Global] Dummy Data Init | Started (Target: 10000 Users, 4 Concerts, 2000 Seats)");

        // 插入 10000 名用户（1~9000 号余额 50 万韩元，9001~10000 号余额 0 韩元，用于边界值测试）
        List<Object[]> userBatchArgs = new ArrayList<>();
        for (int i = 1; i <= 10000; i++) {
            // 1~9000 号余额 50 万韩元，9001~10000 号余额 0 韩元
            long balance = (i <= 9000) ? 500000L : 0L;
            userBatchArgs.add(new Object[]{"user" + i, "테스터" + i, balance});
        }
        jdbcTemplate.batchUpdate(
                "INSERT INTO users (username, name, balance, created_at, updated_at) VALUES (?, ?, ?, NOW(6), NOW(6))",
                userBatchArgs
        );

        // 按状态插入 3 类演唱会（进行中 / 历史已结束 / 未来待开放）
        String insertConcertsSql = "INSERT INTO concert (id, title, description, ticketing_start_at, created_at, updated_at) VALUES " +
                "(1, '[진행중] 턴스타일 스프링 콘서트1', '현재 예매 가능한 기본 콘서트입니다.', '2024-01-01 00:00:00.000000', NOW(6), NOW(6)), " +
                "(2, '[진행중] 턴스타일 스프링 콘서트2', '현재 예매 가능한 기본 콘서트입니다.', '2024-01-01 00:00:00.000000', NOW(6), NOW(6)), " +
                "(3, '[종료] 턴스타일 윈터 콘서트', '이미 예매와 공연이 모두 종료된 콘서트입니다.', '2023-01-01 00:00:00.000000', NOW(6), NOW(6)), " +
                "(4, '[오픈예정] 턴스타일 썸머 콘서트', '아직 예매 시간이 되지 않은 콘서트입니다.', '2026-12-01 00:00:00.000000', NOW(6), NOW(6))";
        jdbcTemplate.execute(insertConcertsSql);

        // 为每场演唱会各插入 1 个场次 (Schedule)
        String insertSchedulesSql = "INSERT INTO concert_schedule (id, concert_id, concert_date, total_seats, created_at, updated_at) VALUES " +
                "(1, 1, '2026-12-24 19:00:00.000000', 500, NOW(6), NOW(6)), " +
                "(2, 2, '2023-12-24 19:00:00.000000', 500, NOW(6), NOW(6)), " +
                "(3, 3, '2023-12-24 19:00:00.000000', 500, NOW(6), NOW(6)), " +
                "(4, 4, '2027-01-01 19:00:00.000000', 500, NOW(6), NOW(6))";
        jdbcTemplate.execute(insertSchedulesSql);

        // 为每个场次各插入 500 个座位，总计 2000 个座位
        String insertSeatsSql = "INSERT INTO seat (schedule_id, seat_no, price, status, created_at, updated_at) " +
                "WITH RECURSIVE cte AS (SELECT 1 AS n UNION ALL SELECT n + 1 FROM cte WHERE n < 500) " +
                "SELECT 1, n, 150000, 'AVAILABLE', NOW(6), NOW(6) FROM cte UNION ALL " +
                "SELECT 2, n, 150000, 'AVAILABLE', NOW(6), NOW(6) FROM cte UNION ALL " +
                "SELECT 3, n, 150000, 'AVAILABLE', NOW(6), NOW(6) FROM cte UNION ALL " +
                "SELECT 4, n, 150000, 'AVAILABLE', NOW(6), NOW(6) FROM cte";
        jdbcTemplate.execute(insertSeatsSql);

        log.info("[Global] Dummy Data Init | Success (Inserted: 10000 Users, 4 Concerts, 4 Schedules, 2000 Seats)");
    }
}