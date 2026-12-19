# MyBatis-Plus + XML 迁移实现与核验交付报告

- **开发分支**：`feat/mybatis-plus-migration`（基线分支：`main` @ `6354846`，对应上游固定提交 `d6677e491c3ae17426ff73f4e87e688f4e271ac1`）
- **交付范围**：完整移除 `spring-boot-starter-data-jpa` / Hibernate / `EntityManager`，迁移为 **MyBatis-Plus 3.5.10.1 + 显式 Mapper XML + 空库初始化 `schema.sql`**；保留全部原有 API 契约、3-Tier JWT 鉴权、Redis ZSet+Lua 排队准入、Redis 座位缓存 + SETNX 互斥击穿防护、`AFTER_COMMIT` 事务后置事件、行锁与 CAS 并发正确性。暂不引入 MQ、微服务、Flyway 或分库分表，且保持原有支付错误码契约不变。
- **审查修复轮次**：已根据 Codex 独立核验报告（`Turnstile-Review-33477bc`）完成 P1 支付截止时间回归修复、独立回归测试纳入、Matrix-7 确定性双胜者覆盖、`BoundSql` 动态 `EXPLAIN` 升级、空库 DDL 适用范围声明与报告表述严谨化。

---

## 一、实际工具链版本、测试统计与复现命令

### 1. 实测环境版本

| 组件 | 实际运行版本 | 说明 |
| --- | --- | --- |
| OS | Windows 10/11 x64 | 本地独立验证，未触碰实验室或远程数据库 |
| JDK | Eclipse Temurin `21.0.13.1+2-LTS` | 路径：`C:\Users\10202\.jdks\jdk-21.0.13.1+2` |
| Gradle | `9.3.0` | 仓库内置 `backend/gradlew(.bat)` |
| Spring Boot | `3.4.3` | Web / Validation / JDBC / Data Redis / Actuator |
| MyBatis-Plus | `3.5.10.1` | `com.baomidou:mybatis-plus-spring-boot3-starter:3.5.10.1` |
| Docker Engine | Docker Desktop `4.95.0` / Engine `29.8.2` | 供 Testcontainers 启动隔离真实容器 |
| MySQL | `8.0.46` (`mysql:8.0`) | Testcontainers 隔离实例，`REPEATABLE-READ`，`Asia/Seoul` 时区 |
| Redis | `7.4.12` (`redis:7.4-alpine`) | Testcontainers 隔离实例 |

### 2. 基线测试 vs 迁移后全量测试结果对比

| 阶段 | 测试类数 (Suites) | 总执行用例数 (Tests) | 失败 | 错误 | 跳过 | 说明 |
| --- | --- | --- | --- | --- | --- | --- |
| 迁移前上游 JPA 基线 | 40 | 146 | 0 | 0 | 0 | 84 单元/MVC + 62 真实容器集成测试 |
| 迁移初版 (`33477bc`) | 42 | 166 | 0 | 0 | 0 | Codex 独立复测发现 1 个 P1 截止时间回归（原测试未覆盖扣款后跨截止时间停顿） |
| 审查修复后终版（当前分支） | **43** | **173** | **0** | **0** | **0** | 原 146 用例 + 20 项核验矩阵 + 7 项独立审查回归（含 P1 截止时间与确定性双胜者竞争） |

### 3. 一键复现与启动命令

```powershell
# 1. 确保本机 Docker Desktop 已启动，并设置 JDK 21
$env:JAVA_HOME = 'C:\Users\10202\.jdks\jdk-21.0.13.1+2'
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
Set-Location C:\Users\10202\Desktop\Turnstile\backend

# 2. 仅运行无 Docker 依赖的单元测试与 @WebMvcTest 切片测试
.\gradlew.bat unitTest --no-daemon

# 3. 仅运行 Testcontainers (真实 MySQL 8.0.46 + Redis 7.4.12) 集成测试
.\gradlew.bat integrationTest --no-daemon

# 4. 单独运行核验矩阵、独立审查回归与 BoundSql EXPLAIN / SQL 准备次数测试
.\gradlew.bat test --tests "com.turnstile.backend.verification.*" --info --no-daemon

# 5. 全量清理并运行全部 43 个测试类（173 次测试执行）
.\gradlew.bat clean test --no-daemon
```

