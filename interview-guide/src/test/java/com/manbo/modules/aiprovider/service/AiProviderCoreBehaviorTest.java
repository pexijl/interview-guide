package com.manbo.modules.aiprovider.service;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.infrastructure.ai.AiProviderRegistry;
import com.manbo.infrastructure.ai.model.AiModelType;
import com.manbo.infrastructure.ai.model.AiScope;
import com.manbo.infrastructure.ai.model.AiVendorType;
import com.manbo.infrastructure.ai.model.ProviderTestStatus;
import com.manbo.infrastructure.ai.protocol.*;
import com.manbo.infrastructure.ai.runtime.AiClientFactory;
import com.manbo.infrastructure.ai.runtime.AiConfigResolver;
import com.manbo.infrastructure.config.AiProviderProperties;
import com.manbo.infrastructure.crypto.AesGcmCryptoService;
import com.manbo.modules.aiprovider.dto.ProviderConfigDTO;
import com.manbo.infrastructure.ai.model.ProviderTestResult;
import com.manbo.modules.aiprovider.dto.SwitchActiveModelRequest;
import com.manbo.modules.aiprovider.dto.UserAiPreferenceDTO;
import com.manbo.modules.aiprovider.model.*;
import com.manbo.modules.aiprovider.repository.AiModelRepository;
import com.manbo.modules.aiprovider.repository.AiProviderConfigRepository;
import com.manbo.modules.aiprovider.repository.UserAiPreferenceRepository;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("P1 AI 三表核心行为单元测试")
class AiProviderCoreBehaviorTest {

    @Mock
    private AiProviderConfigRepository providerConfigRepository;
    @Mock
    private AiModelRepository modelRepository;
    @Mock
    private UserAiPreferenceRepository preferenceRepository;
    @Mock
    private AesGcmCryptoService cryptoService;
    @Mock
    private CurrentUserContext currentUserContext;
    @Mock
    private AiProviderRegistry registry;

    private AiConfigValidator validator;
    private AiProviderConfigService providerConfigService;
    private AiModelConfigService modelConfigService;
    private UserAiPreferenceService preferenceService;

    @BeforeEach
    void setUp() {
        // 真实协议注册表：注册全部 4 个适配器（口径同 AiConfigResolverTest）
        AiProtocolRegistry protocolRegistry = new AiProtocolRegistry(List.of(
                new OpenAiChatCompletionsAdapter(),
                new OpenAiEmbeddingsAdapter(),
                new OllamaChatAdapter(),
                new OllamaEmbedAdapter()
        ));

        // 真实配置解析器：仓储/加解密用现有 @Mock，registry 用上面的真实实例
        AiConfigResolver configResolver = new AiConfigResolver(
                providerConfigRepository,
                modelRepository,
                preferenceRepository,
                cryptoService,
                protocolRegistry
        );

        // 真实客户端工厂：第 1 参必须非 null（内部 requireNonNull），
        //    其余 3 参探活链路用不到，传 null（observationRegistry 内部回落 NOOP）
        AiClientFactory aiClientFactory = new AiClientFactory(protocolRegistry, null, null, null);

        AiProviderProperties props = new AiProviderProperties();
        props.setEmbeddingDimensions(1024);
        validator = new AiConfigValidator(props);

        TransactionTemplate noOpTxTemplate = new TransactionTemplate(new NoOpTransactionManager());

        providerConfigService = new AiProviderConfigService(
                providerConfigRepository,
                modelRepository,
                cryptoService,
                validator,
                currentUserContext,
                configResolver,
                protocolRegistry,
                aiClientFactory,
                noOpTxTemplate
        );
        modelConfigService = new AiModelConfigService(
                modelRepository,
                providerConfigRepository,
                preferenceRepository,
                validator,
                currentUserContext
        );
        preferenceService = new UserAiPreferenceService(
                preferenceRepository,
                modelRepository,
                providerConfigRepository,
                validator,
                currentUserContext
        );
    }

    // ==================== 1. 列表/详情查询零解密 ====================

