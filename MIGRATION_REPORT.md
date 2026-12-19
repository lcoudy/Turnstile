# MyBatis-Plus + XML 迁移实现与核验交付报告

- **开发分支**：`feat/mybatis-plus-migration`（基线分支：`main` @ `6354846`，对应上游固定提交 `d6677e491c3ae17426ff73f4e87e688f4e271ac1`）
- **交付范围**：完整移除 `spring-boot-starter-data-jpa` / Hibernate / `EntityManager`，迁移为 **MyBatis-Plus 3.5.10.1 + 显式 Mapper XML + 空库初始化 `schema.sql`**；保留全部原有 API 契约、3-Tier JWT 鉴权、Redis ZSet+Lua 排队准入、Redis 座位缓存 + SETNX 互斥击穿防护、`AFTER_COMMIT` 事务后置事件、行锁与 CAS 并发正确性。暂不引入 MQ、微服务与分库分表。

---

## 一、实际工具链版本、基线测试与复现命令

### 1. 实测环境版本

| 组件 | 实际运行版本 | 说明 |
| --- | --- | --- |
| OS | Windows 10/11 x64 | 本地独立验证，未触碰实验室或远程数据库 |
| JDK | Eclipse Temurin `21.0.13.1+2-LTS` | 路径：`C:\Users\10202\.jdks\jdk-21.0.13.1+2` |
| Gradle | `9.3.0` | 仓库内置 `backend/gradlew(.bat)` |
| Spring Boot | `3.4.3` | Web / Validation / JDBC / Data Redis / Actuator |
| MyBatis-Plus | `3.5.10.1` | `com.baomidou:mybatis-plus-spring-boot3-starter:3.5.10.1` |
| Docker Engine | Docker Desktop `4.95.0` / Engine `29.8.2` | 供 Testcontainers 启动隔离真实容器 |
| MySQL | `8.0.46` (`mysql:8.0`) | Testcontainers 隔离实例，`Asia/Seoul` 时区 |
| Redis | `7.4.12` (`redis:7.4-alpine`) | Testcontainers 隔离实例 |

### 2. 基线测试 vs 迁移后全量测试结果对比

| 阶段 | 测试类数 (Suites) | 总执行用例数 (Tests) | 失败 | 错误 | 跳过 | 说明 |
| --- | --- | --- | --- | --- | --- | --- |
| 迁移前上游 JPA 基线 | 40 | 146 | 0 | 0 | 0 | 84 单元/MVC + 62 真实容器集成测试 |
| 迁移后 MyBatis-Plus + XML | **42** | **166** | **0** | **0** | **0** | 原 146 用例全过 + 新增 20 次九组核验与 `EXPLAIN`/往返次数实测 |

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

# 4. 单独运行本次新增的九组核验矩阵 + EXPLAIN 与数据库往返次数测试（带标准输出日志）
.\gradlew.bat test --tests "com.turnstile.backend.verification.*" --info --no-daemon