本地以 `docker-compose` 启动完整服务时，先将根目录 `.env.example` 复制为 `.env` 并填入本地占位密码及至少 32 字节无空白的 `JWT_SECRET`，再使用**全新的空数据库 / 独立数据卷**执行 `docker compose up -d --build`。

---

## 二、API 契约、状态机与异常响应基线

### 1. REST API 契约与 3-Tier JWT 权限要求

| 模块 | 方法与路径 | 最低 Token 级别 | 请求参数 / Body | 成功响应 (200 OK) |
| --- | --- | --- | --- | --- |
| Auth | `POST /api/v1/auth/login` | Public（白名单） | `{"username": "user1"}` | `LoginResponse(userId, username, name, balance, accessToken[IDENTITY])` |
| User | `GET /api/v1/users/me/balance` | `IDENTITY` (L1) | Header `Bearer <token>` | `UserBalanceResponse(userId, balance)` |
| User | `PATCH /api/v1/users/me/balance` | `IDENTITY` (L1) + `demo.balance-charge-enabled=true` | `{"amount": 10000}` | `UserBalanceResponse(userId, balance)` |
| Concert | `GET /api/v1/concerts` | Public（白名单） | 无 | `List<ConcertResponse>`（Redis 缓存 `concert:info:all`） |
| Concert | `GET /api/v1/concerts/{concertId}/schedules` | Public（白名单） | Path `concertId` | `List<ConcertScheduleResponse>`（Redis 缓存 `concert:schedules:{id}`） |
| Queue | `POST /api/v1/queue/entry` | `IDENTITY` (L1) | `{"concertId": 1}` | `QueueEntryResponse(concertId, rank, status[WAITING\|ACTIVE])` |
| Queue | `GET /api/v1/queue/status?concertId={id}` | `IDENTITY` (L1) | Query `concertId` | `QueueStatusResponse(concertId, rank, status[ACTIVE\|WAITING\|INVALID], accessToken?[QUEUE])`（非 ACTIVE 省略 `accessToken` 字段） |
| Seat | `GET /api/v1/schedules/{scheduleId}/seats` | `QUEUE` (L2) | Path `scheduleId` | `SeatListResponse(scheduleId, List<SeatResponse>)` |
| Reservation | `POST /api/v1/reservations` | `QUEUE` (L2) | `{"concertId": 1, "seatIds": [1,2]}` | `ReservationResponse(groupId, status="PENDING", expiredAt, accessToken[PAYMENT+groupId])` |
| Reservation | `GET /api/v1/reservations/my` | `IDENTITY` (L1) | Header `Bearer <token>` | `List<MyReservationResponse>`（按 `reserved_at DESC, id DESC`） |
| Payment | `POST /api/v1/payments` | `PAYMENT` (L3，且 JWT `groupId` 必须与请求 `groupId` 一致) | `{"groupId": "...", "amount": 2000, "concertId": 1}` | `PaymentResponse(paymentId, status="PAID", paidAt, balance)` |

### 2. 核心业务状态机

- **Queue 状态（Redis ZSet）**：`WAITING`（`queue:concert:{id}:waiting`，Score 为自增排队号）→ `ACTIVE`（`queue:concert:{id}:active`，Score 为过期 Epoch 秒）→ 支付提交后 `AFTER_COMMIT` 移除或到期由 Lua/`QueueScheduler` 清理（未在两集合或已过期返回 `INVALID`）。
- **Seat 状态（`seat.status`）**：`AVAILABLE` → `HOLD`（写入 `hold_user_id`、`hold_expires_at`）→ 支付成功转 `SOLD`，或到期由 `SeatHoldScheduler` 回收为 `AVAILABLE`（清空 `hold_user_id = NULL, hold_expires_at = NULL`）。
- **Reservation 状态（`reservation.status`）**：`PENDING` → 支付成功转 `PAID`，或座位锁到期由 `SeatHoldScheduler` 转 `EXPIRED` → `EXPIRED` 满 24 小时（以 `updated_at <= now - 24h` 为准）由 `ReservationCleanupScheduler` 物理删除。
- **Payment 状态（`payment.status`）**：`PAID`（预留枚举 `REFUNDED`）。

