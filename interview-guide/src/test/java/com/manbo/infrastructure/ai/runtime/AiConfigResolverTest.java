package com.manbo.infrastructure.ai.runtime;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.infrastructure.ai.model.*;
import com.manbo.infrastructure.ai.port.AiModelConfigStore;
import com.manbo.infrastructure.ai.protocol.*;
import com.manbo.infrastructure.crypto.AesGcmCryptoService;
import com.manbo.modules.aiprovider.model.AiModel;
import com.manbo.modules.aiprovider.model.AiProviderConfig;
import com.manbo.modules.aiprovider.model.UserAiPreference;
import com.manbo.modules.aiprovider.repository.AiModelRepository;
import com.manbo.modules.aiprovider.repository.AiProviderConfigRepository;
import com.manbo.modules.aiprovider.repository.UserAiPreferenceRepository;
import com.manbo.modules.aiprovider.service.JpaAiModelConfigStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("AiConfigResolver 四级路由与配置合并单元测试")
class AiConfigResolverTest {


    private AiModelConfigStore aiModelConfigStore;
    @Mock
    private AiProviderConfigRepository providerConfigRepository;
    @Mock
    private AiModelRepository modelRepository;
    @Mock
    private UserAiPreferenceRepository preferenceRepository;
    @Mock
    private AesGcmCryptoService cryptoService;

    private AiConfigResolver resolver;

    @BeforeEach
    void setUp() {
        aiModelConfigStore = new JpaAiModelConfigStore(
                providerConfigRepository,
                modelRepository,
                preferenceRepository
        );
        AiProtocolRegistry protocolRegistry = new AiProtocolRegistry(List.of(
                new OpenAiChatCompletionsAdapter(),
                new OpenAiEmbeddingsAdapter(),
                new OllamaChatAdapter(),
                new OllamaEmbedAdapter()
        ));
        resolver = new AiConfigResolver(
                aiModelConfigStore,
                cryptoService,
                protocolRegistry
        );
    }

    @Test
    @DisplayName("第 1 级：显式 modelId 命中，且协议级 Header 覆盖全局 Header、正确拼装 configVersion")
    void explicitModel_hitsLevel1_andMergesHeadersAndVersion() {
        Map<String, String> extraHeaders = new LinkedHashMap<>();
        extraHeaders.put("X-Common", "global-val");
        extraHeaders.put("X-Override", "from-global");

        Map<String, String> protocolHeaders = new LinkedHashMap<>();
        protocolHeaders.put("X-Override", "from-protocol");
        protocolHeaders.put("X-Proto-Only", "proto-val");

        AiProviderConfig provider = AiProviderConfig.builder()
                .id(10L)
                .scope(AiScope.SYSTEM)
                .ownerUserId(null)
                .providerCode("openai-hub")
                .displayName("OpenAI Hub")
                .vendorType(AiVendorType.OPENAI)
                .baseUrl("https://api.example.com/v1")
                .apiKeyEncrypted("enc-key-10")
                .defaultProtocol(AiProtocol.OPENAI_CHAT_COMPLETIONS.name())
                .supportedProtocols(List.of(AiProtocol.OPENAI_CHAT_COMPLETIONS.name()))
                .extraHeaders(extraHeaders)
                .protocolConfigs(Map.of(
                        AiProtocol.OPENAI_CHAT_COMPLETIONS.name(),
                        ProtocolEndpointConfig.builder()
                                .endpointPath("/custom/chat/completions")
                                .headers(protocolHeaders)
                                .build()
                ))
                .timeoutMs(45_000)
                .maxRetries((short) 3)
                .enabled(true)
                .version(3L)
                .build();

        AiModel model = AiModel.builder()
                .id(20L)
                .providerId(10L)
                .scope(AiScope.SYSTEM)
                .ownerUserId(null)
                .modelName("gpt-4o-mini")
                .displayName("GPT-4o Mini")
                .modelType(AiModelType.CHAT)
                .apiProtocol(null) // 回退到 provider.defaultProtocol
                .defaultParams(Map.of("temperature", 0.5))
                .enabled(true)
                .version(7L)
                .build();

        when(modelRepository.findById(20L)).thenReturn(Optional.of(model));
        when(providerConfigRepository.findById(10L)).thenReturn(Optional.of(provider));
        when(cryptoService.decrypt("enc-key-10")).thenReturn("sk-plain-10");

        ResolvedAiConfig resolved = resolver.resolve(AiRouteRequest.explicitModel(100L, AiModelType.CHAT, 20L));

        assertThat(resolved.modelId()).isEqualTo(20L);
        assertThat(resolved.providerId()).isEqualTo(10L);
        assertThat(resolved.effectiveProtocol()).isEqualTo(AiProtocol.OPENAI_CHAT_COMPLETIONS.name());
        assertThat(resolved.endpointPath()).isEqualTo("/custom/chat/completions");
        assertThat(resolved.decryptedApiKey()).isEqualTo("sk-plain-10");
        assertThat(resolved.configVersion()).isEqualTo("p3:m7");
        assertThat(resolved.timeoutMs()).isEqualTo(45_000);
        assertThat(resolved.maxRetries()).isEqualTo(3);
        assertThat(resolved.mergedHeaders())
                .containsEntry("X-Common", "global-val")
                .containsEntry("X-Override", "from-protocol")
                .containsEntry("X-Proto-Only", "proto-val");
        assertThat(resolved.mergedParams()).containsEntry("temperature", 0.5);
        verifyNoInteractions(preferenceRepository);
    }

