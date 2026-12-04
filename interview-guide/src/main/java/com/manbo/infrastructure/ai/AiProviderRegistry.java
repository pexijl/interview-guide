package com.manbo.infrastructure.ai;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.infrastructure.config.AiProviderProperties;
import com.manbo.infrastructure.crypto.AesGcmCryptoService;
import com.manbo.modules.aiprovider.model.*;
import com.manbo.modules.aiprovider.repository.AiModelRepository;
import com.manbo.modules.aiprovider.repository.AiProviderConfigRepository;
import com.manbo.modules.aiprovider.repository.UserAiPreferenceRepository;
import com.manbo.modules.aiprovider.service.CurrentUserContext;
import com.openai.client.OpenAIClient;
import io.micrometer.observation.ObservationRegistry;
import jakarta.annotation.Nullable;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.api.Advisor;
import org.springframework.ai.document.MetadataMode;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.OpenAiEmbeddingModel;
import org.springframework.ai.openai.OpenAiEmbeddingOptions;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

/**
 * AI 供应商注册管理（P1→P2 最小过渡适配版：底层切换为三表仓储，对外签名保持兼容）。
 */
@Slf4j
@Component
public class AiProviderRegistry {

    private final AiProviderProperties properties;
    private final AtomicReference<CacheState> cacheRef = new AtomicReference<>(new CacheState());
    private final AiProviderConfigRepository providerConfigRepository;
    private final AiModelRepository modelRepository;
    private final UserAiPreferenceRepository preferenceRepository;
    private final CurrentUserContext currentUserContext;
    private final AesGcmCryptoService cryptoService;
    private final ToolCallingManager toolCallingManager;
    private final ObservationRegistry observationRegistry;
    private final ToolCallback interviewSkillsToolCallback;

    @Autowired
    public AiProviderRegistry(
            AiProviderProperties properties,
            AiProviderConfigRepository providerConfigRepository,
            AiModelRepository modelRepository,
            UserAiPreferenceRepository preferenceRepository,
            CurrentUserContext currentUserContext,
            AesGcmCryptoService cryptoService,
            ToolCallingManager toolCallingManager,
            @Nullable ObservationRegistry observationRegistry,
            @Nullable @Qualifier("interviewSkillsToolCallback") ToolCallback interviewSkillsToolCallback
    ) {
        this.properties = properties;
        this.providerConfigRepository = providerConfigRepository;
        this.modelRepository = modelRepository;
        this.preferenceRepository = preferenceRepository;
        this.currentUserContext = currentUserContext;
        this.cryptoService = cryptoService;
        this.toolCallingManager = toolCallingManager;
        this.observationRegistry = observationRegistry;
        this.interviewSkillsToolCallback = interviewSkillsToolCallback;
    }

    /**
     * 供单元测试与纯配置回落模式使用的便利构造器。
     */
    public AiProviderRegistry(
            AiProviderProperties properties,
            ToolCallingManager toolCallingManager,
            @Nullable ObservationRegistry observationRegistry,
            @Nullable @Qualifier("interviewSkillsToolCallback") ToolCallback interviewSkillsToolCallback
    ) {
        this(
                properties,
                null,
                null,
                null,
                null,
                null,
                toolCallingManager,
                observationRegistry,
                interviewSkillsToolCallback
        );
    }

    /**
     * 获取指定提供商编码的 ChatClient。
     *
     * @param providerId 供应商编码（对应新表 provider_code）
     * @return ChatClient 实例
     * @throws IllegalArgumentException 如果 providerId 为空或未知
     */
    public ChatClient getChatClient(String providerId) {
        CacheState cache = cacheRef.get();
        String normalizedId = requireProviderId(providerId);
        if (isPropertiesFallbackMode()) {
            return getChatClientByKey(cache, normalizedId, () -> loadProviderFromPropertiesOrThrow(normalizedId));
        }
        ProviderSnapshot snapshot = loadChatByProviderCodeOrThrow(normalizedId);
        return getChatClientByKey(cache, snapshot.modelCacheKey(), () -> snapshot);
    }

    /**
     * 获取当前激活的默认 ChatClient（优先用户偏好，降级 SYSTEM 默认模型）。
     */
    public ChatClient getDefaultChatClient() {
        CacheState cache = cacheRef.get();
        if (isPropertiesFallbackMode()) {
            String id = resolveDefaultChatProviderIdFromProperties(cache);
            return getChatClientByKey(cache, id, () -> loadProviderFromPropertiesOrThrow(id));
        }
        ProviderSnapshot snapshot = loadDefaultChatOrThrow();
        return getChatClientByKey(cache, snapshot.modelCacheKey(), () -> snapshot);
    }