### 3. 异常响应契约（`ErrorResponse(status, code, message)`）

| 代码 | HTTP 状态 | 枚举名 | 触发场景 |
| --- | --- | --- | --- |
| `C001` | 400 | `INVALID_INPUT_VALUE` | 参数校验失败、JSON 解析错误、跨场次选座、演出与座位不匹配、座位不存在、超 4 座上限 |
| `C002` | 500 | `INTERNAL_SERVER_ERROR` | 未预期异常（对外隐藏内部堆栈类名） |
| `C003` | 405 | `METHOD_NOT_ALLOWED` | HTTP 方法不匹配 |
| `C004` | 404 | `RESOURCE_NOT_FOUND` | 静态资源或未知端点 |
| `C005` | 429 | `TOO_MANY_REQUESTS` | 座位缓存击穿互斥锁竞争等待 50ms 后仍未命中缓存 |
| `U001` | 404 | `USER_NOT_FOUND` | 用户不存在 |
| `U002` | 400 | `INSUFFICIENT_BALANCE` | 余额条件扣减 `balance >= amount` 影响行数为 0 |
| `A001` | 401 | `INVALID_TOKEN` | 缺失/伪造 Token、缺 `type` 或 `PAYMENT` Token 缺 `groupId` |
| `A002` | 401 | `EXPIRED_TOKEN` | JWT 已过期 |
| `A003` | 403 | `ACCESS_DENIED` | Token 等级不足、支付 Token `groupId` 与请求不一致、演示充值开关关闭 |
| `Q001` | 400 | `TICKETING_NOT_OPEN` | 当前时间早于 `concert.ticketing_start_at` |
| `Q002` | 403 | `QUEUE_NOT_ACTIVE` | 用户不在 Redis `active` 集合或 Score 已小于等于当前时间 |
| `S001` / `S002` / `S003` | 404 | `CONCERT_NOT_FOUND` / `SCHEDULE_NOT_FOUND` / `SEAT_NOT_FOUND` | 演出 / 场次 / 座位不存在 |
| `S004` | 409 | `SEAT_ALREADY_HELD` | 批量条件占座 `updatedRowCount != sortedSeatIds.size()`（整组回滚） |
| `S005` | 400 | `TICKETING_CLOSED` | 无未来场次或当前时间已达/超过 `concert_date`（`!now.isBefore(concertDate)`） |
| `P001` | 404 | `RESERVATION_NOT_FOUND` | `groupId` 无对应预约记录 |
| `P002` | 400 | `ALREADY_PAID` | `confirmReservations`（`WHERE group_id = ? AND status = 'PENDING'`）更新行数为 0（含原项目遗留行为：已过期预约亦返回 `P002`） |
| `P003` | 400 | `PAYMENT_AMOUNT_MISMATCH` | 请求金额与预约组总价不一致 |
| `P004` | 409 | `CONCURRENCY_CONFLICT` | 数据库悲观锁/死锁冲突（`PessimisticLockingFailureException`）或预约组部分状态不一致 |
| `P005` | 403 | `FORBIDDEN_USER` | 支付请求用户非预约组持有人 |
| `P006` | 400 | `ALREADY_HAS_PENDING_RESERVATION` | 同一用户在同一演出下已有 `PENDING` 预约 |
| `P007` | 409 | `INVALID_SEAT_HOLD` | 支付确认座位时非 `HOLD`、持有人不符或 `hold_expires_at <= 实时当前时间`（整事务回滚） |

---

## 三、数据库 DDL、适用范围与 MyBatis-Plus 映射设计

### 1. DDL 适用范围说明（重要）

