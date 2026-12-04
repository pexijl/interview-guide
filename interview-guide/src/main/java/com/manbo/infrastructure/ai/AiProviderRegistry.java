package com.manbo.infrastructure.ai;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.infrastructure.config.AiProviderProperties;
import com.manbo.infrastructure.crypto.AesGcmCryptoService;
import com.manbo.modules.aiprovider.model.AiGlobalSetting;
import com.manbo.modules.aiprovider.model.AiProvider;
import com.manbo.modules.aiprovider.repository.AiGlobalSettingRepository;
import com.manbo.modules.aiprovider.repository.AiProviderRepository;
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

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

/**
 * AI 供应商注册管理
 */
@Slf4j
@Component
public class AiProviderRegistry {

    private final AiProviderProperties properties;
    private final AtomicReference<CacheState> cacheRef = new AtomicReference<>(new CacheState());
    private final AiProviderRepository providerRepository;
    private final AiGlobalSettingRepository globalSettingRepository;
    private final AesGcmCryptoService cryptoService;
    private final ToolCallingManager toolCallingManager;
    private final ObservationRegistry observationRegistry;
    private final ToolCallback interviewSkillsToolCallback;

    @Autowired
    public AiProviderRegistry(
            AiProviderProperties properties,
            AiProviderRepository providerRepository,
            AiGlobalSettingRepository globalSettingRepository,
            AesGcmCryptoService cryptoService,
            ToolCallingManager toolCallingManager,
            @Nullable ObservationRegistry observationRegistry,
            @Qualifier("interviewSkillsToolCallback") ToolCallback interviewSkillsToolCallback
    ) {
        this.properties = properties;
        this.providerRepository = providerRepository;
        this.globalSettingRepository = globalSettingRepository;
        this.cryptoService = cryptoService;
        this.toolCallingManager = toolCallingManager;
        this.observationRegistry = observationRegistry;
        this.interviewSkillsToolCallback = interviewSkillsToolCallback;
    }

    public AiProviderRegistry(
            AiProviderProperties properties,
            ToolCallingManager toolCallingManager,
            @Nullable ObservationRegistry observationRegistry,
            @Qualifier("interviewSkillsToolCallback") ToolCallback interviewSkillsToolCallback
    ) {
        this(
                properties,
                null,
                null,
                null,
                toolCallingManager,
                observationRegistry,
                interviewSkillsToolCallback
        );
    }

    /**
     * 获取指定提供商 ID 的 ChatClient。
     * 如果客户端不在缓存中，则会根据 provider 配置创建。
     *
     * @param providerId The ID of the provider (e.g., "dashscope", "lmstudio")
     * @return ChatClient 实例
     * @throws IllegalArgumentException 如果 providerId 为空或未知
     */
    public ChatClient getChatClient(String providerId) {
        CacheState cache = cacheRef.get();
        return getChatClient(cache, requireProviderId(providerId));
    }

    /**
     * 根据 app.ai.default-provider 获取默认的 ChatClient。.
     *
     * @return 默认的 ChatClient 实例
     */
    public ChatClient getDefaultChatClient() {
        CacheState cache = cacheRef.get();
        return getChatClient(cache, resolveDefaultChatProviderId(cache));
    }

    /**
     * 获取默认 Provider 的 Plain ChatClient，当前用于知识库查询。
     * 与 {@link #getDefaultChatClient()} 的区别在于不注册工具回调、ToolCall 或 Logger Advisor，
     * 仅注册 SafeGuardAdvisor。
     */
    public ChatClient getPlainChatClient() {
        CacheState cache = cacheRef.get();
        String id = resolveDefaultChatProviderId(cache);
        return cache.clients.computeIfAbsent(id + ":plain", key -> createPlainChatClient(cache, id));
    }

