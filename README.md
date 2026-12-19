# Turnstile · 商业演唱会票务

私有开发仓库。当前已建立迁移任务和验收用例，后端实现待提交。

- 开发说明见 [MyBatis-Plus 迁移任务](MIGRATION.md)。在本仓库根目录开发，业务实现放在 `backend/`。
- [上游参考版本](https://github.com/jaehyun-0103/turnstile/tree/d6677e491c3ae17426ff73f4e87e688f4e271ac1) 使用 JPA。本机的 `.reference/turnstile/` 是独立的只读参考副本，不随仓库同步。上游未声明许可证，按业务行为独立实现，保留出处。
- 目标链路为排队准入、座位查询、限时预约、余额支付、超时回收。第一阶段使用 Java 21、Spring Boot 3、Gradle、MySQL 8、Redis 和 MyBatis-Plus。暂缓 MQ。