# 5. 全量清理并运行全部 42 个测试类（166 次测试执行）
.\gradlew.bat clean test --no-daemon
```

本地以 `docker-compose` 启动完整服务时，先将根目录 `.env.example` 复制为 `.env` 并填入实际本地占位密码及至少 32 字节无空白的 `JWT_SECRET`，再执行 `docker compose up -d --build`。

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
| `P002` | 400 | `ALREADY_PAID` | `confirmReservations`（`WHERE group_id = ? AND status = 'PENDING'`）更新行数为 0 |
| `P003` | 400 | `PAYMENT_AMOUNT_MISMATCH` | 请求金额与预约组总价不一致 |
| `P004` | 409 | `CONCURRENCY_CONFLICT` | 数据库悲观锁/死锁冲突（`PessimisticLockingFailureException`）或预约组部分状态不一致 |
| `P005` | 403 | `FORBIDDEN_USER` | 支付请求用户非预约组持有人 |
| `P006` | 400 | `ALREADY_HAS_PENDING_RESERVATION` | 同一用户在同一演出下已有 `PENDING` 预约 |
| `P007` | 409 | `INVALID_SEAT_HOLD` | 支付确认座位时非 `HOLD`、持有人不符或 `hold_expires_at <= now`（整事务回滚） |

---

## 三、数据库 DDL、约束、索引与 MyBatis-Plus 映射设计

空库初始化脚本位于 `backend/src/main/resources/schema.sql`，通过 `spring.sql.init.mode=always` 自动执行。所有时间列统一采用 `DATETIME(6)` 微秒精度，配合 `MybatisPlusConfig` 中的 `MetaObjectHandler`（`Asia/Seoul` 微秒级 `createdAt` / `updatedAt` 自动填充）以及 `local-cache-scope: statement`（关闭 MyBatis 一级会话缓存，杜绝同事务内读陈旧内存对象）。

| 表名 | 主键 / 外键 | 唯一约束 | 二级索引 | 审计与关键列 |
| --- | --- | --- | --- | --- |
| `users` | PK `id` | `uk_users_username (username)` | — | `balance BIGINT NOT NULL DEFAULT 0`, `created_at/updated_at DATETIME(6)` |
| `concert` | PK `id` | — | — | `ticketing_start_at DATETIME(6) NOT NULL` |
| `concert_schedule` | PK `id`, FK `concert_id -> concert(id)` | — | `idx_concert_schedule_concert_date (concert_id, concert_date)` | `concert_date DATETIME(6) NOT NULL`, `total_seats INT NOT NULL` |
| `seat` | PK `id`, FK `schedule_id -> concert_schedule(id)` | `uk_seat_schedule_seat_no (schedule_id, seat_no)` | `idx_seat_status_hold_expires (status, hold_expires_at)` | `price BIGINT NOT NULL`, `status VARCHAR(20) NOT NULL`, `hold_user_id BIGINT NULL`, `hold_expires_at DATETIME(6) NULL` |
| `reservation` | PK `id`, FK `user_id -> users(id)`, FK `seat_id -> seat(id)` | — | `idx_reservation_group_id (group_id)`<br>`idx_reservation_user_reserved (user_id, reserved_at)`<br>`idx_reservation_seat_status (seat_id, status)`<br>`idx_reservation_status_updated_at (status, updated_at)` | `group_id VARCHAR(50) NOT NULL`, `status VARCHAR(20) NOT NULL`, `price BIGINT NOT NULL`, `reserved_at DATETIME(6)` |
| `payment` | PK `id` | `uk_payment_group_id (group_id)` | — | `group_id VARCHAR(50) NOT NULL`, `amount BIGINT NOT NULL`, `status VARCHAR(20) NOT NULL`, `paid_at DATETIME(6)` |

---

## 四、关键显式 XML SQL、真实 `EXPLAIN` 执行计划与数据库往返次数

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

### 2. MySQL 8.0.46 真实 `EXPLAIN` 实测结果（600 座位 + 300 预约样本，`ANALYZE TABLE` 后采集）

以下数据由 `SqlExplainAndRoundTripIntegrationTest#matrix9a_explainPlansUseTargetIndexesWithoutFullTableScans` 实测输出并做非 `ALL` 及目标索引断言：