- 初始化脚本 `backend/src/main/resources/schema.sql` 通过 `spring.sql.init.mode=always` 自动执行，**仅适用于全新空库或独立新数据卷的初始化**。
- 因脚本全部采用 `CREATE TABLE IF NOT EXISTS`，**对已由历史 Hibernate/JPA 建过表的旧库重复执行 `schema.sql` 不会自动修改既有表结构**（例如不会为旧 `payment` 表自动补齐 `uk_payment_group_id` 唯一索引，也不会补齐新增二级索引）。
- 若未来需要复用存量历史数据库，必须先检查存量数据（是否存在重复 `payment.group_id`、非法状态值），再编写独立的增量 `ALTER TABLE` 升级脚本并执行 `SHOW CREATE TABLE` 核验，切勿将重新运行 `schema.sql` 当作升级手段。

### 2. 六张核心表约束与索引

所有时间列统一采用 `DATETIME(6)` 微秒精度，配合 `MybatisPlusConfig` 中的 `MetaObjectHandler`（`Asia/Seoul` 微秒级 `createdAt` / `updatedAt` 自动填充）以及 `local-cache-scope: statement`、`cache-enabled: false`（关闭 MyBatis 会话级一级缓存与二级缓存，避免同事务内读陈旧内存对象）。

| 表名 | 主键 / 外键 | 唯一约束 | 二级索引 | 审计与关键列 |
| --- | --- | --- | --- | --- |
| `users` | PK `id` | `uk_users_username (username)` | — | `balance BIGINT NOT NULL DEFAULT 0`, `created_at/updated_at DATETIME(6)` |
| `concert` | PK `id` | — | — | `ticketing_start_at DATETIME(6) NOT NULL` |
| `concert_schedule` | PK `id`, FK `concert_id -> concert(id)` | — | `idx_concert_schedule_concert_date (concert_id, concert_date)` | `concert_date DATETIME(6) NOT NULL`, `total_seats INT NOT NULL` |
| `seat` | PK `id`, FK `schedule_id -> concert_schedule(id)` | `uk_seat_schedule_seat_no (schedule_id, seat_no)` | `idx_seat_status_hold_expires (status, hold_expires_at)` | `price BIGINT NOT NULL`, `status VARCHAR(20) NOT NULL`, `hold_user_id BIGINT NULL`, `hold_expires_at DATETIME(6) NULL` |
| `reservation` | PK `id`, FK `user_id -> users(id)`, FK `seat_id -> seat(id)` | — | `idx_reservation_group_id (group_id)`<br>`idx_reservation_user_reserved (user_id, reserved_at)`<br>`idx_reservation_seat_status (seat_id, status)`<br>`idx_reservation_status_updated_at (status, updated_at)` | `group_id VARCHAR(50) NOT NULL`, `status VARCHAR(20) NOT NULL`, `price BIGINT NOT NULL`, `reserved_at DATETIME(6)` |
| `payment` | PK `id` | `uk_payment_group_id (group_id)` | — | `group_id VARCHAR(50) NOT NULL`, `amount BIGINT NOT NULL`, `status VARCHAR(20) NOT NULL`, `paid_at DATETIME(6)` |

---

## 四、关键显式 XML SQL、真实 `EXPLAIN` 执行计划与 SQL 准备次数

### 1. 关键 SQL（均位于 `backend/src/main/resources/mapper/*.xml`）

1. **用户行级悲观锁（`UserMapper.xml#selectByIdForUpdate`）**：
   ```sql
   SELECT id, username, name, balance, created_at, updated_at
   FROM users WHERE id = #{userId} FOR UPDATE
   ```
2. **原子防超扣余额（`UserMapper.xml#deductBalance`）**：
   ```sql
   UPDATE users
   SET balance = balance - #{amount}, updated_at = #{updatedAt}
   WHERE id = #{userId} AND balance >= #{amount}
   ```
3. **锁座前单次 3 表 JOIN 校验查询（`SeatMapper.xml#selectBookingDetailsByIds`）**：
   ```sql
   SELECT s.id AS seat_id, s.schedule_id, sc.concert_id, s.seat_no, s.price, s.status,
          c.ticketing_start_at, sc.concert_date
   FROM seat s
   INNER JOIN concert_schedule sc ON s.schedule_id = sc.id
   INNER JOIN concert c ON sc.concert_id = c.id
   WHERE s.id IN (...)
   ORDER BY s.id ASC
   ```
