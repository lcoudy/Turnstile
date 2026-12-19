-- ============================================================================
-- Turnstile MySQL 8 空库初始化脚本 (Empty Database Initialization Only)
-- 适用范围：仅用于全新空库或独立新数据卷的初始化建表。
-- 注意：本脚本全部采用 CREATE TABLE IF NOT EXISTS，不会对已有旧表（例如历史 Hibernate/JPA
-- 已建表）自动补齐新增约束或索引（如 uk_payment_group_id、idx_reservation_* 等）。
-- 若需复用已有历史数据库，请先校验存量数据（如重复 payment.group_id、状态枚举值），
-- 再单独编写并执行增量 ALTER TABLE 升级脚本，并通过 SHOW CREATE TABLE 核验。
-- ============================================================================

CREATE TABLE IF NOT EXISTS users (
    id BIGINT NOT NULL AUTO_INCREMENT,
    username VARCHAR(50) NOT NULL,
    name VARCHAR(100) NOT NULL,
    balance BIGINT NOT NULL DEFAULT 0,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_users_username (username)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS concert (
    id BIGINT NOT NULL AUTO_INCREMENT,
    title VARCHAR(200) NOT NULL,
    description TEXT NULL,
    ticketing_start_at DATETIME(6) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS concert_schedule (
    id BIGINT NOT NULL AUTO_INCREMENT,
    concert_id BIGINT NOT NULL,
    concert_date DATETIME(6) NOT NULL,
    total_seats INT NOT NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_concert_schedule_concert_date (concert_id, concert_date),
    CONSTRAINT fk_concert_schedule_concert FOREIGN KEY (concert_id) REFERENCES concert (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS seat (
    id BIGINT NOT NULL AUTO_INCREMENT,
    schedule_id BIGINT NOT NULL,
    seat_no INT NOT NULL,
    price BIGINT NOT NULL,
    status VARCHAR(20) NOT NULL,
    hold_user_id BIGINT NULL,
    hold_expires_at DATETIME(6) NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_seat_schedule_seat_no (schedule_id, seat_no),
    KEY idx_seat_status_hold_expires (status, hold_expires_at),
    CONSTRAINT fk_seat_schedule FOREIGN KEY (schedule_id) REFERENCES concert_schedule (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS reservation (
    id BIGINT NOT NULL AUTO_INCREMENT,
    group_id VARCHAR(50) NOT NULL,
    user_id BIGINT NOT NULL,
    seat_id BIGINT NOT NULL,
    status VARCHAR(20) NOT NULL,
    price BIGINT NOT NULL,
    reserved_at DATETIME(6) NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_reservation_group_id (group_id),
    KEY idx_reservation_user_reserved (user_id, reserved_at),
    KEY idx_reservation_seat_status (seat_id, status),
    KEY idx_reservation_status_updated_at (status, updated_at),
    CONSTRAINT fk_reservation_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT fk_reservation_seat FOREIGN KEY (seat_id) REFERENCES seat (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS payment (
    id BIGINT NOT NULL AUTO_INCREMENT,
    group_id VARCHAR(50) NOT NULL,
    amount BIGINT NOT NULL,
    status VARCHAR(20) NOT NULL,
    paid_at DATETIME(6) NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_payment_group_id (group_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