| SQL 标识 | 表别名 | `type` | 实际命中 `key` | 扫描 `rows` | 说明 |
| --- | --- | --- | --- | --- | --- |
| `selectPaymentDetailsByGroupId` | `r` | `ref` | `idx_reservation_group_id` | 2 | 精准命中预约组索引，零全表扫描 |
| `selectPaymentDetailsByGroupId` | `s` / `c` / `sc` | `eq_ref` / `index` | `PRIMARY` / `idx_concert_schedule_concert_date` | 1 | 主键/覆盖索引关联 |
| `selectMyReservationsByUserId` | `r` | `ref` | `idx_reservation_user_reserved` | 6 | 命中用户预约复合索引，零全表扫描 |
| `selectMyReservationsByUserId` | `s` / `c` / `sc` | `eq_ref` / `index` | `PRIMARY` / `idx_concert_schedule_concert_date` | 1 | 单次 4 表 JOIN 直接映射 `MyReservationResponse` |
| `selectScheduleIdsByExpiredSeats` | `seat` | `range` | `idx_seat_status_hold_expires` | 11 | 复合索引范围扫描 (`Using index condition`) |
| `expirePendingReservations` | `s` → `r` | `range` → `ref` | `idx_seat_status_hold_expires` → `idx_reservation_seat_status` | 11 → 1 | 过期座位驱动索引嵌套关联更新预约，避免子查询全表扫 |
| `releaseExpiredSeats` | `seat` | `range` | `idx_seat_status_hold_expires` | 11 | 仅锁定并回收已过期的 `HOLD` 行 |
| `deleteExpiredReservationsOlderThan` | `reservation` | `range` | `idx_reservation_status_updated_at` | 10 | 按 `(status, updated_at)` 范围清理 24h 前记录 |

### 3. 数据库往返次数实测（MyBatis `StatementHandler.prepare` 拦截器精确计数）

由 `SqlExplainAndRoundTripIntegrationTest#matrix9b_databaseRoundTripsAreConstantWithoutNPlusOne` 实测断言：

| 业务操作 | 数据规模 | 实测 SQL 往返次数 | 复杂度 / N+1 检查 | SQL 明细 |
| --- | --- | --- | --- | --- |
| `reserveSeats`（单座） | 1 座 | **5 次** | `O(1)`，无 N+1 | ①`users FOR UPDATE` ②`EXISTS pending` ③`3-table JOIN seats` ④`UPDATE seat HOLD` ⑤`INSERT batch` |
| `reserveSeats`（多座满额） | **4 座** | **5 次** | **`O(1)`，较原 JPA 8 次减少 3 次往返** | `insertBatch` 单条多值 `INSERT` 替代 JPA `IDENTITY` 逐行插入 |
| `processPayment`（单座） | 1 座 | **8 次** | `O(1)`，无 N+1 | ①`users FOR UPDATE` ②`4-table JOIN group` ③`UPDATE reservation PAID` ④~⑥`UserService.deductBalance`(查-扣-查) ⑦`UPDATE seat SOLD` ⑧`INSERT payment` |
| `processPayment`（多座满额） | **4 座** | **8 次** | **`O(1)`，与座位数量无关** | 预约确认与座位确认均为单条批量条件 `UPDATE` |
| `getMyReservations` | **跨 2 场演出共 7 条记录** | **1 次** | **`O(1)`，零 N+1** | 单条 4 表 `INNER JOIN` 直接构造 `MyReservationResponse` |
| `SeatHoldScheduler.recoverExpiredSeats` | 批量过期 3 座 | **3 次** | `O(1)`，无 N+1 | ①查受影响 `schedule_id` ②批量过期预约 ③批量释放座位 |

---

## 五、九组核验矩阵实测结果（全部在真实 MySQL 8.0.46 + Redis 7.4.12 执行）

无任何模拟跳过；新增专项测试类位于 `backend/src/test/java/com/turnstile/backend/verification/`：