4. **升序去重后的批量条件占座（`SeatMapper.xml#holdSeatsConditionally`）**：
   ```sql
   UPDATE seat
   SET status = 'HOLD', hold_user_id = #{userId}, hold_expires_at = #{expiresAt}, updated_at = #{updatedAt}
   WHERE id IN (...) AND status = 'AVAILABLE'
   ```
5. **单语句多行批量写入预约（`ReservationMapper.xml#insertBatch`）**：
   ```sql
   INSERT INTO reservation (group_id, user_id, seat_id, status, price, reserved_at, created_at, updated_at)
   VALUES (...), (...), ...
   ```
6. **支付前单次 4 表 JOIN 加载预约组上下文（`ReservationMapper.xml#selectPaymentDetailsByGroupId`）**：
   ```sql
   SELECT r.id AS reservation_id, r.group_id, r.user_id, r.seat_id, s.schedule_id,
          sc.concert_id, r.status, r.price, c.ticketing_start_at, sc.concert_date
   FROM reservation r
   INNER JOIN seat s ON r.seat_id = s.id
   INNER JOIN concert_schedule sc ON s.schedule_id = sc.id
   INNER JOIN concert c ON sc.concert_id = c.id
   WHERE r.group_id = #{groupId}
   ORDER BY r.seat_id ASC
   ```
7. **支付条件流转预约与座位确认（`ReservationMapper.xml#confirmReservations` & `SeatMapper.xml#confirmSeats`）**：
   - `PaymentService` 在真实扣款完成后、发起 `confirmSeats` 前重新调用 `MybatisPlusConfig.nowMicros()`，写入 `payment.paidAt` 前再次调用 `MybatisPlusConfig.nowMicros()`，与原 JPA 基线的时间校验语义保持一致。
   ```sql
   UPDATE reservation SET status = 'PAID', updated_at = #{updatedAt}
   WHERE group_id = #{groupId} AND status = 'PENDING';

   UPDATE seat SET status = 'SOLD', updated_at = #{updatedAt}
   WHERE id IN (...) AND status = 'HOLD' AND hold_user_id = #{userId} AND hold_expires_at > #{now};
   ```
8. **过期预约与座位批量回收（`ReservationMapper.xml#expirePendingReservations` & `SeatMapper.xml#releaseExpiredSeats`）**：
   ```sql
   UPDATE reservation r
   INNER JOIN seat s ON r.seat_id = s.id
   SET r.status = 'EXPIRED', r.updated_at = #{now}
   WHERE r.status = 'PENDING' AND s.status = 'HOLD' AND s.hold_expires_at < #{now};

   UPDATE seat
   SET status = 'AVAILABLE', hold_user_id = NULL, hold_expires_at = NULL, updated_at = #{updatedAt}
   WHERE status = 'HOLD' AND hold_expires_at < #{now};
   ```

### 2. MySQL 8.0.46 真实 `EXPLAIN` 实测结果（基于 MyBatis `BoundSql` 动态提取）

由 `SqlExplainAndRoundTripIntegrationTest#matrix9a_explainPlansUseTargetIndexesWithoutFullTableScans` 直接从 `SqlSessionFactory.getConfiguration().getMappedStatement(...).getBoundSql(...)` 提取真实 XML SQL（防止测试 SQL 与 XML 漂移），在 **600 座位 + 300 预约** 空库样本执行 `ANALYZE TABLE` 后采集：