    /**
     * 获取默认 Provider 的 Plain ChatClient，当前用于知识库查询。
     * 不注册工具回调、ToolCall 或 Logger Advisor，仅注册 SafeGuardAdvisor。
     */
    public ChatClient getPlainChatClient() {
        CacheState cache = cacheRef.get();
        if (isPropertiesFallbackMode()) {
            String id = resolveDefaultChatProviderIdFromProperties(cache);
            return getPlainChatClientByKey(cache, id, () -> loadProviderFromPropertiesOrThrow(id));
        }
        ProviderSnapshot snapshot = loadDefaultChatOrThrow();
        return getPlainChatClientByKey(cache, snapshot.modelCacheKey(), () -> snapshot);
    }

    /**
     * 获取指定提供程序的 ChatClient；若为 null、blank 或 "default"，则回退至当前默认激活项。
     */
    public ChatClient getChatClientOrDefault(String providerId) {
        if (isDefaultAlias(providerId)) {
            return getDefaultChatClient();
        }
        return getChatClient(providerId);
    }

    /**
     * 获取指定 Provider 的 Plain ChatClient；若为 null、blank 或 "default"，回退至默认激活项。
     */
    public ChatClient getPlainChatClient(String providerId) {
        if (isDefaultAlias(providerId)) {
            return getPlainChatClient();
        }
        CacheState cache = cacheRef.get();
        String normalizedId = providerId.trim();
        if (isPropertiesFallbackMode()) {
            return getPlainChatClientByKey(cache, normalizedId, () -> loadProviderFromPropertiesOrThrow(normalizedId));
        }
        ProviderSnapshot snapshot = loadChatByProviderCodeOrThrow(normalizedId);
        return getPlainChatClientByKey(cache, snapshot.modelCacheKey(), () -> snapshot);
    }

    /**
     * 获取语音面试专用 ChatClient：SkillsTool + ToolCallAdvisor（流式）。
     * 不加 Memory Advisor（语音面试手动管理对话历史）。
     */
    public ChatClient getVoiceChatClient(String providerId) {
        CacheState cache = cacheRef.get();
        if (isPropertiesFallbackMode()) {
            String id = isDefaultAlias(providerId)
                    ? resolveDefaultChatProviderIdFromProperties(cache)
                    : providerId.trim();
            return getVoiceChatClientByKey(cache, id, () -> loadProviderFromPropertiesOrThrow(id));
        }
        ProviderSnapshot snapshot = isDefaultAlias(providerId)
                ? loadDefaultChatOrThrow()
                : loadChatByProviderCodeOrThrow(providerId.trim());
        return getVoiceChatClientByKey(cache, snapshot.modelCacheKey(), () -> snapshot);
    }

    /**
     * 原子切换缓存并回收旧 OpenAIClient，重新加载所有 provider。
     */
    public void reload() {
        CacheState previous = cacheRef.getAndSet(new CacheState());
        int size = previous.clients.size() + previous.chatModels.size() + previous.embeddingModels.size();
        closeClients(previous);
        log.info("[AiProviderRegistry] 缓存已清除({} 条记录)下次访问时将重新创建客户端", size);
    }

    @PreDestroy
    public void destroy() {
        closeClients(cacheRef.get());
    }

    public EmbeddingModel getEmbeddingModel(String providerId) {
        CacheState cache = cacheRef.get();
        String normalizedId = requireProviderId(providerId);
        if (isPropertiesFallbackMode()) {
            return getEmbeddingModelByKey(cache, normalizedId, () -> loadProviderFromPropertiesOrThrow(normalizedId));
        }
        ProviderSnapshot snapshot = loadEmbeddingByProviderCodeOrThrow(normalizedId);
        return getEmbeddingModelByKey(cache, snapshot.modelCacheKey(), () -> snapshot);
    }

    public EmbeddingModel getDefaultEmbeddingModel() {
        CacheState cache = cacheRef.get();
        if (isPropertiesFallbackMode()) {
            String id = resolveDefaultEmbeddingProviderIdFromProperties(cache);
            return getEmbeddingModelByKey(cache, id, () -> loadProviderFromPropertiesOrThrow(id));
        }
        ProviderSnapshot snapshot = loadDefaultEmbeddingOrThrow();
        return getEmbeddingModelByKey(cache, snapshot.modelCacheKey(), () -> snapshot);
    }

