# 🎟️ Turnstile · 商业演唱会票务系统

> 面向高并发集中开票场景的演唱会票务系统，完整实现从排队准入、座位图查询、限时整组锁座到余额支付与超时回收的核心业务链路。

核心设计不止于完成基础购票 CRUD，而是重点解决**高并发下防止座位超卖/重复锁座**、**以受控速率放行排队用户（流量削峰）**以及**降低 MySQL 与 Redis 之间的缓存与状态不一致风险**。

> **当前仓库改造状态**：后端持久层已完整移除 JPA/Hibernate，迁移为 **MyBatis-Plus 3.5.10.1 + 显式 Mapper XML + 空库初始化 `schema.sql`**，并通过独立并发与 SQL 核验（**43 个测试类、173 次**单元与 Testcontainers 真实容器测试全部通过）。第一阶段坚持单体架构，暂不引入 MQ、微服务或分库分表。

![Turnstile 界面总览](./.github/images/turnstile-overview.png)
*图：前端界面总览（从左上至右下依次为：演出与场次选择、排队通过准备入场、选座锁座、支付完成与个人中心订单页）*

## 📚 仓库文档入口

- [迁移任务与九组核验清单](MIGRATION.md)
- [MyBatis-Plus 迁移与实测交付报告](MIGRATION_REPORT.md)（含完整 API 契约、状态机、错误码表、关键 XML SQL、`EXPLAIN` 实测与已知差异）
- [上游韩文原版 README（只读参考）](UPSTREAM_README.md)（本地 `.reference/turnstile/` 为只读参考副本，不随仓库推送）
- 压测与监控资产：`stress-test/ngrinder/scripts/`、`infra/prometheus.yml`、`infra/grafana/`

## 📌 项目概述

| 项目维度 | 说明 |
| --- | --- |
| 项目定位 | 高并发演唱会票务单体系统（上游个人项目学习 + 本仓库持久层 MyBatis-Plus 工程改造） |
| 上游研发周期 | 2026.02.07 ~ 2026.07.02（初期开发与压测）/ 2026.11（一致性、测试与文档增强） |
| 覆盖范围 | 业务规划、系统设计、前端、后端、监控与基础设施、并发与压力测试 |
| 核心功能 | 用户登录、演出与场次查询、排队队列、座位临时占座（锁座）、余额支付、模拟充值、个人订单查询 |
| 核心目标 | 并发控制（防超卖/防重付）、流量削峰与准入限流、数据一致性保障、基于指标与日志的可观测性 |
| 部署环境 | 本地 Docker Compose、Nginx / AWS EC2 手动部署验证（上游 `workflow_dispatch`） |

## 🛠️ 技术栈

| 分层 | 技术选型 |
| --- | --- |
| Frontend | React 19, TypeScript, Vite, React Router, Zustand, Axios, Tailwind CSS |
| Backend | Java 21, Spring Boot 3.4.3, Gradle 9.3.0, Spring MVC, **MyBatis-Plus 3.5.10.1 + 显式 XML**（*已由上游 Spring Data JPA 迁移*）, Validation, JWT |
| Data | MySQL 8.0, Redis 7.4 |
| Test | JUnit 5, Mockito, MockMvc, Spring Boot Test, Testcontainers (MySQL + Redis), nGrinder |
| Observability | Spring Boot Actuator, Micrometer, Prometheus, Grafana, Redis Exporter, MySQL Exporter |
| Infra / CI·CD | Docker, Docker Compose, Nginx, GitHub Actions, Docker Hub / 部署目标：AWS EC2 |

## 🏗️ 系统架构与购票流程

### 🔄 购票全流程