| Mapper Statement | 表别名 | `type` | 实际命中 `key` | 扫描 `rows` | `Extra` 与客观观察 |
| --- | --- | --- | --- | --- | --- |
| `ReservationMapper.selectPaymentDetailsByGroupId` | `r` | `ref` | `idx_reservation_group_id` | 2 | `Using temporary; Using filesort`（组内最多 4 行，当前样本无 `ALL`，大表/高并发下可复测） |
| `ReservationMapper.selectPaymentDetailsByGroupId` | `sc` / `c` / `s` | `index` / `eq_ref` / `eq_ref` | `idx_concert_schedule_concert_date` / `PRIMARY` / `PRIMARY` | 1 / 1 / 1 | 样本 `concert_schedule` 仅 1 行，优化器选 `index` 覆盖扫描 + hash join |
| `ReservationMapper.selectMyReservationsByUserId` | `r` | `ref` | `idx_reservation_user_reserved` | 6 | `Using temporary; Using filesort`（当前样本无 `ALL`，可作为后续慢 SQL 优化素材） |
| `SeatMapper.selectScheduleIdsByExpiredSeats` | `seat` | `range` | `idx_seat_status_hold_expires` | 11 | `Using index condition; Using temporary` |
| `ReservationMapper.expirePendingReservations` | `s` → `r` | `range` → `ref` | `idx_seat_status_hold_expires` → `idx_reservation_seat_status` | 11 → 1 | 过期座位驱动索引关联更新 `reservation` |
| `SeatMapper.releaseExpiredSeats` | `seat` | `range` | `idx_seat_status_hold_expires` | 11 | `Using where; Using temporary` |
| `ReservationMapper.deleteExpiredReservationsOlderThan` | `reservation` | `range` | `idx_reservation_status_updated_at` | 10 | `Using where` |

> **说明**：以上执行计划结论仅针对当前空库与 600 座位 / 300 预约样本；数据量级或分布变化时应重新 `EXPLAIN` 验证。此外，回收链路可能由 `seat` 驱动再锁 `reservation`，而支付链路先更新 `reservation` 再更新 `seat`，两者锁顺序存在差异，并发下可能发生数据库锁冲突并由事务回滚兜底（不宣称永远无死锁）。

### 3. 当前线程 SQL 准备次数实测（N+1 检查）

由 `SqlExplainAndRoundTripIntegrationTest#matrix9b_databaseRoundTripsAreConstantWithoutNPlusOne` 通过 MyBatis `StatementHandler.prepare` 拦截器统计**当前线程执行的 SQL 准备次数**（口径说明：仅统计当前线程 PreparedStatement 准备次数，不包含事务提交/回滚协议包或驱动底层通信；1 座与 4 座语句数相同说明**无随座位数线性增长的 N+1 问题**，并不等同于查询执行成本恒定或端到端延迟同比例下降）：

| 业务操作 | 测试规模 | SQL 准备次数 | SQL 构成与对比说明 |
| --- | --- | --- | --- |
| `reserveSeats`（单座） | 1 座 | **5 次** | ①`users FOR UPDATE` ②`EXISTS pending` ③`3 表 JOIN seats` ④`UPDATE seat HOLD` ⑤`INSERT batch` |
| `reserveSeats`（4 座） | 4 座 | **5 次** | 相比原 JPA 4 座预约（Codex 实测 Hibernate Statistics 为 **8 次**，因 `IDENTITY` 禁用 JDBC batch），减少 3 次 `INSERT` 语句准备 |
| `processPayment`（单座 / 4 座） | 1 座 / 4 座 | **8 次 / 8 次** | ①`users FOR UPDATE` ②`4 表 JOIN group` ③`UPDATE reservation PAID` ④~⑥`UserService.deductBalance`(查-扣-查) ⑦`UPDATE seat SOLD` ⑧`INSERT payment` |
| `getMyReservations` | 跨 2 场演出共 7 条记录 | **1 次** | 单条 4 表 `INNER JOIN` 直接构造 `MyReservationResponse`，无 N+1 |
| `SeatHoldScheduler.recoverExpiredSeats` | 批量过期 3 座 | **3 次** | ①查受影响 `schedule_id` ②批量过期预约 ③批量释放座位 |

---

## 五、九组核验矩阵实测结果（全部在真实 MySQL 8.0.46 + Redis 7.4.12 执行）

测试代码位于 `backend/src/test/java/com/turnstile/backend/verification/`（均针对真实 Testcontainers MySQL 8.0.46 + Redis 7.4.12 执行，无模拟跳过；自动化定时调度在测试基类中关闭并由测试显式触发真实调度逻辑）：