    @Test
    @DisplayName("1. 列表与详情查询直接返回 apiKeyMask，零调用 cryptoService.decrypt")
    void listAndGetProvider_neverDecryptApiKey() {
        AiProviderConfig systemProvider = AiProviderConfig.builder()
                .id(1L)
                .scope(AiScope.SYSTEM)
                .ownerUserId(null)
                .providerCode("openai-sys")
                .displayName("OpenAI 系统全局")
                .vendorType(AiVendorType.OPENAI)
                .baseUrl("https://api.openai.com/v1")
                .apiKeyEncrypted("INVALID-OR-ENCRYPTED-CIPHERTEXT")
                .apiKeyMask("sk-***xyz")
                .defaultProtocol(AiProtocol.OPENAI_CHAT_COMPLETIONS.name())
                .supportedProtocols(List.of(AiProtocol.OPENAI_CHAT_COMPLETIONS.name()))
                .enabled(true)
                .defaultProvider(true)
                .version(0L)
                .build();

        when(currentUserContext.currentUserId()).thenReturn(100L);
        when(providerConfigRepository.findAllVisibleForUser(100L)).thenReturn(List.of(systemProvider));
        when(providerConfigRepository.findByScopeAndOwnerKeyOrderByPriorityAscIdAsc(
                AiScope.SYSTEM, CurrentUserContext.SYSTEM_OWNER_KEY))
                .thenReturn(List.of(systemProvider));
        when(providerConfigRepository.findById(1L)).thenReturn(Optional.of(systemProvider));

        List<ProviderConfigDTO> visible = providerConfigService.listVisibleProviders();
        List<ProviderConfigDTO> byScope = providerConfigService.listProvidersByScope(AiScope.SYSTEM);
        ProviderConfigDTO detail = providerConfigService.getProvider(1L);

        assertThat(visible).singleElement().satisfies(dto -> {
            assertThat(dto.apiKeyMask()).isEqualTo("sk-***xyz");
            assertThat(dto.hasApiKey()).isTrue();
        });
        assertThat(byScope).singleElement().extracting(ProviderConfigDTO::apiKeyMask).isEqualTo("sk-***xyz");
        assertThat(detail.apiKeyMask()).isEqualTo("sk-***xyz");
        assertThat(detail.hasApiKey()).isTrue();

        // 关键断言：全程零解密、零触碰加解密服务
        verify(cryptoService, never()).decrypt(any());
        verifyNoInteractions(cryptoService);
    }

    // ==================== 2. 探活回写不递增 version 与 updated_at ====================