1. 用户登录并获取 `IDENTITY` Token 后，经演出有效性校验注册进入排队队列，接口返回当前排队状态。
2. 定时调度器按批次大小与活跃容量将用户从 `WAITING → ACTIVE` 放行；前端每 3 秒轮询排队状态，确认已激活后签发 `QUEUE` Token。
3. 用户选座提交后，先通过**用户行锁**串行化同一用户的请求，再校验 Redis 中的 `ACTIVE` 准入资格与购票条件，最后通过数据库条件更新尝试批量临时占座（`AVAILABLE → HOLD`）。
4. 占座成功后写入 `PENDING` 预约记录并签发绑定预约组的 `PAYMENT` Token，并在**事务提交之后（`AFTER_COMMIT`）**失效对应场次的座位缓存。
5. 发起支付时校验 `PAYMENT` Token 与预约组信息，在单个数据库事务内完成预约确认（`PENDING → PAID`）、余额条件扣减、座位确认售出（`HOLD → SOLD`）以及支付流水落库。
6. 支付事务提交之后失效座位缓存，并将该用户从 Redis 活跃队列（`ACTIVE`）中移除。

![购票全流程时序图](./.github/images/reservation-flow.png)

<details>
<summary>流程时序图中文版（Mermaid，对照上图 1～19 步）</summary>

```mermaid
sequenceDiagram
    autonumber
    actor User as 用户
    participant React as 前端 (React)
    participant SB as 后端 (Spring Boot)
    participant Redis as Redis
    participant MySQL as MySQL

    User->>React: 登录并进入购票
    React->>SB: 登录 / 请求进入排队队列
    SB->>MySQL: 校验用户与演出有效性
    SB->>Redis: 注册进入排队队列 (WAITING)
    SB-->>React: 返回 IDENTITY Token 与排队状态

    Note over SB,Redis: 调度器按批次与容量执行 WAITING → ACTIVE

    loop 每 3 秒轮询排队状态
        React->>SB: 查询排队状态
        SB->>Redis: 查询排队名次 / ACTIVE 状态
        SB-->>React: 返回状态；若为 ACTIVE 则签发 QUEUE Token
    end

    User->>React: 查看并选择座位
    React->>SB: 携带 QUEUE Token 提交锁座预约
    SB->>Redis: 校验 ACTIVE 准入权限
    SB->>MySQL: 用户行锁 · 座位条件更新 HOLD · 预约 PENDING
    SB-->>React: 事务提交后返回 PAYMENT Token

    Note over SB,Redis: 锁座事务提交后也会失效座位缓存 (AFTER_COMMIT)

    User->>React: 发起支付请求
    React->>SB: 携带 PAYMENT Token 提交支付
    SB->>MySQL: 校验 · 余额扣减 · 预约 PAID · 座位 SOLD · 写入支付流水
    SB->>Redis: 事务提交后失效座位缓存并移出 ACTIVE 队列
    SB-->>React: 返回支付结果
    React-->>User: 购票完成
```

</details>

### 🖥️ 系统架构图

![系统架构图](./.github/images/system-architecture.png)

> 注：原上游架构图中后端访问 MySQL 标注为 `JPA & Transaction`，本仓库已完整迁移为 **MyBatis-Plus 3.5.10.1 + 显式 XML & Transaction**，其余组件与请求链路保持一致。

### 🗄️ 数据库设计（ERD）

![数据库 ERD](./.github/images/erd.png)

| 表名 | 中文说明 | 关键字段与约束说明 |
| --- | --- | --- |
| `users` | 用户表 | `username` 唯一索引、`balance` 账户余额；锁座与支付时按用户主键行锁串行化 |
| `concert` | 演出表 | `title` 演出标题、`ticketing_start_at` 开票时间 |
| `concert_schedule` | 演出场次表 | `concert_id` 外键关联演出、`concert_date` 演出时间、`total_seats` 总座位数 |
| `seat` | 座位表 | `(schedule_id, seat_no)` 唯一约束；`status`（`AVAILABLE`/`HOLD`/`SOLD`）、`hold_user_id`、`hold_expires_at` |
| `reservation` | 预约表 | `group_id` 预约组逻辑标识（无物理外键）、`user_id`/`seat_id` 外键、`status`（`PENDING`/`PAID`/`EXPIRED`）、`price`、`reserved_at` |
| `payment` | 支付流水表 | `group_id` 唯一索引（`uk_payment_group_id`，防止同组重复支付落库）、`amount`、`status`（`PAID`）、`paid_at` |