| # | 核验用例 | 测试方法位置 | 实测方式与关键结果 |
| --- | --- | --- | --- |
| 1 | 重复排队和资格过期 | `MigrationVerificationMatrixIntegrationTest#matrix1_*`、`QueueExpiryIntegrationTest` | 重复入队 `rank=0` 且 `ticket_counter=2` 不变；6 人等待下 `maxCapacity=5, batchSize=2` 三轮准入分别为 `2, 2, 1`（批次与总容量分别生效）；过期活跃用户锁座返回 `Q002`，预约=0，座位保持 `AVAILABLE` |
| 2 | 100 人同时抢 1 座 | `MigrationVerificationMatrixIntegrationTest#matrix2_*`、`ReservationConcurrencyTest` | 100 名真实活跃用户并发抢 1 座：精确 `1` 成功、`99` 个 `S004`，`seat.hold_user_id == reservation.user_id == winnerId`，有效预约=1 |
| 3 | A1+A2 与 A2+A3 交叉竞争 | `MigrationVerificationMatrixIntegrationTest#matrix3_*`、`PaymentDeadlineAndDeterministicRaceIntegrationTest#forceOverlappingSeatReservationOrder` | 既覆盖随机并发（含交换输入顺序 `[A2,A1]` vs `[A3,A2]`），也通过外层事务确定性强制左组先更新与右组先更新各一次：败方等待行锁后均返回 `S004`，失败方独占座位保持 `AVAILABLE` 且可被第三人预订 |
| 4 | 同一用户同时提交不同座位 | `MigrationVerificationMatrixIntegrationTest#matrix4_*`、`ReservationConcurrencyTest` | 同一用户 4 并发提交 4 个不同座位：仅 `1` 成功、`3` 个 `P006`，仅 1 座 `HOLD`；双事务实测 T1 持 `SELECT ... FOR UPDATE` 期间 T2 真实阻塞 |
| 5 | 10 次重复支付 | `MigrationVerificationMatrixIntegrationTest#matrix5_*`、`PaymentIntegrationTest` | 同组 10 并发支付：`1` 成功（`10000 -> 8000`）、`9` 个 `P002`，仅 1 条 `payment` 流水（受 CAS 与 `uk_payment_group_id` 双保护），真实 Redis 活跃队列与座位缓存均 `AFTER_COMMIT` 清理 |
| 6 | 余额不足、部分座位过期、持有人变化 | `MigrationVerificationMatrixIntegrationTest#matrix6_*`、`PaymentIntegrationTest` | 3 座组（总额 3000）：余额 `2999` 报 `U002`、仅第 2 座过期报 `P007`、仅第 3 座持有人变更报 `P007`；三者均整事务回滚，无部分 `SOLD` 或部分扣款 |
| 7 | 到期释放与支付竞争（含跨截止时间回归） | `PaymentDeadlineAndDeterministicRaceIntegrationTest#deadlineAfterRealDebitBeforeSeatUpdate`、`#forceBothWinnersBetweenPaymentAndRecovery`、`MigrationVerificationMatrixIntegrationTest#matrix7_*` | ①**真实扣款后跨截止时间停顿（P1 回归）**：扣款 `9000` 后停顿越过 `hold_expires_at` 约 200ms，确认座位重新取时返回 `P007`，完整回滚为 `10000/PENDING/HOLD/0`；②**确定性双胜者覆盖**：强控支付先更新得 `9000/PAID/SOLD/1`（后续回收不破坏），强控回收先更新得 `10000/EXPIRED/AVAILABLE/0`（支付返回 `P002`），且均验证并发方真实等待锁；③**10 轮临界随机竞争**：首轮状态与后续回收分开校验，零“已扣款但座位被释放”裂脑态 |
| 8 | 旧缓存回填与回滚保护 | `ConcertCacheIntegrationTest`、`MigrationVerificationMatrixIntegrationTest#matrix8_*`、`PaymentDeadlineAndDeterministicRaceIntegrationTest#rollbackAfterEventPublicationPreservesSeatCache` | 慢读回填陈旧 `AVAILABLE` 快照时 DB 条件更新拦截重复锁座（`S004`），TTL 到期后自动恢复（实测约 `2030ms`）；已发布 `SeatCacheEvictEvent` 后外层事务回滚，原有 Redis 缓存保留、预约清零、全座恢复 `AVAILABLE`；提交后 Redis 故障不回滚已提交支付；`concert:info:{id}` 命中 Redis 仅查库 1 次 |
| 9 | 查询与索引 | `SchemaIndexIntegrationTest`、`SqlExplainAndRoundTripIntegrationTest`、`PaymentDeadlineAndDeterministicRaceIntegrationTest#emptySchemaInitializationCreatesExpectedConstraints` | 空库 DDL 约束与索引列序核验通过；6 条 XML `BoundSql` 在样本下 `EXPLAIN` 均命中目标索引（无 `ALL`）；SQL 准备次数实测无 N+1 |

