package com.manbo.modules.aiprovider.service;

import com.manbo.infrastructure.ai.model.AiModelType;
import com.manbo.infrastructure.ai.model.AiScope;
import com.manbo.infrastructure.ai.model.AiVendorType;
import com.manbo.infrastructure.ai.model.ProviderTestStatus;
import com.manbo.modules.aiprovider.model.*;
import com.manbo.modules.aiprovider.repository.AiModelRepository;
import com.manbo.modules.aiprovider.repository.AiProviderConfigRepository;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers(disabledWithoutDocker = true)
@DisplayName("PostgreSQL 真库验证：探活不递增 version 与批量切换默认项双递增")
class AiProviderVersionPostgresIT {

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
        // 合法 32 字节 Base64 测试密钥
        registry.add("app.crypto.aes-key", () -> "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=");
        registry.add("app.ai.default-provider", () -> "test-seed");
        registry.add("app.ai.embedding-dimensions", () -> "1024");
    }

    @Autowired
    private AiProviderConfigRepository providerConfigRepository;
    @Autowired
    private AiModelRepository modelRepository;
    @Autowired
    private AiProviderConfigService providerConfigService;
    @Autowired
    private AiModelConfigService modelConfigService;

    @BeforeEach
    void cleanTables() {
        modelRepository.deleteAll();
        providerConfigRepository.deleteAll();
    }

    @Test
    @DisplayName("真库验证：探活回写前后 ai_provider_configs.version 与 updated_at 均保持不变")
    void testProvider_keepsVersionAndUpdatedAtUnchangedInDatabase() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/chat", exchange -> {
            byte[] resp = "{\"done\":true}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            try (var os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });
        server.start();

        try {
            AiProviderConfig saved = providerConfigRepository.saveAndFlush(AiProviderConfig.builder()
                    .scope(AiScope.SYSTEM)
                    .ownerUserId(null)
                    .providerCode("ollama-it")
                    .displayName("Ollama IT")
                    .vendorType(AiVendorType.OLLAMA)
                    .baseUrl("http://127.0.0.1:" + server.getAddress().getPort())
                    .defaultProtocol(AiProtocol.OLLAMA_CHAT.name())
                    .supportedProtocols(List.of(AiProtocol.OLLAMA_CHAT.name()))
                    .enabled(true)
                    .build());

            AiModel model = modelRepository.saveAndFlush(AiModel.builder()
                    .providerId(saved.getId())
                    .scope(AiScope.SYSTEM)
                    .modelName("qwen2.5:7b")
                    .displayName("Qwen 2.5")
                    .modelType(AiModelType.CHAT)
                    .enabled(true)
                    .build());

            AiProviderConfig before = providerConfigRepository.findById(saved.getId()).orElseThrow();
            Long versionBefore = before.getVersion();
            OffsetDateTime updatedAtBefore = before.getUpdatedAt();

            var result = providerConfigService.testProvider(saved.getId(), model.getId());
            assertThat(result.success()).isTrue();

            AiProviderConfig after = providerConfigRepository.findById(saved.getId()).orElseThrow();
            assertThat(after.getLastTestStatus()).isEqualTo(ProviderTestStatus.SUCCESS);
            assertThat(after.getLastTestedAt()).isNotNull();
            // 核心断言：version 与 updated_at 纹丝不动
            assertThat(after.getVersion()).isEqualTo(versionBefore);
            assertThat(after.getUpdatedAt().toInstant().truncatedTo(ChronoUnit.MICROS))
                    .isEqualTo(updatedAtBefore.toInstant().truncatedTo(ChronoUnit.MICROS));
        } finally {
            server.stop(0);
        }
    }

    @Test
    @DisplayName("真库验证：切换默认供应商与系统默认模型后，旧默认与新默认的 version 均递增")
    void switchDefaults_incrementsVersionOnBothOldAndNewDefaults() {
        AiProviderConfig p1 = providerConfigRepository.saveAndFlush(AiProviderConfig.builder()
                .scope(AiScope.SYSTEM)
                .providerCode("p1")
                .displayName("Provider 1")
                .vendorType(AiVendorType.OPENAI)
                .baseUrl("https://api.openai.com/v1")
                .defaultProtocol(AiProtocol.OPENAI_CHAT_COMPLETIONS.name())
                .supportedProtocols(List.of(AiProtocol.OPENAI_CHAT_COMPLETIONS.name()))
                .enabled(true)
                .defaultProvider(true)
                .build());

        AiProviderConfig p2 = providerConfigRepository.saveAndFlush(AiProviderConfig.builder()
                .scope(AiScope.SYSTEM)
                .providerCode("p2")
                .displayName("Provider 2")
                .vendorType(AiVendorType.DEEPSEEK)
                .baseUrl("https://api.deepseek.com/v1")
                .defaultProtocol(AiProtocol.OPENAI_CHAT_COMPLETIONS.name())
                .supportedProtocols(List.of(AiProtocol.OPENAI_CHAT_COMPLETIONS.name()))
                .enabled(true)
                .defaultProvider(false)
                .build());

        Long p1VerBefore = p1.getVersion();
        Long p2VerBefore = p2.getVersion();

        providerConfigService.setDefaultProvider(p2.getId());

        AiProviderConfig p1After = providerConfigRepository.findById(p1.getId()).orElseThrow();
        AiProviderConfig p2After = providerConfigRepository.findById(p2.getId()).orElseThrow();
        assertThat(p1After.isDefaultProvider()).isFalse();
        assertThat(p2After.isDefaultProvider()).isTrue();
        assertThat(p1After.getVersion()).isEqualTo(p1VerBefore + 1);
        assertThat(p2After.getVersion()).isEqualTo(p2VerBefore + 1);

        // 再测模型默认切换
        AiModel m1 = modelRepository.saveAndFlush(AiModel.builder()
                .providerId(p1.getId())
                .scope(AiScope.SYSTEM)
                .modelName("gpt-4o-mini")
                .displayName("GPT-4o mini")
                .modelType(AiModelType.CHAT)
                .enabled(true)
                .defaultModel(true)
                .build());

        AiModel m2 = modelRepository.saveAndFlush(AiModel.builder()
                .providerId(p2.getId())
                .scope(AiScope.SYSTEM)
                .modelName("deepseek-chat")
                .displayName("DeepSeek Chat")
                .modelType(AiModelType.CHAT)
                .enabled(true)
                .defaultModel(false)
                .build());

        Long m1VerBefore = m1.getVersion();
        Long m2VerBefore = m2.getVersion();

        modelConfigService.setSystemDefaultModel(m2.getId());

        AiModel m1After = modelRepository.findById(m1.getId()).orElseThrow();
        AiModel m2After = modelRepository.findById(m2.getId()).orElseThrow();
        assertThat(m1After.isDefaultModel()).isFalse();
        assertThat(m2After.isDefaultModel()).isTrue();
        assertThat(m1After.getVersion()).isEqualTo(m1VerBefore + 1);
        assertThat(m2After.getVersion()).isEqualTo(m2VerBefore + 1);
    }
}