package com.turnstile.backend.global;

import com.turnstile.backend.domain.concert.entity.*;
import com.turnstile.backend.domain.concert.repository.*;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.assertThat;
import com.turnstile.backend.support.DatabaseIntegrationTest;

/**
 * 验证数据库模式初始化时用于优化查询性能的核心索引是否正常创建的集成测试。
 */
class SchemaIndexIntegrationTest extends DatabaseIntegrationTest {

    @Test
    @DisplayName("全新模式初始化时，用于查询预约组和过期座位的索引应按正确的列顺序创建")
    void queryIndexesAreCreatedForFreshSchema() {
        // given: 定义从 information_schema.STATISTICS 查询指定表及索引组成列顺序的 SQL
        String indexColumnsSql = """
                SELECT GROUP_CONCAT(
                    COLUMN_NAME ORDER BY SEQ_IN_INDEX SEPARATOR ','
                )
                FROM information_schema.STATISTICS
                WHERE TABLE_SCHEMA = DATABASE()
                  AND TABLE_NAME = ?
                  AND INDEX_NAME = ?
                  AND NON_UNIQUE = 1
                """;

        // when: 查询 reservation 表与 seat 表的索引组成列
        String reservationIndexColumns = jdbc.queryForObject(
                indexColumnsSql,
                String.class,
                "reservation",
                "idx_reservation_group_id"
        );

        String seatIndexColumns = jdbc.queryForObject(
                indexColumnsSql,
                String.class,
                "seat",
                "idx_seat_status_hold_expires"
        );

        // then: 验证各索引已按预期的单列及复合列顺序创建
        assertThat(reservationIndexColumns).isEqualTo("group_id");
        assertThat(seatIndexColumns).isEqualTo("status,hold_expires_at");
    }
}