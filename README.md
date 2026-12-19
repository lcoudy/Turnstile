# Turnstile · 商业演唱会票务

私有开发与学习仓库。后端持久层已完成从 JPA 到 **MyBatis-Plus 3.5.10.1 + 显式 XML** 的迁移并通过独立并发与 SQL 核验（43 个测试类、173 次单元与 Testcontainers 真实容器测试全部通过）。

## 当前技术栈与核心链路

- **主链路**：排队准入（Redis ZSet + Lua） → 座位图查询（Redis 缓存 + SETNX 防击穿） → 限时整组锁座（用户行锁 + 条件更新 + 批量插入） → 余额支付与超时回收（事务原子性与 `AFTER_COMMIT` 后置清理）。
- **第一阶段技术栈**：Java 21、Spring Boot 3.4.3、Gradle 9.3.0、MySQL 8、Redis 7.4、MyBatis-Plus + XML。暂不引入 MQ、微服务或分库分表。
- **空库初始化说明**：`backend/src/main/resources/schema.sql` 仅适用于全新空库或独立新数据卷初始化；若复用历史旧库，需先核查存量数据并执行独立增量 `ALTER TABLE`。

## 仓库文档入口

- [迁移任务与九组核验清单](MIGRATION.md)
- [MyBatis-Plus 迁移与实测交付报告](MIGRATION_REPORT.md)（含 API 契约、关键 XML SQL、`EXPLAIN` 实测、SQL 准备次数与已知差异）
- [上游原项目文档（参考）](UPSTREAM_README.md) — 上游基线为 [`jaehyun-0103/turnstile@d6677e4`](https://github.com/jaehyun-0103/turnstile/tree/d6677e491c3ae17426ff73f4e87e688f4e271ac1)（本地 `.reference/turnstile/` 为只读参考副本，不随仓库同步）
- 压测与监控资产：`stress-test/ngrinder/scripts/`、`infra/prometheus.yml`、`infra/grafana/`

## 快速验证与本地开发

### 1. 运行测试（需本机 JDK 21 与 Docker Desktop）

```powershell
Set-Location backend

# 无 Docker 单元测试与 WebMvc 切片测试
.\gradlew.bat unitTest --no-daemon

# 真实 MySQL 8 + Redis 7.4 (Testcontainers) 全量回归（43 suites / 173 tests）
.\gradlew.bat clean test --no-daemon
```

### 2. 本地启动依赖

复制根目录 `.env.example` 为 `.env` 并替换占位密码及至少 32 字节无空白的 `JWT_SECRET`：

```powershell
# 日常 IDEA 调试后端时，仅在 Docker 启动 MySQL 与 Redis
docker compose up -d mysql redis
```