    // ===== 客户端缓存与构建 =====

    private ChatClient getChatClientByKey(
            CacheState cache, String cacheKey, SnapshotSupplier snapshotSupplier) {
        return cache.clients.computeIfAbsent(cacheKey, key -> {
            log.info("[AiProviderRegistry] 正在为 key {} 创建新客户端", key);
            return createChatClient(cache, key, snapshotSupplier);
        });
    }

    private ChatClient getPlainChatClientByKey(
            CacheState cache, String cacheKey, SnapshotSupplier snapshotSupplier) {
        return cache.clients.computeIfAbsent(cacheKey + ":plain", key ->
                createPlainChatClient(cache, cacheKey, snapshotSupplier));
    }

    private ChatClient getVoiceChatClientByKey(
            CacheState cache, String cacheKey, SnapshotSupplier snapshotSupplier) {
        return cache.clients.computeIfAbsent(cacheKey + ":voice", key ->
                createVoiceChatClient(cache, cacheKey, snapshotSupplier));
    }

    private EmbeddingModel getEmbeddingModelByKey(
            CacheState cache, String cacheKey, SnapshotSupplier snapshotSupplier) {
        return cache.embeddingModels.computeIfAbsent(cacheKey, key -> {
            log.info("[AiProviderRegistry] 正在为 key {} 创建新的 Embedding 模型", key);
            return createEmbeddingModel(cache, snapshotSupplier.get());
        });
    }

    private ChatClient createChatClient(
            CacheState cache, String cacheKey, SnapshotSupplier snapshotSupplier) {
        OpenAiChatModel chatModel = getChatModel(cache, cacheKey, snapshotSupplier);

        ChatClient.Builder builder = ChatClient.builder(chatModel);
        if (interviewSkillsToolCallback != null) {
            builder.defaultTools(interviewSkillsToolCallback);
        }
        List<Advisor> advisors = AdvisorPolicy.forDefaultClient(toolCallingManager);
        builder.defaultAdvisors(advisors);
        log.info("[AiProviderRegistry] 已为 {} 应用了 {} 个拦截器", cacheKey, advisors.size());
        return builder.build();
    }

    private ChatClient createPlainChatClient(
            CacheState cache, String cacheKey, SnapshotSupplier snapshotSupplier) {
        OpenAiChatModel chatModel = getChatModel(cache, cacheKey, snapshotSupplier);
        ChatClient.Builder builder = ChatClient.builder(chatModel);
        builder.defaultAdvisors(AdvisorPolicy.forPlainClient());
        log.info("[AiProviderRegistry] 为 {} 创建了不含 Tool 的普通 ChatClient", cacheKey);
        return builder.build();
    }

    private ChatClient createVoiceChatClient(
            CacheState cache, String cacheKey, SnapshotSupplier snapshotSupplier) {
        OpenAiChatModel chatModel = getChatModel(cache, cacheKey, snapshotSupplier);

        ChatClient.Builder builder = ChatClient.builder(chatModel);
        if (interviewSkillsToolCallback != null) {
            builder.defaultTools(interviewSkillsToolCallback);
        }
        builder.defaultAdvisors(AdvisorPolicy.forVoiceClient(toolCallingManager));
        log.info("[AiProviderRegistry] 为 {} 创建了语音 ChatClient (包含 SkillsTool 和流式 ToolCall)", cacheKey);
        return builder.build();
    }

    private OpenAiChatModel getChatModel(
            CacheState cache, String cacheKey, SnapshotSupplier snapshotSupplier) {
        return cache.chatModels.computeIfAbsent(cacheKey, key -> {
            log.info("[AiProviderRegistry] 正在创建新的 ChatModel：{}", key);
            return buildChatModel(cache, snapshotSupplier.get());
        });
    }

    private OpenAiChatModel buildChatModel(CacheState cache, ProviderSnapshot config) {
        log.info("[AiProviderRegistry] 正在构建 ChatModel - Provider: {}, BaseUrl: {}, Model: {}",
                config.providerCode(), config.baseUrl(), config.model());

        OpenAIClient openAiClient = getOpenAiClient(cache, config);

        OpenAiChatOptions options = OpenAiChatOptions.builder()
                .model(config.model())
                .temperature(config.temperature() != null ? config.temperature() : 0.2)
                .build();

        return OpenAiChatModel.builder()
                .openAiClient(openAiClient)
                .openAiClientAsync(openAiClient.async())
                .options(options)
                .observationRegistry(observationRegistry != null ? observationRegistry : ObservationRegistry.NOOP)
                .build();
    }

