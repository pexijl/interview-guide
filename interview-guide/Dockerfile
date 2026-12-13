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

# 创建非 root 用户，并创建日志目录、把 /app 交给 appuser
RUN useradd --create-home --shell /bin/bash appuser \
    && mkdir -p /app/logs \
    && chown -R appuser:appuser /app

# 复制 jar 时直接指定属主，避免 root 属主
COPY --from=builder --chown=appuser:appuser /workspace/build/libs/*.jar app.jar

USER appuser

EXPOSE 8080

ENTRYPOINT ["java", "-XX:+UseContainerSupport", "-XX:MaxRAMPercentage=75.0", "-jar", "/app/app.jar"]