> **空库初始化说明**：本仓库使用 [`backend/src/main/resources/schema.sql`](backend/src/main/resources/schema.sql) 建表，**仅适用于全新空库或独立新数据卷初始化**；若复用历史旧库，需先核查存量数据并执行独立增量 `ALTER TABLE`。

## ✨ 核心功能与关键设计

### 1. 演唱会购票排队队列

- 使用 Redis Sorted Set（`ZSet`）按演出维度维护等待队列与活跃队列。
- 使用 Redis `INCR` 分配全局递增序号，严格按照 Redis 服务端处理请求的顺序确定排队名次。
- 通过 **Lua 脚本**分别保证“入队注册”以及 `WAITING → ACTIVE` 状态迁移的原子性。
- 定时调度器在上一次执行结束后间隔 1 秒触发，按每场演出的批次大小与 `ACTIVE` 活跃容量上限有序放行等待用户。

![排队等待页面](./.github/images/queue-waiting.png)
*图：排队等待界面（展示前方等待人数，支持取消排队并退出）*

### 2. 防座位重复抢占（并发锁座）

- 对同一用户的预约与支付请求使用**用户行锁（`SELECT ... FOR UPDATE`）**串行化，防止同一用户针对同一场演出并发创建多个未支付预约组。
- 对请求传入的座位 ID 进行**去重并按升序排序**，避免多座位交叉选座引发死锁。
- 不依赖额外的应用层分布式锁，直接通过数据库条件批量更新仅将 `AVAILABLE` 状态的座位变更为 `HOLD`。
- 若实际受影响行数与请求座位数不一致，立即抛出冲突异常并**整组回滚**事务，确保原子占座。

![选座页面](./.github/images/seat-selection.png)
*图：选座界面（标注可选、已选、支付中、已售四种状态，并汇总已选座位与待支付金额）*

### 3. 分阶段访问权限控制（3-Tier JWT）

为购票流程的每个阶段拆分不同等级的 JWT，防止跳过前置步骤直接访问后续核心接口：

| 权限级别 | Token 类型 | 允许访问范围 |
| --- | --- | --- |
| Level 1 | `IDENTITY` | 用户身份识别、排队入队/查状态、个人中心（余额与我的订单） |
| Level 2 | `QUEUE` | 包含 `IDENTITY` 权限，以及座位图查询与选座锁座 |
| Level 3 | `PAYMENT` | 包含下级权限，且仅允许支付 Token 中绑定的指定预约组（`groupId`） |

JWT 签名有效性、过期时间与 Token 等级会在 Spring MVC `Interceptor` 中预先拦截校验，在进入业务逻辑与访问数据库之前直接拒绝越权请求。

### 4. 安全支付确认

- 比对 `PAYMENT` Token 中的 `groupId` 与请求体中的 `groupId`，并严格校验预约归属人、演出信息、演出时间以及服务端计算的应付总额。
- 通过条件更新将预约状态从 `PENDING → PAID`，从数据库层面阻断重复支付。
- 在**同一个数据库事务**中完成预约确认（`PAID`）、账户余额条件扣减、座位状态确认（`SOLD`）以及支付流水保存。
- 座位缓存失效与 `ACTIVE` 队列清理绑定在事务提交后（`AFTER_COMMIT`）执行，避免事务回滚时引发数据库与缓存不一致。

![支付确认页面](./.github/images/payment.png)
*图：支付确认界面（展示占座剩余倒计时、总金额与当前账户余额）*

### 5. 查询缓存与缓存击穿（Cache Stampede）防护