    @Test
    @DisplayName("防 IDOR：显式 modelId 访问他人 USER 私有模型直接拒绝（FORBIDDEN）")
    void explicitModel_otherUserPrivateModel_throwsForbidden() {
        AiModel otherUsersModel = AiModel.builder()
                .id(99L)
                .providerId(88L)
                .scope(AiScope.USER)
                .ownerUserId(200L)
                .modelName("gpt-4o")
                .displayName("User200 Private")
                .modelType(AiModelType.CHAT)
                .enabled(true)
                .build();

        when(modelRepository.findById(99L)).thenReturn(Optional.of(otherUsersModel));

        assertThatThrownBy(() -> resolver.resolve(AiRouteRequest.explicitModel(100L, AiModelType.CHAT, 99L)))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.FORBIDDEN.getCode());

        verifyNoInteractions(providerConfigRepository, preferenceRepository, cryptoService);
    }

    @Test
    @DisplayName("第 1 级显式 modelId 已禁用时直接报错，不静默降级")
    void explicitModel_disabledModel_throwsDisabled() {
        AiModel disabledModel = systemChatModel(21L, 10L, "qwen-plus", false, 1L);
        when(modelRepository.findById(21L)).thenReturn(Optional.of(disabledModel));

        assertThatThrownBy(() -> resolver.resolve(AiRouteRequest.explicitModel(100L, AiModelType.CHAT, 21L)))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.AI_MODEL_DISABLED.getCode());
    }

    @Test
    @DisplayName("第 2 级：命中用户场景偏好（VOICE_INTERVIEW）直接返回，不查 DEFAULT 与系统默认")
    void scenePreference_hitsLevel2() {
        AiProviderConfig userProvider = userOpenAiProvider(30L, 100L, "my-key-hub", true, 2L);
        AiModel userModel = AiModel.builder()
                .id(31L)
                .providerId(30L)
                .scope(AiScope.USER)
                .ownerUserId(100L)
                .modelName("deepseek-chat")
                .displayName("My DeepSeek")
                .modelType(AiModelType.CHAT)
                .enabled(true)
                .version(4L)
                .build();
        UserAiPreference pref = UserAiPreference.builder()
                .userId(100L)
                .modelType(AiModelType.CHAT)
                .scene("VOICE_INTERVIEW")
                .providerId(30L)
                .modelId(31L)
                .build();

        when(preferenceRepository.findByUserIdAndModelTypeAndScene(100L, AiModelType.CHAT, "VOICE_INTERVIEW"))
                .thenReturn(Optional.of(pref));
        when(modelRepository.findById(31L)).thenReturn(Optional.of(userModel));
        when(providerConfigRepository.findById(30L)).thenReturn(Optional.of(userProvider));
        when(cryptoService.decrypt("enc-30")).thenReturn("sk-user-30");

        ResolvedAiConfig resolved = resolver.resolve(AiRouteRequest.chatByScene(100L, "VOICE_INTERVIEW"));

        assertThat(resolved.modelId()).isEqualTo(31L);
        assertThat(resolved.scope()).isEqualTo(AiScope.USER);
        assertThat(resolved.configVersion()).isEqualTo("p2:m4");
        verify(preferenceRepository, never())
                .findByUserIdAndModelTypeAndScene(100L, AiModelType.CHAT, UserAiPreference.DEFAULT_SCENE);
        verify(modelRepository, never()).findActiveSystemDefaultModel(any());
    }

    @Test
    @DisplayName("第 2 级偏好指向的模型已禁用 -> 自动降级到第 3 级 DEFAULT 偏好")
    void scenePreferenceDisabled_fallsBackToDefaultPreference() {
        UserAiPreference scenePref = UserAiPreference.builder()
                .userId(100L)
                .modelType(AiModelType.CHAT)
                .scene("VOICE_INTERVIEW")
                .providerId(10L)
                .modelId(21L)
                .build();
        UserAiPreference defaultPref = UserAiPreference.builder()
                .userId(100L)
                .modelType(AiModelType.CHAT)
                .scene(UserAiPreference.DEFAULT_SCENE)
                .providerId(10L)
                .modelId(22L)
                .build();

        AiProviderConfig sysProvider = systemOpenAiProvider(10L, "aliyun", true, 1L);
        AiModel disabledSceneModel = systemChatModel(21L, 10L, "qwen-max", false, 1L);
        AiModel activeDefaultPrefModel = systemChatModel(22L, 10L, "qwen-plus", true, 2L);

        when(preferenceRepository.findByUserIdAndModelTypeAndScene(100L, AiModelType.CHAT, "VOICE_INTERVIEW"))
                .thenReturn(Optional.of(scenePref));
        when(modelRepository.findById(21L)).thenReturn(Optional.of(disabledSceneModel));

        when(preferenceRepository.findByUserIdAndModelTypeAndScene(100L, AiModelType.CHAT, UserAiPreference.DEFAULT_SCENE))
                .thenReturn(Optional.of(defaultPref));
        when(modelRepository.findById(22L)).thenReturn(Optional.of(activeDefaultPrefModel));
        when(providerConfigRepository.findById(10L)).thenReturn(Optional.of(sysProvider));
        when(cryptoService.decrypt("enc-10")).thenReturn("sk-sys-10");

        ResolvedAiConfig resolved = resolver.resolve(AiRouteRequest.chatByScene(100L, "VOICE_INTERVIEW"));

        assertThat(resolved.modelId()).isEqualTo(22L);
        assertThat(resolved.modelName()).isEqualTo("qwen-plus");
        verify(modelRepository, never()).findActiveSystemDefaultModel(any());
    }

    @Test
    @DisplayName("第 2/3 级偏好均未命中或已禁用 -> 自动降级到第 4 级 SYSTEM 全局默认")
    void preferencesUnavailable_fallsBackToSystemDefault() {
        UserAiPreference defaultPref = UserAiPreference.builder()
                .userId(100L)
                .modelType(AiModelType.CHAT)
                .scene(UserAiPreference.DEFAULT_SCENE)
                .providerId(30L)
                .modelId(31L)
                .build();

        AiProviderConfig disabledUserProvider = userOpenAiProvider(30L, 100L, "dead-hub", false, 1L);
        AiModel userModel = AiModel.builder()
                .id(31L)
                .providerId(30L)
                .scope(AiScope.USER)
                .ownerUserId(100L)
                .modelName("gpt-4o")
                .displayName("Dead Hub Model")
                .modelType(AiModelType.CHAT)
                .enabled(true)
                .build();

        AiProviderConfig sysProvider = systemOpenAiProvider(10L, "aliyun", true, 5L);
        AiModel sysDefaultModel = systemChatModel(20L, 10L, "qwen-turbo", true, 6L);
        sysDefaultModel.setDefaultModel(true);

        when(preferenceRepository.findByUserIdAndModelTypeAndScene(100L, AiModelType.CHAT, "RESUME_ANALYSIS"))
                .thenReturn(Optional.empty());
        when(preferenceRepository.findByUserIdAndModelTypeAndScene(100L, AiModelType.CHAT, UserAiPreference.DEFAULT_SCENE))
                .thenReturn(Optional.of(defaultPref));
        when(modelRepository.findById(31L)).thenReturn(Optional.of(userModel));
        when(providerConfigRepository.findById(30L)).thenReturn(Optional.of(disabledUserProvider));

        when(modelRepository.findActiveSystemDefaultModel(AiModelType.CHAT)).thenReturn(Optional.of(sysDefaultModel));
        when(providerConfigRepository.findById(10L)).thenReturn(Optional.of(sysProvider));
        when(cryptoService.decrypt("enc-10")).thenReturn("sk-sys-10");

        ResolvedAiConfig resolved = resolver.resolve(AiRouteRequest.chatByScene(100L, "RESUME_ANALYSIS"));

        assertThat(resolved.modelId()).isEqualTo(20L);
        assertThat(resolved.modelName()).isEqualTo("qwen-turbo");
        assertThat(resolved.configVersion()).isEqualTo("p5:m6");
    }

    @Test
    @DisplayName("EMBEDDING 默认解析跳过用户偏好直达 SYSTEM 默认；无密钥本地 Ollama 不触发解密")
    void embedding_skipsUserPreference_andOllamaSkipsDecrypt() {
        AiProviderConfig ollamaProvider = AiProviderConfig.builder()
                .id(50L)
                .scope(AiScope.SYSTEM)
                .ownerUserId(null)
                .providerCode("local-ollama")
                .displayName("Local Ollama")
                .vendorType(AiVendorType.OLLAMA)
                .baseUrl("http://127.0.0.1:11434")
                .apiKeyEncrypted(null)
                .defaultProtocol(AiProtocol.OLLAMA_EMBED.name())
                .supportedProtocols(List.of(AiProtocol.OLLAMA_EMBED.name()))
                .enabled(true)
                .version(1L)
                .build();
        AiModel embedModel = AiModel.builder()
                .id(51L)
                .providerId(50L)
                .scope(AiScope.SYSTEM)
                .ownerUserId(null)
                .modelName("bge-m3")
                .displayName("BGE-M3")
                .modelType(AiModelType.EMBEDDING)
                .apiProtocol(AiProtocol.OLLAMA_EMBED.name())
                .defaultParams(Map.of("dimensions", 1024))
                .enabled(true)
                .defaultModel(true)
                .version(2L)
                .build();

        when(modelRepository.findActiveSystemDefaultModel(AiModelType.EMBEDDING))
                .thenReturn(Optional.of(embedModel));
        when(providerConfigRepository.findById(50L)).thenReturn(Optional.of(ollamaProvider));

        ResolvedAiConfig resolved = resolver.resolve(AiRouteRequest.embedding(null));

        assertThat(resolved.modelId()).isEqualTo(51L);
        assertThat(resolved.effectiveProtocol()).isEqualTo(AiProtocol.OLLAMA_EMBED.name());
        assertThat(resolved.endpointPath()).isEqualTo("/api/embed");
        assertThat(resolved.decryptedApiKey()).isNull();
        assertThat(resolved.mergedParams()).containsEntry("dimensions", 1024);
        verifyNoInteractions(preferenceRepository, cryptoService);
    }

    @Test
    @DisplayName("兼容按 providerCode 路由：优先命中当前用户私有供应商，再回退 SYSTEM")
    void byProviderCode_prefersUserScopeBeforeSystem() {
        AiProviderConfig userProvider = userOpenAiProvider(30L, 100L, "deepseek", true, 1L);
        AiModel userModel = AiModel.builder()
                .id(31L)
                .providerId(30L)
                .scope(AiScope.USER)
                .ownerUserId(100L)
                .modelName("deepseek-reasoner")
                .displayName("My DeepSeek R1")
                .modelType(AiModelType.CHAT)
                .enabled(true)
                .version(1L)
                .build();

        when(providerConfigRepository.findByScopeAndOwnerKeyAndProviderCode(AiScope.USER, 100L, "deepseek"))
                .thenReturn(Optional.of(userProvider));
        when(modelRepository.findByProviderIdAndEnabledTrueOrderByPriorityAscIdAsc(30L))
                .thenReturn(List.of(userModel));
        when(cryptoService.decrypt("enc-30")).thenReturn("sk-user-30");

        ResolvedAiConfig resolved = resolver.resolve(
                AiRouteRequest.byProviderCode(100L, AiModelType.CHAT, "deepseek"));

        assertThat(resolved.providerId()).isEqualTo(30L);
        assertThat(resolved.modelId()).isEqualTo(31L);
        verify(providerConfigRepository, never())
                .findByScopeAndOwnerKeyAndProviderCode(AiScope.SYSTEM, 0L, "deepseek");
    }

    @Test
    @DisplayName("探活专用 resolveForProbe 允许对未启用的草稿供应商和模型组装快照，并安全过滤 JSONB 中的 null 值")
    void resolveForProbe_allowsDisabledDraftAndFiltersNullMapEntries() {
        Map<String, String> dirtyHeaders = new LinkedHashMap<>();
        dirtyHeaders.put("X-Valid", "ok");
        dirtyHeaders.put("X-Null-Val", null);
        dirtyHeaders.put("  ", "blank-key");

        Map<String, Object> dirtyParams = new LinkedHashMap<>();
        dirtyParams.put("temperature", 0.3);
        dirtyParams.put("nullParam", null);

        AiProviderConfig draftProvider = systemOpenAiProvider(10L, "draft", false, 0L);
        draftProvider.setExtraHeaders(dirtyHeaders);
        AiModel draftModel = systemChatModel(20L, 10L, "gpt-4o-mini", false, 0L);
        draftModel.setDefaultParams(dirtyParams);

        when(cryptoService.decrypt("enc-10")).thenReturn("sk-draft");

        ResolvedAiConfig resolved = resolver.resolveForProbe(
                JpaAiModelConfigStore.toProviderSnapshot(draftProvider),
                JpaAiModelConfigStore.toModelSnapshot(draftModel));

        assertThat(resolved.endpointPath()).isEqualTo("/chat/completions");
        assertThat(resolved.decryptedApiKey()).isEqualTo("sk-draft");
        assertThat(resolved.mergedHeaders()).containsOnlyKeys("X-Valid");
        assertThat(resolved.mergedParams()).containsOnlyKeys("temperature");
    }

    // ==================== 构造辅助方法 ====================

    private AiProviderConfig systemOpenAiProvider(Long id, String code, boolean enabled, Long version) {
        return AiProviderConfig.builder()
                .id(id)
                .scope(AiScope.SYSTEM)
                .ownerUserId(null)
                .providerCode(code)
                .displayName(code)
                .vendorType(AiVendorType.OPENAI)
                .baseUrl("https://api.example.com/v1")
                .apiKeyEncrypted("enc-" + id)
                .defaultProtocol(AiProtocol.OPENAI_CHAT_COMPLETIONS.name())
                .supportedProtocols(List.of(AiProtocol.OPENAI_CHAT_COMPLETIONS.name()))
                .enabled(enabled)
                .version(version)
                .build();
    }

    private AiProviderConfig userOpenAiProvider(Long id, Long ownerUserId, String code, boolean enabled, Long version) {
        return AiProviderConfig.builder()
                .id(id)
                .scope(AiScope.USER)
                .ownerUserId(ownerUserId)
                .providerCode(code)
                .displayName(code)
                .vendorType(AiVendorType.OPENAI)
                .baseUrl("https://user-api.example.com/v1")
                .apiKeyEncrypted("enc-" + id)
                .defaultProtocol(AiProtocol.OPENAI_CHAT_COMPLETIONS.name())
                .supportedProtocols(List.of(AiProtocol.OPENAI_CHAT_COMPLETIONS.name()))
                .enabled(enabled)
                .version(version)
                .build();
    }

    private AiModel systemChatModel(Long id, Long providerId, String modelName, boolean enabled, Long version) {
        return AiModel.builder()
                .id(id)
                .providerId(providerId)
                .scope(AiScope.SYSTEM)
                .ownerUserId(null)
                .modelName(modelName)
                .displayName(modelName)
                .modelType(AiModelType.CHAT)
                .enabled(enabled)
                .version(version)
                .build();
    }
}