    @Test
    @DisplayName("2. 探活回写仅走定制 SQL updateTestStatus，不调 save，不改 version 与 updatedAt")
    void testProvider_writesBackViaCustomSqlWithoutTouchingVersionOrUpdatedAt() throws Exception {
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
            OffsetDateTime originalUpdatedAt = OffsetDateTime.now().minusHours(2);
            AiProviderConfig ollama = AiProviderConfig.builder()
                    .id(10L)
                    .scope(AiScope.SYSTEM)
                    .ownerUserId(null)
                    .providerCode("local-ollama")
                    .displayName("本地 Ollama")
                    .vendorType(AiVendorType.OLLAMA)
                    .baseUrl("http://127.0.0.1:" + server.getAddress().getPort())
                    .apiKeyEncrypted(null)
                    .defaultProtocol(AiProtocol.OLLAMA_CHAT.name())
                    .supportedProtocols(List.of(AiProtocol.OLLAMA_CHAT.name()))
                    .timeoutMs(5000)
                    .enabled(true)
                    .version(3L)
                    .updatedAt(originalUpdatedAt)
                    .build();

            AiModel chatModel = AiModel.builder()
                    .id(100L)
                    .providerId(10L)
                    .scope(AiScope.SYSTEM)
                    .modelName("qwen2.5:7b")
                    .displayName("Qwen 2.5")
                    .modelType(AiModelType.CHAT)
                    .enabled(true)
                    .build();

            when(currentUserContext.currentUserId()).thenReturn(0L);
            when(currentUserContext.isAdmin()).thenReturn(true);
            when(providerConfigRepository.findById(10L)).thenReturn(Optional.of(ollama));
            when(modelRepository.findById(100L)).thenReturn(Optional.of(chatModel));

            ProviderTestResult result = providerConfigService.testProvider(10L, 100L);

            assertThat(result.success()).isTrue();
            // 必须走定制 SQL 回写，严禁调用 repository.save()
            verify(providerConfigRepository).updateTestStatus(
                    eq(10L), any(OffsetDateTime.class), eq(ProviderTestStatus.SUCCESS));
            verify(providerConfigRepository, never()).save(any());
            assertThat(ollama.getVersion()).isEqualTo(3L);
            assertThat(ollama.getUpdatedAt()).isEqualTo(originalUpdatedAt);
        } finally {
            server.stop(0);
        }
    }

    // ==================== 3. 批量切换默认项（旧默认走批量 SQL 递增，新默认走 JPA save 递增） ====================

    @Test
    @DisplayName("3a. 切换默认供应商时，先批量清理旧默认（递增 version），再保存新默认")
    void setDefaultProvider_clearsOldDefaultViaBulkUpdateThenSavesNewDefault() {
        AiProviderConfig newDefault = AiProviderConfig.builder()
                .id(2L)
                .scope(AiScope.SYSTEM)
                .ownerUserId(null)
                .providerCode("deepseek-sys")
                .displayName("DeepSeek")
                .vendorType(AiVendorType.DEEPSEEK)
                .baseUrl("https://api.deepseek.com/v1")
                .defaultProtocol(AiProtocol.OPENAI_CHAT_COMPLETIONS.name())
                .supportedProtocols(List.of(AiProtocol.OPENAI_CHAT_COMPLETIONS.name()))
                .enabled(true)
                .defaultProvider(false)
                .version(0L)
                .build();

        when(currentUserContext.currentUserId()).thenReturn(0L);
        when(currentUserContext.isAdmin()).thenReturn(true);
        when(providerConfigRepository.findById(2L)).thenReturn(Optional.of(newDefault));

        providerConfigService.setDefaultProvider(2L);

        InOrder inOrder = inOrder(providerConfigRepository, registry);
        // 旧默认在 clearDefaultByScopeAndOwnerKey 的 JPQL 中执行 version = version + 1
        inOrder.verify(providerConfigRepository).clearDefaultByScopeAndOwnerKey(
                eq(AiScope.SYSTEM), eq(CurrentUserContext.SYSTEM_OWNER_KEY), any(OffsetDateTime.class));
        // 新默认通过 JPA save 触发 @Version 递增
        inOrder.verify(providerConfigRepository).save(argThat(p -> p.getId().equals(2L) && p.isDefaultProvider()));
    }

    @Test
    @DisplayName("3b. 管理员切换系统全局默认模型时，先批量清理旧默认（递增 version），再保存新默认")
    void setSystemDefaultModel_clearsOldDefaultViaBulkUpdateThenSavesNewDefault() {
        AiProviderConfig provider = AiProviderConfig.builder()
                .id(1L)
                .scope(AiScope.SYSTEM)
                .enabled(true)
                .build();
        AiModel targetModel = AiModel.builder()
                .id(20L)
                .providerId(1L)
                .scope(AiScope.SYSTEM)
                .modelName("deepseek-chat")
                .displayName("DeepSeek Chat")
                .modelType(AiModelType.CHAT)
                .enabled(true)
                .defaultModel(false)
                .version(0L)
                .build();

        when(currentUserContext.isAdmin()).thenReturn(true);
        when(modelRepository.findById(20L)).thenReturn(Optional.of(targetModel));
        when(providerConfigRepository.findById(1L)).thenReturn(Optional.of(provider));

        modelConfigService.setSystemDefaultModel(20L);

        InOrder inOrder = inOrder(modelRepository, registry);
        inOrder.verify(modelRepository).clearDefaultByScopeAndOwnerKeyAndModelType(
                eq(AiScope.SYSTEM),
                eq(CurrentUserContext.SYSTEM_OWNER_KEY),
                eq(AiModelType.CHAT),
                any(OffsetDateTime.class));
        inOrder.verify(modelRepository).save(argThat(m -> m.getId().equals(20L) && m.isDefaultModel()));
    }

    // ==================== 4. SSRF 分级防护 ====================

    @ParameterizedTest
    @ValueSource(strings = {
            "http://127.0.0.1:11434",
            "http://169.254.169.254/latest/meta-data",
            "http://10.0.0.1"
    })
    @DisplayName("4a. USER 作用域（BYOK）拦截回环、云元数据与 RFC1918 内网地址")
    void userScope_blocksLoopbackMetadataAndPrivateAddresses(String forbiddenUrl) {
        assertThatThrownBy(() -> validator.validateBaseUrl(
                forbiddenUrl,
                AiScope.USER,
                List.of(AiProtocol.OPENAI_CHAT_COMPLETIONS.name())))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                        .isEqualTo(ErrorCode.AI_INVALID_BASE_URL.getCode()));
    }

    @Test
    @DisplayName("4b. SYSTEM 作用域允许本地回环地址（如本地 Ollama）")
    void systemScope_allowsLoopbackAddress() {
        assertThatCode(() -> validator.validateBaseUrl(
                "http://127.0.0.1:11434",
                AiScope.SYSTEM,
                List.of(AiProtocol.OLLAMA_CHAT.name())))
                .doesNotThrowAnyException();
    }

    // ==================== 5. 用户偏好切换不污染 SYSTEM 默认项 ====================

    @Test
    @DisplayName("5. 用户偏好切换仅写入 user_ai_preferences，绝不修改 ai_models / ai_provider_configs 的 SYSTEM 默认项")
    void switchActiveModel_onlyWritesUserPreferenceWithoutMutatingSystemDefaults() {
        Long userId = 42L;
        AiProviderConfig systemProvider = AiProviderConfig.builder()
                .id(1L)
                .scope(AiScope.SYSTEM)
                .ownerUserId(null)
                .displayName("系统 DeepSeek")
                .enabled(true)
                .defaultProvider(false)
                .build();
        AiModel nonDefaultSystemModel = AiModel.builder()
                .id(20L)
                .providerId(1L)
                .scope(AiScope.SYSTEM)
                .ownerUserId(null)
                .modelName("deepseek-reasoner")
                .displayName("DeepSeek R1")
                .modelType(AiModelType.CHAT)
                .enabled(true)
                .defaultModel(false) // 非全局默认模型
                .version(0L)
                .build();

        when(currentUserContext.currentUserId()).thenReturn(userId);
        when(modelRepository.findById(20L)).thenReturn(Optional.of(nonDefaultSystemModel));
        when(providerConfigRepository.findById(1L)).thenReturn(Optional.of(systemProvider));
        when(preferenceRepository.findByUserIdAndModelTypeAndScene(userId, AiModelType.CHAT, "DEFAULT"))
                .thenReturn(Optional.empty());
        when(preferenceRepository.save(any(UserAiPreference.class)))
                .thenAnswer(inv -> {
                    UserAiPreference p = inv.getArgument(0);
                    p.setId(99L);
                    return p;
                });

        UserAiPreferenceDTO dto = preferenceService.switchActiveModel(
                new SwitchActiveModelRequest(AiModelType.CHAT, "DEFAULT", 20L));

        // 1) 验证偏好表已写入正确指针
        ArgumentCaptor<UserAiPreference> captor = ArgumentCaptor.forClass(UserAiPreference.class);
        verify(preferenceRepository).save(captor.capture());
        assertThat(captor.getValue().getUserId()).isEqualTo(userId);
        assertThat(captor.getValue().getModelType()).isEqualTo(AiModelType.CHAT);
        assertThat(captor.getValue().getScene()).isEqualTo("DEFAULT");
        assertThat(captor.getValue().getProviderId()).isEqualTo(1L);
        assertThat(captor.getValue().getModelId()).isEqualTo(20L);
        assertThat(dto.modelId()).isEqualTo(20L);

        // 2) 关键断言：绝对不修改 SYSTEM 模型或供应商表，也不碰全局默认标记
        verify(modelRepository, never()).save(any());
        verify(modelRepository, never()).clearDefaultByScopeAndOwnerKeyAndModelType(any(), any(), any(), any());
        verify(providerConfigRepository, never()).save(any());
        verify(providerConfigRepository, never()).clearDefaultByScopeAndOwnerKey(any(), any(), any());
        assertThat(nonDefaultSystemModel.isDefaultModel()).isFalse();
        assertThat(nonDefaultSystemModel.getVersion()).isZero();
    }

    /**
     * 仅用于单测的空事务管理器，避免 mock TransactionTemplate 带来的泛型回调噪声。
     */
    private static final class NoOpTransactionManager extends AbstractPlatformTransactionManager {
        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
        }
    }
}