    /**
     * 获取指定提供程序的 ChatClient；若该提供程序为 null、blank，或使用了旧版“default”别名，则回退至默认值。
     */
    public ChatClient getChatClientOrDefault(String providerId) {
        CacheState cache = cacheRef.get();
        return getChatClient(cache, resolveProviderId(providerId, cache));
    }

    /**
     * 获取指定 Provider 的 Plain ChatClient，当前用于文字方向题、简历题及知识库面试出题。
     * 不注册工具回调，仅注册 SafeGuardAdvisor，减少工具调用对结构化输出的干扰。
     * 面试评分和简历分析当前仍使用默认类型的 ChatClient；结构化输出不会自动切换为 Plain。
     *
     * @see #getChatClientOrDefault(String)
     * @see #getDefaultChatClient()
     */
    public ChatClient getPlainChatClient(String providerId) {
        CacheState cache = cacheRef.get();
        String id = resolveProviderId(providerId, cache);
        return cache.clients.computeIfAbsent(id + ":plain", key -> createPlainChatClient(cache, id));
    }

    /**
     * 获取语音面试专用 ChatClient：SkillsTool + ToolCallAdvisor（流式）。
     * 不加 Memory Advisor（语音面试手动管理对话历史）。
     */
    public ChatClient getVoiceChatClient(String providerId) {
        CacheState cache = cacheRef.get();
        String id = resolveProviderId(providerId, cache);
        return cache.clients.computeIfAbsent(id + ":voice", key -> createVoiceChatClient(cache, id));
    }

    /**
     * 原子切换缓存并回收旧 OpenAIClient，重新加载所有 provider。
     */
    public void reload() {
        CacheState previous = cacheRef.getAndSet(new CacheState());
        int size = previous.clients.size() + previous.chatModels.size() + previous.embeddingModels.size();
        closeClients(previous);
        log.info("[AiProviderRegistry] Cache cleared ({} entries). Next access will re-create clients.", size);
    }

    @PreDestroy
    public void destroy() {
        closeClients(cacheRef.get());
    }

    public EmbeddingModel getEmbeddingModel(String providerId) {
        CacheState cache = cacheRef.get();
        return getEmbeddingModel(cache, requireProviderId(providerId));
    }

    public EmbeddingModel getDefaultEmbeddingModel() {
        CacheState cache = cacheRef.get();
        return getEmbeddingModel(cache, resolveDefaultEmbeddingProviderId(cache));
    }

    private ChatClient getChatClient(CacheState cache, String providerId) {
        return cache.clients.computeIfAbsent(providerId, id -> {
            log.info("[AiProviderRegistry] Creating new client for provider: {}", id);
            return createChatClient(cache, id);
        });
    }

    private EmbeddingModel getEmbeddingModel(CacheState cache, String providerId) {
        return cache.embeddingModels.computeIfAbsent(providerId, id -> {
            log.info("[AiProviderRegistry] Creating new embedding model for provider: {}", id);
            return createEmbeddingModel(cache, id);
        });
    }

    private ChatClient createChatClient(CacheState cache, String providerId) {
        OpenAiChatModel chatModel = getChatModel(cache, providerId);

        ChatClient.Builder builder = ChatClient.builder(chatModel);
        if (interviewSkillsToolCallback != null) {
            builder.defaultTools(interviewSkillsToolCallback);
        }
        List<Advisor> advisors = AdvisorPolicy.forDefaultClient(toolCallingManager);
        builder.defaultAdvisors(advisors);
        log.info("[AiProviderRegistry] 已为提供方 {} 应用了 {} 个拦截器", providerId, advisors.size());

        return builder.build();
    }

    private ChatClient createPlainChatClient(CacheState cache, String providerId) {
        OpenAiChatModel chatModel = getChatModel(cache, providerId);
        ChatClient.Builder builder = ChatClient.builder(chatModel);
        builder.defaultAdvisors(AdvisorPolicy.forPlainClient());
        log.info("[AiProviderRegistry] 为 {} 创建了不含工具的普通 ChatClient", providerId);
        return builder.build();
    }