    private EmbeddingModel createEmbeddingModel(CacheState cache, ProviderSnapshot config) {
        if (!config.supportsEmbedding() || !StringUtils.hasText(config.embeddingModel())) {
            throw new BusinessException(
                    ErrorCode.PROVIDER_CONFIG_READ_FAILED,
                    "Provider '" + config.providerCode() + "' 未配置可用的 Embedding 模型，无法执行知识库向量化");
        }

        log.info("[AiProviderRegistry] 构建 Embedding 模型 - Provider: {}, BaseUrl: {}, Model: {}",
                config.providerCode(), config.baseUrl(), config.embeddingModel());

        OpenAIClient openAiClient = getOpenAiClient(cache, config);
        OpenAiEmbeddingOptions options = OpenAiEmbeddingOptions.builder()
                .model(config.embeddingModel())
                .dimensions(resolveEmbeddingDimensions(config.embeddingDimensions()))
                .build();

        return OpenAiEmbeddingModel.builder()
                .openAiClient(openAiClient)
                .metadataMode(MetadataMode.EMBED)
                .options(options)
                .observationRegistry(observationRegistry != null ? observationRegistry : ObservationRegistry.NOOP)
                .build();
    }

    private OpenAIClient getOpenAiClient(CacheState cache, ProviderSnapshot config) {
        return cache.openAiClients.computeIfAbsent(config.providerCacheKey(), key -> {
            Integer timeoutMs = config.timeoutMs();
            if (timeoutMs != null && timeoutMs > 0) {
                int connectTimeoutMs = Math.min(10_000, timeoutMs);
                return OpenAiClientFactory.create(config.baseUrl(), config.apiKey(), connectTimeoutMs, timeoutMs);
            }
            return OpenAiClientFactory.create(config.baseUrl(), config.apiKey());
        });
    }

    private void closeClients(CacheState cache) {
        cache.openAiClients.forEach((providerKey, client) -> {
            try {
                client.close();
            } catch (Exception e) {
                log.warn("[AiProviderRegistry] 未能关闭提供商的 OpenAIClient: {}", providerKey, e);
            }
        });
    }

    // ===== 三表查询与快照组装（P1 过渡适配） =====

    private boolean isPropertiesFallbackMode() {
        return providerConfigRepository == null || modelRepository == null;
    }

    private Long resolveCurrentUserId() {
        return currentUserContext != null
                ? currentUserContext.currentUserId()
                : CurrentUserContext.DEFAULT_LOCAL_USER_ID;
    }

