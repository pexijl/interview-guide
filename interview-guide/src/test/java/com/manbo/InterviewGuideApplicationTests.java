package com.manbo;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/**
 * 全上下文冒烟测试。
 *
 * <p>【自包含改造】该用例会启动完整的 Spring Boot 上下文，需要 PostgreSQL（含 pgvector）、
 * Redis 以及对象存储配置齐全。原先依赖工作目录下的 {@code .env} 与本地 5432 端口，
 * 在无本地中间件的机器上必然以 {@code Connection to localhost:5432 refused} 失败。
 * 现改为用 Testcontainers 拉起独立的 PostgreSQL/Redis，并显式注入 JWT、AES、存储等
 * 必需属性，同时关闭启动期建桶，使用例不依赖任何本地环境。无 Docker 时整体跳过。</p>
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers(disabledWithoutDocker = true)
class InterviewGuideApplicationTests {

    private static final String TEST_JWT_SECRET = "it-only-jwt-secret-0123456789abcdefghij";

    @Container
    private static final GenericContainer<?> POSTGRES = new GenericContainer<>(
            DockerImageName.parse("pgvector/pgvector:pg19"))
            .withExposedPorts(5432)
            .withEnv("POSTGRES_DB", "interview_guide_test")
            .withEnv("POSTGRES_USER", "test")
            .withEnv("POSTGRES_PASSWORD", "test")
            .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*\\s", 2));

    @Container
    private static final GenericContainer<?> REDIS = new GenericContainer<>(
            DockerImageName.parse("redis:8.8.4"))
            .withExposedPorts(6379);

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () ->
                "jdbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432) + "/interview_guide_test");
        registry.add("spring.datasource.username", () -> "test");
        registry.add("spring.datasource.password", () -> "test");
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("spring.data.redis.password", () -> "");
        // 合法 32 字节 Base64 测试密钥，避免 AesGcmCryptoService 启动期校验失败
        registry.add("app.crypto.aes-key", () -> "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=");
        registry.add("app.security.jwt-secret", () -> TEST_JWT_SECRET);
        // 关闭管理员自举，避免启动期写入 users 表
        registry.add("app.security.bootstrap-admin-password", () -> "");
        // 对象存储只做配置绑定，不真正连网：endpoint 给占位值并关闭自动建桶
        registry.add("app.storage.endpoint", () -> "http://localhost:9000");
        registry.add("app.storage.access-key", () -> "test-access-key");
        registry.add("app.storage.secret-key", () -> "test-secret-key");
        registry.add("app.storage.bucket", () -> "test-bucket");
        registry.add("app.storage.auto-create-bucket", () -> "false");
    }

    @Test
    void contextLoads() {

    }
}