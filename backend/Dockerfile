# --- 第 1 阶段：构建环境 (JDK 21) ---
FROM eclipse-temurin:21-jdk-alpine AS builder

WORKDIR /app

# 复制 Gradle Wrapper 及配置文件
COPY gradlew .
COPY gradle gradle
COPY build.gradle settings.gradle ./

# 赋予执行权限
RUN chmod +x ./gradlew

# 复制源代码
COPY src src

# 构建应用程序（跳过测试）
RUN ./gradlew bootJar -x test --no-daemon

# --- 第 2 阶段：运行环境 (JRE 21) ---
FROM eclipse-temurin:21-jre-alpine

WORKDIR /app

# 从 builder 阶段复制构建生成的 JAR 文件
COPY --from=builder /app/build/libs/*SNAPSHOT.jar app.jar

# 设置时区并启动应用程序
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75.0", "-Duser.timezone=Asia/Seoul", "-jar", "app.jar"]