    /**
     * 解析默认 CHAT 模型：优先当前用户 DEFAULT 偏好，未命中或已禁用时降级到 SYSTEM 全局默认。
     */
    private ProviderSnapshot loadDefaultChatOrThrow() {
        Long userId = resolveCurrentUserId();
        if (preferenceRepository != null) {
            Optional<ProviderSnapshot> preferred = preferenceRepository
                    .findByUserIdAndModelTypeAndScene(userId, AiModelType.CHAT, UserAiPreference.DEFAULT_SCENE)
                    .flatMap(pref -> resolveEnabledPreference(userId, pref));
            if (preferred.isPresent()) {
                return preferred.get();
            }
        }

        AiModel defaultModel = modelRepository.findActiveSystemDefaultModel(AiModelType.CHAT)
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.AI_MODEL_NOT_CONFIGURED, "未配置默认对话 AI 模型，请先在后台配置"));
        AiProviderConfig provider = providerConfigRepository.findById(defaultModel.getProviderId())
                .filter(AiProviderConfig::isEnabled)
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.AI_MODEL_NOT_CONFIGURED, "默认对话模型所属供应商不存在或已禁用"));
        return toSnapshot(provider, defaultModel);
    }

    private Optional<ProviderSnapshot> resolveEnabledPreference(Long userId, UserAiPreference pref) {
        Optional<AiModel> modelOpt = modelRepository.findById(pref.getModelId())
                .filter(AiModel::isEnabled)
                .filter(m -> m.getModelType() == pref.getModelType())
                .filter(m -> isVisibleToUser(m.getScope(), m.getOwnerUserId(), userId));
        if (modelOpt.isEmpty()) {
            return Optional.empty();
        }
        AiModel model = modelOpt.get();
        return providerConfigRepository.findById(model.getProviderId())
                .filter(AiProviderConfig::isEnabled)
                .filter(p -> isVisibleToUser(p.getScope(), p.getOwnerUserId(), userId))
                .map(provider -> toSnapshot(provider, model));
    }

    /**
     * 按旧接口传入的 providerCode 解析该供应商下的 CHAT 模型（优先本人 USER，其次 SYSTEM）。
     */
    private ProviderSnapshot loadChatByProviderCodeOrThrow(String providerCode) {
        Long userId = resolveCurrentUserId();
        AiProviderConfig provider = findEnabledProviderByCode(userId, providerCode)
                .orElseThrow(() -> new IllegalArgumentException("未知 AI 供应商: " + providerCode));

        AiModel model = modelRepository.findByProviderIdAndEnabledTrueOrderByPriorityAscIdAsc(provider.getId())
                .stream()
                .filter(m -> m.getModelType() == AiModelType.CHAT)
                .min(Comparator.comparing((AiModel m) -> !m.isDefaultModel()))
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.AI_MODEL_NOT_CONFIGURED,
                        "Provider '" + providerCode + "' 未配置可用的对话模型"));
        return toSnapshot(provider, model);
    }

    /**
     * 解析 SYSTEM 全局默认 EMBEDDING 模型。
     */
    private ProviderSnapshot loadDefaultEmbeddingOrThrow() {
        AiModel defaultEmbed = modelRepository.findActiveSystemDefaultModel(AiModelType.EMBEDDING)
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.AI_MODEL_NOT_CONFIGURED, "未配置默认 Embedding AI 模型，请先在后台配置"));
        AiProviderConfig provider = providerConfigRepository.findById(defaultEmbed.getProviderId())
                .filter(AiProviderConfig::isEnabled)
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.AI_MODEL_NOT_CONFIGURED, "默认 Embedding 模型所属供应商不存在或已禁用"));
        return toSnapshot(provider, defaultEmbed);
    }

    /**
     * 按 providerCode 解析 SYSTEM 作用域下该供应商的 EMBEDDING 模型。
     */
    private ProviderSnapshot loadEmbeddingByProviderCodeOrThrow(String providerCode) {
        AiProviderConfig provider = providerConfigRepository
                .findByScopeAndOwnerKeyAndProviderCode(
                        AiScope.SYSTEM, CurrentUserContext.SYSTEM_OWNER_KEY, providerCode)
                .filter(AiProviderConfig::isEnabled)
                .orElseThrow(() -> new IllegalArgumentException("未知 AI 供应商: " + providerCode));

        AiModel embedModel = modelRepository.findByProviderIdAndEnabledTrueOrderByPriorityAscIdAsc(provider.getId())
                .stream()
                .filter(m -> m.getModelType() == AiModelType.EMBEDDING)
                .min(Comparator.comparing((AiModel m) -> !m.isDefaultModel()))
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.PROVIDER_CONFIG_READ_FAILED,
                        "Provider '" + providerCode + "' 未配置可用的 Embedding 模型，无法执行知识库向量化"));
        return toSnapshot(provider, embedModel);
    }

    private Optional<AiProviderConfig> findEnabledProviderByCode(Long userId, String providerCode) {
        return providerConfigRepository.findEnabledVisibleForUser(userId).stream()
                .filter(p -> providerCode.equals(p.getProviderCode()))
                // 若同时存在同名 USER 与 SYSTEM 供应商，优先命中本人 USER 配置
                .min(Comparator.comparing(p -> p.getScope() == AiScope.USER ? 0 : 1));
    }

    private boolean isVisibleToUser(AiScope scope, Long ownerUserId, Long userId) {
        return scope == AiScope.SYSTEM || (scope == AiScope.USER && Objects.equals(ownerUserId, userId));
    }

    private ProviderSnapshot toSnapshot(AiProviderConfig provider, AiModel model) {
        String ciphertext = provider.getApiKeyEncrypted();
        String apiKey = StringUtils.hasText(ciphertext) ? cryptoService.decrypt(ciphertext) : null;
        Map<String, Object> params = model.getDefaultParams();
        boolean isEmbedding = model.getModelType() == AiModelType.EMBEDDING;

        return new ProviderSnapshot(
                "p:" + provider.getId(),
                "m:" + model.getId(),
                provider.getProviderCode(),
                provider.getBaseUrl(),
                apiKey,
                isEmbedding ? null : model.getModelName(),
                isEmbedding ? model.getModelName() : null,
                isEmbedding ? extractInteger(params, "dimensions") : null,
                isEmbedding,
                isEmbedding ? null : extractDouble(params, "temperature"),
                provider.getTimeoutMs()
        );
    }

    // ===== 纯配置回落模式（供单元测试与无 DB 集成测试） =====

    private String resolveDefaultChatProviderIdFromProperties(CacheState cache) {
        String cached = cache.defaultChatProviderId;
        if (StringUtils.hasText(cached)) {
            return cached;
        }
        String resolved = properties.getDefaultProvider();
        if (!StringUtils.hasText(resolved)) {
            throw new BusinessException(ErrorCode.PROVIDER_CONFIG_READ_FAILED, "未配置默认对话 AI Provider");
        }
        String trimmed = resolved.trim();
        cache.defaultChatProviderId = trimmed;
        return trimmed;
    }

    private String resolveDefaultEmbeddingProviderIdFromProperties(CacheState cache) {
        String cached = cache.defaultEmbeddingProviderId;
        if (StringUtils.hasText(cached)) {
            return cached;
        }
        String resolved = StringUtils.hasText(properties.getDefaultEmbeddingProvider())
                ? properties.getDefaultEmbeddingProvider()
                : properties.getDefaultProvider();
        if (!StringUtils.hasText(resolved)) {
            throw new BusinessException(ErrorCode.PROVIDER_CONFIG_READ_FAILED, "未配置默认 Embedding AI Provider");
        }
        String trimmed = resolved.trim();
        cache.defaultEmbeddingProviderId = trimmed;
        return trimmed;
    }

    private ProviderSnapshot loadProviderFromPropertiesOrThrow(String providerId) {
        AiProviderProperties.Provider config = properties.getProviders().get(providerId);
        if (config == null) {
            log.error("[AiProviderRegistry] 未找到供应商配置：{}", providerId);
            throw new IllegalArgumentException("未知 AI 供应商: " + providerId);
        }
        return new ProviderSnapshot(
                providerId,
                providerId,
                providerId,
                config.getBaseUrl(),
                config.getApiKey(),
                config.getModel(),
                config.getEmbeddingModel(),
                config.getEmbeddingDimensions(),
                config.supportsEmbedding(),
                config.getTemperature(),
                null
        );
    }

    // ===== 参数辅助 =====

    private String requireProviderId(String providerId) {
        if (!StringUtils.hasText(providerId)) {
            throw new IllegalArgumentException("AI providerId 不能为空");
        }
        return providerId.trim();
    }

    private boolean isDefaultAlias(String providerId) {
        return !StringUtils.hasText(providerId) || "default".equalsIgnoreCase(providerId.trim());
    }

    private Integer resolveEmbeddingDimensions(Integer configuredDimensions) {
        if (configuredDimensions != null && configuredDimensions > 0) {
            return configuredDimensions;
        }
        return properties.getEmbeddingDimensions();
    }

    private Double extractDouble(Map<String, Object> params, String key) {
        if (params == null) {
            return null;
        }
        Object raw = params.get(key);
        if (raw instanceof Number n) {
            return n.doubleValue();
        }
        if (raw instanceof String s && StringUtils.hasText(s)) {
            try {
                return Double.parseDouble(s.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private Integer extractInteger(Map<String, Object> params, String key) {
        if (params == null) {
            return null;
        }
        Object raw = params.get(key);
        if (raw instanceof Number n) {
            return n.intValue();
        }
        if (raw instanceof String s && StringUtils.hasText(s)) {
            try {
                return Integer.parseInt(s.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    @FunctionalInterface
    private interface SnapshotSupplier {
        ProviderSnapshot get();
    }

    private record ProviderSnapshot(
            String providerCacheKey,
            String modelCacheKey,
            String providerCode,
            String baseUrl,
            String apiKey,
            String model,
            String embeddingModel,
            Integer embeddingDimensions,
            boolean supportsEmbedding,
            Double temperature,
            Integer timeoutMs) {
    }

    private static final class CacheState {
        final Map<String, ChatClient> clients = new ConcurrentHashMap<>();
        final Map<String, OpenAiChatModel> chatModels = new ConcurrentHashMap<>();
        final Map<String, EmbeddingModel> embeddingModels = new ConcurrentHashMap<>();
        final Map<String, OpenAIClient> openAiClients = new ConcurrentHashMap<>();
        volatile String defaultChatProviderId;
        volatile String defaultEmbeddingProviderId;
    }
}