---

## 六、已知差异与待后续演进事项

### 1. 与原 JPA 版本的已知差异

1. **批量插入预约 SQL 次数优化**：原 JPA 因 `GenerationType.IDENTITY` 无法启用 Hibernate JDBC batch，`saveAll` 插入 4 座需 4 次 `INSERT`；现 `ReservationMapper.xml#insertBatch` 使用单条多值 `INSERT` + `useGeneratedKeys="true"`，4 座预约的 SQL 准备次数由 8 次降为 5 次。
2. **实体去关联化与显式 JOIN DTO**：六类实体不再持有 JPA `@ManyToOne` 代理引用，改为显式外键列（`concertId`、`scheduleId`、`userId`、`seatId`），跨表读取统一通过 XML `<constructor>` 映射至 `SeatBookingDetailDto`、`ReservationPaymentDetailDto`、`MyReservationResponse`。
3. **状态列与金额列 DDL 约束差异**：
   - 原 Hibernate 在 MySQL 8 自动生成的 `seat.status`、`reservation.status`、`payment.status` 为可空 `ENUM(...)`；当前 `schema.sql` 采用 `VARCHAR(20) NOT NULL`（非空约束更严格，便于后续状态机演进，但未在数据库层设置 `ENUM` 或 `CHECK` 取值约束，取值由 Java 枚举与 MyBatis 类型处理器约束）。
   - `users.balance`、`seat.price`、`reservation.price`、`payment.amount` 为 `BIGINT NOT NULL`，扣款依赖 `WHERE balance >= #{amount}` 条件保护，未设置表级非负 `CHECK` 约束。
4. **支付表唯一键加固（仅空库自动生效）**：`schema.sql` 新增 `UNIQUE KEY uk_payment_group_id (group_id)`；仅对空库建表生效，旧库升级需独立 DDL。
5. **配置脱敏**：移除 `application.yml` 与 `docker-compose.yml` 中的明文默认密码，改为环境变量占位符并提供 `.env.example`。
6. **MyBatis 缓存隔离**：显式配置 `local-cache-scope: statement` 与 `cache-enabled: false`，避免一级会话缓存屏蔽同事务内最新行状态。

### 2. 保留基线行为与待后续演进事项（不在本次迁移范围）

- **过期预约支付返回 `P002 (ALREADY_PAID)`**：为原项目继承行为（`confirmReservations` 更新 `status = 'PENDING'` 影响 0 行统一抛 `ALREADY_PAID`），本次迁移按约定保留错误码契约不变；后续如需区分“已支付”与“已过期”，需在 `REPEATABLE-READ` 事务中通过当前读核对最新状态。
- **获取座位行锁后等待锁期间跨截止时间**：当前修复恢复了原 JPA 在发起 `confirmSeats` 前重新取时的基线语义；若未来业务要求“数据库取得目标座位行锁之后仍严格校验数据库当前时间”，可改为先锁行或在 SQL 层结合 `NOW(6)` / 时钟同步策略再做专项验证。
- **响应丢失后的支付结果幂等重放、异步电子票（MQ）、Redis Cluster 多键 Hash Tag、Flyway 版本化迁移**：按阶段规划留待后续独立提交演进。