    private ChatClient createVoiceChatClient(CacheState cache, String providerId) {
        OpenAiChatModel chatModel = getChatModel(cache, providerId);

        ChatClient.Builder builder = ChatClient.builder(chatModel);
        if (interviewSkillsToolCallback != null) {
            builder.defaultTools(interviewSkillsToolCallback);
        }
        builder.defaultAdvisors(AdvisorPolicy.forVoiceClient(toolCallingManager));
        log.info("[AiProviderRegistry] 为 {} 创建了语音 ChatClient（包含 SkillsTool 和流式 ToolCall）", providerId);
        return builder.build();
    }

    private OpenAiChatModel getChatModel(CacheState cache, String providerId) {
        return cache.chatModels.computeIfAbsent(providerId, id -> {
            log.info("[AiProviderRegistry] 正在为提供程序创建新的 ChatModel：{}", id);
            return buildChatModel(cache, id);
        });
    }

    private OpenAiChatModel buildChatModel(CacheState cache, String providerId) {
        ProviderSnapshot config = loadProviderOrThrow(providerId);
        log.info("[AiProviderRegistry] Building ChatModel - Provider: {}, BaseUrl: {}, Model: {}",
                providerId, config.baseUrl(), config.model());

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

    private EmbeddingModel createEmbeddingModel(CacheState cache, String providerId) {
        ProviderSnapshot config = loadProviderOrThrow(providerId);
        if (!config.supportsEmbedding() || isBlank(config.embeddingModel())) {
            throw new BusinessException(ErrorCode.PROVIDER_CONFIG_READ_FAILED, "Provider '" + providerId + "' 未配置可用的 Embedding 模型，无法执行知识库向量化");
        }

        log.info("[AiProviderRegistry] Building EmbeddingModel - Provider: {}, BaseUrl: {}, Model: {}", providerId, config.baseUrl(), config.embeddingModel());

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

    /**
     * 获取 OpenAIClient 实例，如果缓存中不存在则创建新的实例。
     */
    private OpenAIClient getOpenAiClient(CacheState cache, ProviderSnapshot config) {
        return cache.openAiClients.computeIfAbsent(config.id(), id -> OpenAiClientFactory.create(config.baseUrl(), config.apiKey()));
    }

    private void closeClients(CacheState cache) {
        cache.openAiClients.forEach((providerId, client) -> {
            try {
                client.close();
            } catch (Exception e) {
                log.warn("[AiProviderRegistry] Failed to close OpenAIClient for provider: {}", providerId, e);
            }
        });
    }

    private String requireProviderId(String providerId) {
        if (isBlank(providerId)) {
            throw new IllegalArgumentException("AI providerId 不能为空");
        }
        return providerId.trim();
    }

    private String resolveProviderId(String providerId, CacheState cache) {
        if (isBlank(providerId) || "default".equalsIgnoreCase(providerId.trim())) {
            return resolveDefaultChatProviderId(cache);
        }
        return providerId.trim();
    }

    private String resolveDefaultChatProviderId(CacheState cache) {
        String cached = cache.defaultChatProviderId;
        if (!isBlank(cached)) {
            return cached;
        }
        String resolved = globalSettingRepository == null
                ? properties.getDefaultProvider()
                : globalSettingRepository.findById(AiGlobalSetting.SINGLETON_ID)
                .map(AiGlobalSetting::getDefaultChatProviderId)
                .filter(id -> !isBlank(id))
                .orElse(properties.getDefaultProvider());
        if (isBlank(resolved)) {
            throw new BusinessException(ErrorCode.PROVIDER_CONFIG_READ_FAILED, "未配置默认对话 AI Provider");
        }
        String trimmed = resolved.trim();
        cache.defaultChatProviderId = trimmed;
        return trimmed;
    }

    private String resolveDefaultEmbeddingProviderId(CacheState cache) {
        String cached = cache.defaultEmbeddingProviderId;
        if (!isBlank(cached)) {
            return cached;
        }
        String fallback = !isBlank(properties.getDefaultEmbeddingProvider())
                ? properties.getDefaultEmbeddingProvider()
                : properties.getDefaultProvider();
        String resolved = globalSettingRepository == null
                ? fallback
                : globalSettingRepository.findById(AiGlobalSetting.SINGLETON_ID)
                .map(AiGlobalSetting::getDefaultEmbeddingProviderId)
                .filter(id -> !isBlank(id))
                .orElse(fallback);
        if (isBlank(resolved)) {
            throw new BusinessException(ErrorCode.PROVIDER_CONFIG_READ_FAILED, "未配置默认 Embedding AI Provider");
        }
        String trimmed = resolved.trim();
        cache.defaultEmbeddingProviderId = trimmed;
        return trimmed;
    }

    private ProviderSnapshot loadProviderOrThrow(String providerId) {
        if (providerRepository == null) {
            return loadProviderFromPropertiesOrThrow(providerId);
        }
        AiProvider entity = providerRepository.findById(providerId)
                .filter(AiProvider::isEnabled)
                .orElseThrow(() -> new IllegalArgumentException("未知 AI 供应商: " + providerId));

        String ciphertext = entity.getApiKeyCiphertext();
        String apiKey = StringUtils.hasText(ciphertext) ? null : cryptoService.decrypt(ciphertext);

        return new ProviderSnapshot(
                entity.getId(),
                entity.getBaseUrl(),
                apiKey,
                entity.getModel(),
                entity.getEmbeddingModel(),
                entity.getEmbeddingDimensions(),
                entity.isSupportsEmbedding(),
                entity.getTemperature());
    }

    private ProviderSnapshot loadProviderFromPropertiesOrThrow(String providerId) {
        AiProviderProperties.Provider config = properties.getProviders().get(providerId);
        if (config == null) {
            log.error("[AiProviderRegistry] 未找到供应商配置：{}", providerId);
            throw new IllegalArgumentException("未知 AI 供应商: " + providerId);
        }
        boolean supportsEmbedding = config.supportsEmbedding();
        return new ProviderSnapshot(
                providerId,
                config.getBaseUrl(),
                config.getApiKey(),
                config.getModel(),
                config.getEmbeddingModel(),
                config.getEmbeddingDimensions(),
                supportsEmbedding,
                config.getTemperature());
    }

    @Deprecated
    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private Integer resolveEmbeddingDimensions(Integer configuredDimensions) {
        if (configuredDimensions != null && configuredDimensions > 0) {
            return configuredDimensions;
        }
        return properties.getEmbeddingDimensions();
    }

    /**
     * 供应商配置快照
     *
     * @param id                  供应商 ID
     * @param baseUrl             基础 URL
     * @param apiKey              API 密钥
     * @param model               模型名称
     * @param embeddingModel      嵌入模型名称
     * @param embeddingDimensions 嵌入维度
     * @param supportsEmbedding   是否支持嵌入
     * @param temperature         温度参数
     */
    private record ProviderSnapshot(
            String id,
            String baseUrl,
            String apiKey,
            String model,
            String embeddingModel,
            Integer embeddingDimensions,
            boolean supportsEmbedding,
            Double temperature) {
    }

    /**
     * 缓存状态
     */
    private static final class CacheState {
        final Map<String, ChatClient> clients = new ConcurrentHashMap<>();
        final Map<String, OpenAiChatModel> chatModels = new ConcurrentHashMap<>();
        final Map<String, EmbeddingModel> embeddingModels = new ConcurrentHashMap<>();
        final Map<String, OpenAIClient> openAiClients = new ConcurrentHashMap<>();
        volatile String defaultChatProviderId;
        volatile String defaultEmbeddingProviderId;
    }
}
