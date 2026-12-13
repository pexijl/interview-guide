package com.manbo.modules.aiprovider.service;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.infrastructure.ai.model.*;
import com.manbo.modules.aiprovider.model.AiModel;
import com.manbo.modules.aiprovider.model.AiProviderConfig;
import com.manbo.modules.aiprovider.repository.AiModelRepository;
import com.manbo.modules.aiprovider.repository.AiProviderConfigRepository;
import com.manbo.modules.auth.model.User;
import com.manbo.modules.auth.model.UserRole;
import com.manbo.modules.auth.repository.UserRepository;
import com.manbo.modules.auth.security.AuthenticatedUser;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers(disabledWithoutDocker = true)
@DisplayName("PostgreSQL 真库验证：探活不递增 version、批量切换默认项双递增、RBAC 越权拦截与 V4 迁移")
class AiProviderVersionPostgresIT {

    /**
     * 仅测试用 JWT 密钥，必须 ≥ 32 字符，否则 JwtTokenService 构造期直接抛 IllegalStateException。
     */
    private static final String TEST_JWT_SECRET = "it-only-jwt-secret-0123456789abcdefghij";

    /**
     * 测试专用密码哈希占位值（登录流程不在本 IT 覆盖范围内）。
     */
    private static final String TEST_PASSWORD_HASH = "$2a$10$itOnlyPlaceholderHashForIntegrationTest0000000";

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
    @Autowired
    private AiProviderConfigRepository providerConfigRepository;
    @Autowired
    private AiModelRepository modelRepository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private AiProviderConfigService providerConfigService;
    @Autowired
    private AiModelConfigService modelConfigService;
    @Autowired
    private JdbcTemplate jdbcTemplate;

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
        // 【RBAC 适配】无 .env 时 app.security.jwt-secret 默认为空，JwtTokenService 构造期会直接炸容器
        registry.add("app.security.jwt-secret", () -> TEST_JWT_SECRET);
        // 关闭管理员自举，避免启动期往 users 表塞入干扰断言的 admin 行
        registry.add("app.security.bootstrap-admin-password", () -> "");
        // 【存储隔离】本 IT 只验证数据库行为，启动期不连接对象存储：
        // 否则 FileStorageService#init 会真的去连 APP_STORAGE_ENDPOINT，本机未起 RustFS 时上下文直接崩
        registry.add("app.storage.endpoint", () -> "http://localhost:9000");
        registry.add("app.storage.access-key", () -> "test-access-key");
        registry.add("app.storage.secret-key", () -> "test-secret-key");
        registry.add("app.storage.bucket", () -> "test-bucket");
        registry.add("app.storage.auto-create-bucket", () -> "false");
    }

    private static void authenticate(AuthenticatedUser user) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.toAuthorities()));
    }

    /**
     * 清表 + 建管理员并写入 SecurityContext。
     *
     * <p>【RBAC 适配】{@code testProvider} / {@code setDefaultProvider} / {@code setSystemDefaultModel}
     * 都会走 {@code validator.validateWritable(...)} 或 {@code currentUserContext.isAdmin()}，
     * 没有登录态时直接抛 401，因此必须在每个用例前放入管理员 principal。
     * 顺序上先清 users（V4 外键 ON DELETE CASCADE 会连带清理 AI 三表残留）。
     */
    @BeforeEach
    void cleanTablesAndAuthenticateAdmin() {
        modelRepository.deleteAll();
        providerConfigRepository.deleteAll();
        userRepository.deleteAll();

        User admin = userRepository.saveAndFlush(User.builder()
                .username("it-admin")
                .passwordHash(TEST_PASSWORD_HASH)
                .role(UserRole.ADMIN)
                .enabled(true)
                .build());
        authenticate(new AuthenticatedUser(admin.getId(), admin.getUsername(), UserRole.ADMIN));
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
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

    // ------------------------------------------------------------------ RBAC 越权拦截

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

    @Test
    @DisplayName("RBAC：非管理员调用 setSystemDefaultModel 返回 403")
    void nonAdmin_cannotSwitchSystemDefaultModel() {
        User normal = createUser("it-normal", UserRole.USER);
        AiProviderConfig provider = providerConfigRepository.saveAndFlush(AiProviderConfig.builder()
                .scope(AiScope.SYSTEM)
                .providerCode("rbac-system")
                .displayName("RBAC System")
                .vendorType(AiVendorType.OPENAI)
                .baseUrl("https://api.openai.com/v1")
                .defaultProtocol(AiProtocol.OPENAI_CHAT_COMPLETIONS.name())
                .supportedProtocols(List.of(AiProtocol.OPENAI_CHAT_COMPLETIONS.name()))
                .enabled(true)
                .build());
        AiModel model = modelRepository.saveAndFlush(AiModel.builder()
                .providerId(provider.getId())
                .scope(AiScope.SYSTEM)
                .modelName("gpt-4o")
                .displayName("GPT-4o")
                .modelType(AiModelType.CHAT)
                .enabled(true)
                .build());

        authenticate(new AuthenticatedUser(normal.getId(), normal.getUsername(), UserRole.USER));

        assertThatThrownBy(() -> modelConfigService.setSystemDefaultModel(model.getId()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("仅管理员")
                .satisfies(thrown -> assertThat(((BusinessException) thrown).getCode())
                        .isEqualTo(ErrorCode.FORBIDDEN.getCode()));
    }

    @Test
    @DisplayName("RBAC：用户 B 读取用户 A 的私有供应商配置返回 403")
    void crossUser_readPrivateProvider_isForbidden() {
        AiProviderConfig privateProvider = createPrivateProvider("owner-a", "private-a");
        User other = createUser("other-b", UserRole.USER);

        authenticate(new AuthenticatedUser(other.getId(), other.getUsername(), UserRole.USER));

        assertThatThrownBy(() -> providerConfigService.getProvider(privateProvider.getId()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("无权访问")
                .satisfies(thrown -> assertThat(((BusinessException) thrown).getCode())
                        .isEqualTo(ErrorCode.FORBIDDEN.getCode()));
    }

    @Test
    @DisplayName("RBAC：用户 B 修改用户 A 的私有供应商配置返回 403")
    void crossUser_writePrivateProvider_isForbidden() {
        AiProviderConfig privateProvider = createPrivateProvider("owner-c", "private-c");
        User other = createUser("other-d", UserRole.USER);

        authenticate(new AuthenticatedUser(other.getId(), other.getUsername(), UserRole.USER));

        assertThatThrownBy(() -> providerConfigService.setProviderEnabled(privateProvider.getId(), false))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("无权修改")
                .satisfies(thrown -> assertThat(((BusinessException) thrown).getCode())
                        .isEqualTo(ErrorCode.FORBIDDEN.getCode()));

        // 确认越权写入没有落库
        AiProviderConfig unchanged = providerConfigRepository.findById(privateProvider.getId()).orElseThrow();
        assertThat(unchanged.isEnabled()).isTrue();
    }

    // ------------------------------------------------------------------ V4 迁移

    @Test
    @DisplayName("RBAC：未登录时调用受保护服务返回 401")
    void noSecurityContext_returnsUnauthorized() {
        AiProviderConfig provider = providerConfigRepository.saveAndFlush(AiProviderConfig.builder()
                .scope(AiScope.SYSTEM)
                .providerCode("rbac-anon")
                .displayName("RBAC Anon")
                .vendorType(AiVendorType.OPENAI)
                .baseUrl("https://api.openai.com/v1")
                .defaultProtocol(AiProtocol.OPENAI_CHAT_COMPLETIONS.name())
                .supportedProtocols(List.of(AiProtocol.OPENAI_CHAT_COMPLETIONS.name()))
                .enabled(true)
                .build());

        SecurityContextHolder.clearContext();

        assertThatThrownBy(() -> providerConfigService.setDefaultProvider(provider.getId()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("未登录")
                .satisfies(thrown -> assertThat(((BusinessException) thrown).getCode())
                        .isEqualTo(ErrorCode.UNAUTHORIZED.getCode()));
    }

    @Test
    @DisplayName("V4 迁移：users 表与全部 RBAC 约束已建立，且 Flyway 记录成功")
    void v4Migration_createsUsersTableAndConstraints() {
        Integer usersTable = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables "
                        + "WHERE table_schema = 'public' AND table_name = 'users'",
                Integer.class);
        assertThat(usersTable).isEqualTo(1);

        List<String> constraints = jdbcTemplate.queryForList(
                "SELECT conname FROM pg_constraint WHERE conname IN ("
                        + "'uk_users_username', 'chk_users_role', 'chk_user_ai_pref_user_positive', "
                        + "'fk_ai_provider_configs_owner_user', 'fk_ai_models_owner_user', "
                        + "'fk_user_ai_preferences_user')",
                String.class);
        assertThat(constraints).containsExactlyInAnyOrder(
                "uk_users_username",
                "chk_users_role",
                "chk_user_ai_pref_user_positive",
                "fk_ai_provider_configs_owner_user",
                "fk_ai_models_owner_user",
                "fk_user_ai_preferences_user");

        Boolean v4Success = jdbcTemplate.queryForObject(
                "SELECT success FROM flyway_schema_history WHERE version = '4'", Boolean.class);
        assertThat(v4Success).isTrue();
    }

    @Test
    @DisplayName("V4 迁移：users.role 的 CHECK 约束拒绝非法角色")
    void v4Migration_rejectsIllegalRole() {
        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO public.users (username, password_hash, role, enabled) VALUES (?, ?, ?, ?)",
                "illegal-role-user", TEST_PASSWORD_HASH, "SUPER_ADMIN", true))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    // ------------------------------------------------------------------ 辅助方法

    @Test
    @DisplayName("V4 迁移：owner_user_id 外键拒绝指向不存在用户的私有供应商")
    void v4Migration_rejectsOrphanOwnerUserId() {
        assertThatThrownBy(() -> providerConfigRepository.saveAndFlush(AiProviderConfig.builder()
                .scope(AiScope.USER)
                // 该 ID 在 users 表中不存在，触发 fk_ai_provider_configs_owner_user
                .ownerUserId(987654321L)
                .providerCode("orphan-fk-it")
                .displayName("Orphan FK")
                .vendorType(AiVendorType.OPENAI)
                .baseUrl("https://api.openai.com/v1")
                .defaultProtocol(AiProtocol.OPENAI_CHAT_COMPLETIONS.name())
                .supportedProtocols(List.of(AiProtocol.OPENAI_CHAT_COMPLETIONS.name()))
                .enabled(true)
                .build()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private User createUser(String username, UserRole role) {
        return userRepository.saveAndFlush(User.builder()
                .username(username)
                .passwordHash(TEST_PASSWORD_HASH)
                .role(role)
                .enabled(true)
                .build());
    }

    /**
     * 建一个 USER 作用域、归属指定用户名的私有供应商（绕过 Service 层校验直接落库）。
     */
    private AiProviderConfig createPrivateProvider(String ownerUsername, String providerCode) {
        User owner = createUser(ownerUsername, UserRole.USER);
        return providerConfigRepository.saveAndFlush(AiProviderConfig.builder()
                .scope(AiScope.USER)
                .ownerUserId(owner.getId())
                .providerCode(providerCode)
                .displayName("Private " + providerCode)
                .vendorType(AiVendorType.OPENAI)
                .baseUrl("https://api.openai.com/v1")
                .defaultProtocol(AiProtocol.OPENAI_CHAT_COMPLETIONS.name())
                .supportedProtocols(List.of(AiProtocol.OPENAI_CHAT_COMPLETIONS.name()))
                .enabled(true)
                .build());
    }
}
