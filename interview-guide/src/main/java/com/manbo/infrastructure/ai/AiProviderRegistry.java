package com.manbo.infrastructure.ai;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.infrastructure.ai.protocol.*;
import com.manbo.infrastructure.ai.runtime.*;
import com.manbo.infrastructure.config.AiProviderProperties;
import com.manbo.modules.aiprovider.model.AiModelType;
import com.manbo.modules.aiprovider.model.AiProtocol;
import com.manbo.modules.aiprovider.model.AiScope;
import com.manbo.modules.aiprovider.model.AiVendorType;
import com.manbo.modules.aiprovider.service.CurrentUserContext;
import io.micrometer.observation.ObservationRegistry;
import jakarta.annotation.Nullable;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * AI 供应商注册表（P2 薄过渡壳：统一委托给 {@link AiConfigResolver} + {@link AiClientFactory}）。
 *
 * <p>保持原有 6 个 {@code get*ChatClient} 与 {@code get*EmbeddingModel} 签名不变，
 * 让业务调用方在 P3 迁入 {@code AiGatewayService} 前零改动享受多协议策略路由与版本化缓存。
 */
@Slf4j
@Component
public class AiProviderRegistry {

    private final AiConfigResolver configResolver;
    private final AiClientFactory clientFactory;
    private final CurrentUserContext currentUserContext;

    /**
     * 仅供 4 参单元测试便利构造器使用；Spring 容器运行时为 {@code null}。
     */
    private final AiProviderProperties testProperties;

    @Autowired
    public AiProviderRegistry(
            AiConfigResolver configResolver,
            AiClientFactory clientFactory,
            CurrentUserContext currentUserContext
    ) {
        this.configResolver = Objects.requireNonNull(configResolver, "configResolver must not be null");
        this.clientFactory = Objects.requireNonNull(clientFactory, "clientFactory must not be null");
        this.currentUserContext = Objects.requireNonNull(currentUserContext, "currentUserContext must not be null");
        this.testProperties = null;
    }

    /**
     * 供既有单元测试与无 DB 集成测试使用的 4 参便利构造器（底层同样走 {@link AiClientFactory} 与协议策略）。
     */
    public AiProviderRegistry(
            AiProviderProperties properties,
            ToolCallingManager toolCallingManager,
            @Nullable ObservationRegistry observationRegistry,
            @Nullable ToolCallback interviewSkillsToolCallback
    ) {
        AiProtocolRegistry defaultRegistry = new AiProtocolRegistry(List.of(
                new OpenAiChatCompletionsAdapter(),
                new OpenAiEmbeddingsAdapter(),
                new OllamaChatAdapter(),
                new OllamaEmbedAdapter()
        ));
        this.configResolver = null;
        this.clientFactory = new AiClientFactory(
                defaultRegistry, toolCallingManager, observationRegistry, interviewSkillsToolCallback);
        this.currentUserContext = null;
        this.testProperties = Objects.requireNonNull(properties, "properties must not be null");
    }

    // ==================== ChatClient 过渡入口 ====================

    public ChatClient getChatClient(String providerId) {
        String normalizedId = requireProviderId(providerId);
        return resolveChatClient(normalizedId, ChatProfile.DEFAULT);
    }

    public ChatClient getDefaultChatClient() {
        return resolveChatClient(null, ChatProfile.DEFAULT);
    }

    public ChatClient getPlainChatClient() {
        return resolveChatClient(null, ChatProfile.PLAIN);
    }

    public ChatClient getChatClientOrDefault(String providerId) {
        String target = isDefaultAlias(providerId) ? null : providerId.trim();
        return resolveChatClient(target, ChatProfile.DEFAULT);
    }

    public ChatClient getPlainChatClient(String providerId) {
        String target = isDefaultAlias(providerId) ? null : providerId.trim();
        return resolveChatClient(target, ChatProfile.PLAIN);
    }

    public ChatClient getVoiceChatClient(String providerId) {
        String target = isDefaultAlias(providerId) ? null : providerId.trim();
        return resolveChatClient(target, ChatProfile.VOICE);
    }

    // ==================== EmbeddingModel 过渡入口 ====================

    public EmbeddingModel getEmbeddingModel(String providerId) {
        String normalizedId = requireProviderId(providerId);
        ResolvedAiConfig config = isTestPropertiesMode()
                ? resolveFromTestProperties(normalizedId, AiModelType.EMBEDDING)
                : configResolver.resolve(AiRouteRequest.byProviderCode(
                currentUserId(), AiModelType.EMBEDDING, normalizedId));
        return clientFactory.getEmbeddingModel(config);
    }

    public EmbeddingModel getDefaultEmbeddingModel() {
        ResolvedAiConfig config = isTestPropertiesMode()
                ? resolveFromTestProperties(resolveDefaultEmbeddingIdFromTestProps(), AiModelType.EMBEDDING)
                : configResolver.resolve(AiRouteRequest.embedding(null));
        return clientFactory.getEmbeddingModel(config);
    }