| # | 核验用例 | 测试方法位置 | 输入与并发规模 | 实测返回结果与最终数据库/Redis 状态 |
| --- | --- | --- | --- | --- |
| 1 | 重复排队和资格过期 | `MigrationVerificationMatrixIntegrationTest#matrix1_*` & `QueueExpiryIntegrationTest` | 同一用户重复 `enterQueue`；6 人等待下 `maxCapacity=5, batchSize=2` 分 3 轮准入；过期 Score 用户调用 `reserveSeats` | 重复入队 `rank=0` 且 `ticket_counter=2` 不变；前两轮受 `batchSize=2` 限制各进 2 人，第 3 轮受 `maxCapacity=5` 限制仅进 1 人；过期用户锁座抛 `Q002 (QUEUE_NOT_ACTIVE)`，预约数=0、座位保持 `AVAILABLE` |
| 2 | 100 人同时抢 1 座 | `MigrationVerificationMatrixIntegrationTest#matrix2_*` & `ReservationConcurrencyTest` | 100 名已入真实 Redis `active` 队列的用户虚拟线程栅栏同步抢同 1 座 | 精确 **1 人成功**返回 `ReservationResponse`，**99 人返回 `S004 (SEAT_ALREADY_HELD)`**；`seat.status=HOLD`、`seat.hold_user_id == reservation.user_id == winnerId`，有效预约数=1 |
| 3 | A1+A2 与 A2+A3 交叉竞争（含交换顺序复测） | `MigrationVerificationMatrixIntegrationTest#matrix3_*` (`swapOrder=false/true`) | UserA 抢 `[A1,A2]` 与 UserB 抢 `[A2,A3]` 并发；第二轮反转座位列表与线程分配 `[A2,A1]` vs `[A3,A2]` 复测 | 正反序均**无死锁**，仅 1 组成功（2 条 `PENDING`）、另 1 组报 `S004` 整组回滚；失败方独占座位（`A3` 或 `A1`）保持 `AVAILABLE`、`hold_user_id=NULL`，且 UserC 紧接着可成功预订该独占座位 |
| 4 | 同一用户同时提交不同座位 | `MigrationVerificationMatrixIntegrationTest#matrix4_*` & `ReservationConcurrencyTest` | 同一用户 4 线程同时提交 `[A1]`、`[A2]`、`[A3]`、`[A4]`；另用双独立事务验证 `findByIdForUpdate` 锁等待 | 仅 1 个请求成功，其余 3 个报 `P006 (ALREADY_HAS_PENDING_RESERVATION)`；仅 1 座 `HOLD`、3 座 `AVAILABLE`；双事务实测证明 T1 未提交前 T2 在 `SELECT ... FOR UPDATE` 处真实阻塞 |
| 5 | 10 次重复支付 | `MigrationVerificationMatrixIntegrationTest#matrix5_*` & `PaymentIntegrationTest` | 同一预约组（总额 2000，初始余额 10000）10 线程并发调用 `processPayment` | 精确 **1 次返回 `PAID`（余额 8000）**，**9 次返回 `P002 (ALREADY_PAID)`**；`payment` 表仅 1 条（受 CAS + `uk_payment_group_id` 双重保护），座位全 `SOLD`，且真实 Redis `active` 队列与座位缓存均完成 `AFTER_COMMIT` 清理 |
| 6 | 余额不足、部分座位过期、持有人变化 | `MigrationVerificationMatrixIntegrationTest#matrix6_*` & `PaymentIntegrationTest` | 3 座预约组（总额 3000）：①余额改 2999；②仅第 2 座过期；③仅第 3 座 `hold_user_id` 改他人 | 三种异常分别抛 `U002`、`P007`、`P007`；每次失败后逐项核验：`payments.count()=0`、余额未扣减、3 条预约全保持 `PENDING`、座位无任何部分 `SOLD` |
| 7 | 到期释放与支付竞争 | `MigrationVerificationMatrixIntegrationTest#matrix7_*` (`@RepeatedTest(10)`) | 在 `hold_expires_at` 临界窗口（`+3ms` / `-1ms` 交替）双线程并发跑 `processPayment` 与 `SeatHoldScheduler.recoverExpiredSeats` 10 轮 | 10/10 轮严格满足全局一致性不变量：若 `payment=1` 则必有 `balance=8000` 且全组座位 `SOLD`、预约 `PAID`（后续再跑回收亦不可释放）；若 `payment=0` 则必有 `balance=10000`（零扣款）且回收后座位全 `AVAILABLE`、预约全 `EXPIRED`，**零“扣款但释放”裂脑态** |
| 8 | 旧缓存回填与回滚保护 | `ConcertCacheIntegrationTest` & `MigrationVerificationMatrixIntegrationTest#matrix8_*` | 慢查询持旧 `AVAILABLE` 快照在先发锁座删缓存后回填 Redis（TTL=2s）；锁座冲突回滚；`ConcertRepository.findById` 二次读取 | 陈旧页面下 UserB 抢座仍被 DB 条件更新拦截（`S004`），缓存 TTL 到期后自动恢复 `HOLD`（实测 `STALE_RECOVERY_MS=2034ms`）；事务回滚不误删缓存；后置 Redis 故障不回滚已提交支付（实测 `POST_COMMIT_HTTP_MS=236ms`）；`concert:info:{id}` 命中 Redis 仅查库 1 次 |
| 9 | 查询与索引 | `SchemaIndexIntegrationTest` & `SqlExplainAndRoundTripIntegrationTest` | 空库 `schema.sql` 元数据核验 + 600 座位/300 预约下 6 条核心 SQL `EXPLAIN` + Statement 计数 | `information_schema.STATISTICS` 索引列名与顺序完全匹配；6 条 SQL 均命中索引（零 `ALL` 全表扫描）；往返次数恒为常数 `O(1)` |