- 将演出列表与演出场次查询结果缓存在 Redis 中。
- 座位图缓存未命中时，仅允许通过 Redis `SETNX` 获取互斥锁的单个请求回源查询 MySQL 并回填缓存。
- 未抢到锁的并发请求等待 `50ms` 后重试读取一次缓存。
- 若重试后缓存仍未就绪，直接返回 `429 Too Many Requests` 快速失败，防止 Tomcat 请求线程长时间阻塞积压。
- 座位状态变更（锁座、支付成功、超时释放）均在事务提交后失效缓存，降低脏缓存概率。

### 6. 监控与可观测性

- 通过 Spring Boot Actuator 与 Micrometer 暴露应用层运行指标。
- 配合 Prometheus 与 Grafana 实时观测 JVM、HTTP 请求延迟/错误率及 HikariCP 连接池状态。
- 集成 Redis Exporter 与 MySQL Exporter，同步监控数据层 QPS、锁等待与内存使用情况。

<details>
<summary>监控大盘截图（Grafana）</summary>

![Grafana 监控大盘](./.github/images/grafana-dashboard.png)

</details>

## 📊 核心压测验证结果（上游 JPA 基线参考）

> 以下数据为上游项目基于 `nGrinder` 在**排队轮询（1,000 VUser）**与**抢座竞态（500 VUser）**两个场景下调优前后的对比实测结果，供学习调优思路与后续 MyBatis-Plus 版本压测对照参考。

| 验证维度 | 调优前 → 调优后结果 |
| --- | --- |
| 排队轮询压测（1,000 VUser） | 整体平均 TPS `779.99 → 944.86`，整体平均响应时间 `116.67ms → 8.53ms` |
| 抢座竞态压测（500 VUser） | 支付平均 TTFB `4,530.20ms → 765.06ms`，Max Hikari Pending `270 → 0` |
| 数据一致性校验 | 同座重复预约 `0` 条、同组重复 `PAID` 支付 `0` 条、账目核对误差 `0` |
| HTTP 错误观测 | Grafana 未观测到 `5xx` 错误率上升；业务拒绝与异常响应分开统计 |

- **主要调优项**：HikariCP 连接池扩容（`40 → 80`）、Tomcat 线程与连接参数调整（`threads.max 400 → 200`、`max-connections 200 → 4096`）、Redis Lettuce 连接池与超时配置（`250ms`）、MySQL InnoDB Buffer Pool（`512M`）与锁等待超时（`3s`）调整，以及容器 CPU 限额调整。
- **测试条件**：基于单机 Docker Compose（`docker-compose.perf.yml`，`perf` profile），综合了容器资源上限提升与应用/数据库参数调优。
- **持久性配置区分**：`perf` 压测环境的 MySQL 为压测吞吐设置了 `innodb_flush_log_at_trx_commit=2`、`sync_binlog=0`，分析时需与生产环境强持久性配置区分。

<details>
<summary>压测结果大盘截图（nGrinder）</summary>

![nGrinder 压测结果](./.github/images/load-test-result.png)

</details>

## 🔌 API 接口一览

| Method | Endpoint | 说明 | 所需权限 |
| --- | --- | --- | --- |
| `POST` | `/api/v1/auth/login` | 用户登录（签发 `IDENTITY` Token） | Public |
| `GET` | `/api/v1/concerts` | 查询演出列表 | Public |
| `GET` | `/api/v1/concerts/{concertId}/schedules` | 查询指定演出的场次列表 | Public |
| `POST` | `/api/v1/queue/entry` | 进入排队队列 | `IDENTITY` |
| `GET` | `/api/v1/queue/status?concertId={id}` | 查询排队名次与准入状态（放行时签发 `QUEUE` Token） | `IDENTITY` |
| `GET` | `/api/v1/schedules/{scheduleId}/seats` | 查询场次座位图状态 | `QUEUE` |
| `POST` | `/api/v1/reservations` | 批量临时锁座（签发 `PAYMENT` Token） | `QUEUE` |
| `GET` | `/api/v1/reservations/my` | 查询个人预约与订单历史 | `IDENTITY` |
| `POST` | `/api/v1/payments` | 支付并确认出票 | `PAYMENT` |
| `GET` | `/api/v1/users/me/balance` | 查询当前账户余额 | `IDENTITY` |
| `PATCH` | `/api/v1/users/me/balance` | 演示环境余额充值 | `IDENTITY` |

