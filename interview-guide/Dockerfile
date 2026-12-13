# ==============================================================================
# 第一阶段：构建可执行 Jar
# ==============================================================================
FROM eclipse-temurin:27-jdk AS builder
WORKDIR /workspace

# 先复制 Gradle 包装器与构建脚本，充分利用缓存层
COPY gradlew build.gradle settings.gradle ./
COPY gradle gradle
RUN chmod +x gradlew && ./gradlew --version

# 复制源码并打包（跳过测试以加速镜像构建）
COPY src src
RUN ./gradlew bootJar --no-daemon -x test

# ==============================================================================
# 第二阶段：生产运行环境
# ==============================================================================
FROM eclipse-temurin:27-jre
WORKDIR /app

# 创建非 root 用户运行
RUN useradd --create-home --shell /bin/bash appuser
USER appuser

COPY --from=builder /workspace/build/libs/*.jar app.jar

EXPOSE 8080

ENTRYPOINT ["java", "-XX:+UseContainerSupport", "-XX:MaxRAMPercentage=75.0", "-jar", "/app/app.jar"]