    /**
     * 清空轻量包装缓存（不关闭底层共享 HTTP 连接池，正在进行的流式对话不受影响）。
     */
    public void reload() {
        clientFactory.invalidateAll();
    }

    // ==================== 内部解析与测试模式兼容 ====================

    private ChatClient resolveChatClient(String providerCode, ChatProfile profile) {
        ResolvedAiConfig config;
        if (isTestPropertiesMode()) {
            String targetId = providerCode != null ? providerCode : resolveDefaultChatIdFromTestProps();
            config = resolveFromTestProperties(targetId, AiModelType.CHAT);
        } else {
            AiRouteRequest request = providerCode != null
                    ? AiRouteRequest.byProviderCode(currentUserId(), AiModelType.CHAT, providerCode)
                    : AiRouteRequest.defaultChat(currentUserId());
            config = configResolver.resolve(request);
        }
        return clientFactory.getChatClient(config, profile);
    }

    private boolean isTestPropertiesMode() {
        return configResolver == null;
    }

    private Long currentUserId() {
        return currentUserContext != null
                ? currentUserContext.currentUserId()
                : CurrentUserContext.DEFAULT_LOCAL_USER_ID;
    }

    private String resolveDefaultChatIdFromTestProps() {
        String resolved = testProperties.getDefaultProvider();
        if (!StringUtils.hasText(resolved)) {
            throw new BusinessException(ErrorCode.PROVIDER_CONFIG_READ_FAILED, "未配置默认对话 AI Provider");
        }
        return resolved.trim();
    }

    private String resolveDefaultEmbeddingIdFromTestProps() {
        String resolved = StringUtils.hasText(testProperties.getDefaultEmbeddingProvider())
                ? testProperties.getDefaultEmbeddingProvider()
                : testProperties.getDefaultProvider();
        if (!StringUtils.hasText(resolved)) {
            throw new BusinessException(ErrorCode.PROVIDER_CONFIG_READ_FAILED, "未配置默认 Embedding AI Provider");
        }
        return resolved.trim();
    }

    private ResolvedAiConfig resolveFromTestProperties(String providerId, AiModelType modelType) {
        Map<String, AiProviderProperties.Provider> providers = testProperties.getProviders();
        AiProviderProperties.Provider cfg = providers != null ? providers.get(providerId) : null;
        if (cfg == null) {
            throw new IllegalArgumentException("未知 AI 供应商: " + providerId);
        }

        boolean isEmbedding = modelType == AiModelType.EMBEDDING;
        if (isEmbedding && (!cfg.supportsEmbedding() || !StringUtils.hasText(cfg.getEmbeddingModel()))) {
            throw new BusinessException(
                    ErrorCode.PROVIDER_CONFIG_READ_FAILED,
                    "Provider '" + providerId + "' 未配置可用的 Embedding 模型，无法执行知识库向量化");
        }

        Map<String, Object> params = new LinkedHashMap<>();
        if (isEmbedding) {
            Integer dims = cfg.getEmbeddingDimensions() != null && cfg.getEmbeddingDimensions() > 0
                    ? cfg.getEmbeddingDimensions()
                    : testProperties.getEmbeddingDimensions();
            if (dims != null && dims > 0) {
                params.put("dimensions", dims);
            }
        } else if (cfg.getTemperature() != null) {
            params.put("temperature", cfg.getTemperature());
        }

        // 为纯配置单测分配稳定非空虚拟 modelId，使 Caffeine 缓存与 reload() 行为保持一致
        long syntheticModelId = Math.abs((long) (providerId + ":" + modelType.name()).hashCode()) + 1L;
        return ResolvedAiConfig.builder()
                .modelId(syntheticModelId)
                .providerId(syntheticModelId)
                .scope(AiScope.SYSTEM)
                .vendorType(AiVendorType.OPENAI)
                .effectiveProtocol(isEmbedding
                        ? AiProtocol.OPENAI_EMBEDDINGS.name()
                        : AiProtocol.OPENAI_CHAT_COMPLETIONS.name())
                .baseUrl(cfg.getBaseUrl())
                .endpointPath(isEmbedding ? "/embeddings" : "/chat/completions")
                .modelName(isEmbedding ? cfg.getEmbeddingModel() : cfg.getModel())
                .modelType(modelType)
                .decryptedApiKey(cfg.getApiKey())
                .mergedParams(params)
                .timeoutMs(30_000)
                .maxRetries(2)
                .configVersion("test-v0")
                .build();
    }

    private String requireProviderId(String providerId) {
        if (!StringUtils.hasText(providerId)) {
            throw new IllegalArgumentException("AI providerId 不能为空");
        }
        return providerId.trim();
    }

    private boolean isDefaultAlias(String providerId) {
        return !StringUtils.hasText(providerId) || "default".equalsIgnoreCase(providerId.trim());
    }
}