---

## 六、已知差异与待下一阶段演进事项

### 1. 与原 JPA 版本的已知差异（均为有意改进或等价适配）

1. **批量插入预约往返优化**：原 JPA 因 `@GeneratedValue(strategy = GenerationType.IDENTITY)` 禁用 Hibernate JDBC Batch，`saveAll` 插入 4 个座位需 4 次 `INSERT` 往返；现 `ReservationMapper.xml#insertBatch` 使用单语句多值 `INSERT` + `useGeneratedKeys="true"`，往返降为 **1 次**。
2. **实体去关联化与显式 JOIN DTO**：原 JPA 实体包含 `@ManyToOne(fetch = LAZY)` 代理对象；现六类实体均为纯表映射 POJO（显式外键列 `concertId`、`scheduleId`、`userId`、`seatId`），跨表读取统一通过 `SeatBookingDetailDto`、`ReservationPaymentDetailDto`、`MyReservationResponse` 的 XML `<constructor>` 映射一次 `INNER JOIN` 完成，从根源消除懒加载异常与 N+1。
3. **支付表唯一约束加固**：在 `schema.sql` 中为 `payment(group_id)` 增加了 `UNIQUE KEY uk_payment_group_id (group_id)`，作为 `confirmReservations` 条件更新之外的数据库级防重兜底。
4. **配置脱敏**：移除了 `application.yml` 与 `docker-compose.yml` 中的硬编码密码（原 `root` / `1234` / `admin`），统一改为环境变量占位符并提供 `.env.example`。
5. **MyBatis 缓存隔离**：显式配置 `local-cache-scope: statement` 与 `cache-enabled: false`，避免 MyBatis 默认 `SESSION` 级一级缓存在长事务内屏蔽数据库最新状态。

### 2. 待后续阶段解决事项（按任务书约定不在本次提交范围）

- **响应丢失后的支付结果幂等重放**：按 `MIGRATION.md` 第 4 条约定，当前迁移阶段**保持重复支付返回 `400 P002 (ALREADY_PAID)` 的原基线行为**；客户端超时重试时的幂等结果重放将在后续专项提交演进。
- **异步电子票与可靠消息（MQ）**：按阶段规划置于第三阶段（本地消息表 / 事务消息 + 消费幂等）。
- **Redis Cluster 多键 Hash Tag 改造**：当前单实例 Redis Lua 脚本使用 `queue:concert:{id}:*` 与全局 `queue:scheduler:active_concerts`；若后续演进至 Redis Cluster，需按 `{concertId}` Hash Tag 拆分跨槽键。