详细请求/响应 Schema 可在启动后通过 Swagger UI 查看，完整错误码与状态机契约见 [MIGRATION_REPORT.md](MIGRATION_REPORT.md)。

## 🚀 本地运行与开发

### 前置准备

- Docker & Docker Compose
- 本地直接运行/调试后端或前端时：JDK 21、Node.js `20.19+` 或 `22.12+`

### 1. 环境变量配置

将根目录 `.env.example` 复制为 `.env`，替换占位密码，并填入不少于 32 字节且不含空白字符的随机 `JWT_SECRET`：

```env
MYSQL_DATABASE=turnstile
MYSQL_ROOT_PASSWORD=CHANGE_ME_MYSQL_ROOT_PASSWORD
MYSQL_USER=CHANGE_ME_DB_USER
MYSQL_PASSWORD=CHANGE_ME_DB_PASSWORD

SPRING_DATASOURCE_URL=jdbc:mysql://mysql:3306/turnstile?serverTimezone=Asia/Seoul&characterEncoding=UTF-8
DB_USER=CHANGE_ME_DB_USER
DB_PASSWORD=CHANGE_ME_DB_PASSWORD

SPRING_DATA_REDIS_HOST=localhost
SPRING_DATA_REDIS_PORT=6380

# 必须为 UTF-8 下至少 32 字节且不含空白字符的随机密钥
JWT_SECRET=CHANGE_ME_WITH_AT_LEAST_32_BYTES_RANDOM_SECRET_KEY

GF_ADMIN_PASSWORD=CHANGE_ME_GRAFANA_PASSWORD
```

### 2. 启动服务

- **启动完整前后端与中间件（首次请使用全新空库/新数据卷）**：

```bash
docker compose up --build -d
```

- **日常使用 IDEA 调试后端（仅在 Docker 启动 MySQL 与 Redis）**：

```bash
docker compose up -d mysql redis
```

| 服务 | 本地访问地址 |
| --- | --- |
| Web 前端 | `http://localhost` |
| Backend API | `http://localhost:8080` |
| Swagger UI | `http://localhost:8080/swagger-ui/index.html` |
| MySQL | `localhost:3307` |
| Redis | `localhost:6380` |

> `local` / `perf` profile 在 `users` 表为空时会自动初始化 10,000 名测试用户、4 场演出与 2,000 个座位。登录页可直接使用 `user1` ~ `user10000` 登录，无需密码；可售状态由服务端依据当前时间动态判定。

### 3. 停止服务

```bash
docker compose down
```

## 🧪 测试与验证

后端包含基于 Mockito 的服务层单元测试、基于 MockMvc 的 Web 切片测试，以及基于 **Testcontainers（真实 MySQL 8 + Redis 7.4 容器）** 的持久层映射、并发竞态、3-Tier JWT 鉴权、缓存防击穿、`AFTER_COMMIT` 事件与支付一致性集成测试，并在 GitHub Actions CI 中对 `main` 分支的 PR 自动执行。当前已完成 **43 个测试类、173 次测试执行全部通过**。

### 后端测试（Windows PowerShell）

```powershell
Set-Location backend

# 无 Docker 依赖的单元测试与 @WebMvcTest 切片测试
.\gradlew.bat unitTest --no-daemon

# 真实 MySQL 8 + Redis 7.4 (Testcontainers) 全量回归（43 suites / 173 tests）
.\gradlew.bat clean test --no-daemon
```

> macOS / Linux 环境将 `.\gradlew.bat` 替换为 `./gradlew` 即可。

### 前端检查与构建

```bash
cd frontend
npm ci
npm run lint
npm run build
```
