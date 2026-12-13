package com.manbo.infrastructure.ai.runtime;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.infrastructure.ai.model.AiModelType;
import com.manbo.infrastructure.ai.model.AiScope;
import com.manbo.infrastructure.ai.model.ProtocolEndpointConfig;
import com.manbo.infrastructure.ai.port.*;
import com.manbo.infrastructure.ai.protocol.AiProtocolAdapter;
import com.manbo.infrastructure.ai.protocol.AiProtocolRegistry;
import com.manbo.infrastructure.crypto.AesGcmCryptoService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.*;

/**
 * AI 运行时纯配置解析器（零 HTTP/SDK 副作用，便于纯单元测试）。
 *
 * <p>同时服务于两类场景，确保线上推理与后台探活的协议、URL、Header 与解密逻辑 100% 一致：
 * <ol>
 *   <li>数据面 {@link #resolve(AiRouteRequest)}：四级优先级路由 + 防 IDOR 校验 + 禁用自动降级；</li>
 *   <li>控制面 {@link #resolveForProbe(AiProviderSnapshot, AiModelSnapshot)}：对指定供应商/模型组装探活快照（允许探测尚未启用的草稿配置）。</li>
 * </ol>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AiConfigResolver {

    private static final int DEFAULT_TIMEOUT_MS = 90_000;
    private static final int DEFAULT_MAX_RETRIES = 1;

    private final AiModelConfigStore aiModelConfigStore;
    private final AesGcmCryptoService cryptoService;
    private final AiProtocolRegistry protocolRegistry;
    private final Cache<AiRouteRequest, ResolvedAiConfig> resolveCache = Caffeine.newBuilder()
            .maximumSize(512)
            .expireAfterWrite(Duration.ofSeconds(30))
            .build();

    /**
     * 按四级优先级解析运行时 AI 配置快照：
     * <ol>
     *   <li>显式 {@code modelId}（强校验可见性与双启用，不降级）</li>
     *   <li>兼容显式 {@code providerCode}（强校验可见性与双启用，不降级）</li>
     *   <li>{@code user_ai_preferences(userId, modelType, scene)}（禁用/失效自动降级）</li>
     *   <li>{@code user_ai_preferences(userId, modelType, 'DEFAULT')}（禁用/失效自动降级）</li>
     *   <li>{@code SYSTEM} 全局默认模型</li>
     * </ol>
     */
    public ResolvedAiConfig resolve(AiRouteRequest request) {
        if (request == null || request.modelType() == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "AI 路由请求与 modelType 不能为空");
        }
        return resolveCache.get(request, this::resolveUncached);
    }

    public void invalidateAll() {
        resolveCache.invalidateAll();
    }

    public void invalidateByUser(Long userId) {
        if (userId == null) {
            return;
        }
        resolveCache.asMap().keySet().removeIf(req -> Objects.equals(req.userId(), userId));
    }

    private ResolvedAiConfig resolveUncached(AiRouteRequest request) {
        // 第 1 级：显式指定 modelId（如会话级切模型、知识库固化 embedding_model_id、汇总专用模型）
        if (request.modelId() != null) {
            return resolveExplicitModel(request.userId(), request.modelType(), request.modelId());
        }

        boolean hasExplicitScene = request.modelType() != AiModelType.EMBEDDING
                && StringUtils.hasText(request.scene())
                && !AiUserContext.DEFAULT_SCENE.equals(request.scene());

        // 第 2 级：显式业务场景偏好 (userId, modelType, scene) 优先于旧 providerCode，支持按场景分级路由
        if (hasExplicitScene) {
            Optional<ResolvedAiConfig> scenePref = resolveFromPreference(
                    request.userId(), request.modelType(), request.scene());
            if (scenePref.isPresent()) {
                return scenePref.get();
            }
        }

        // 第 3 级：过渡兼容，按会话 providerCode 路由（如 "aliyun" / "deepseek"）
        if (request.providerCode() != null) {
            return resolveByProviderCode(request.userId(), request.modelType(), request.providerCode());
        }

        // 第 4 级：用户通用默认偏好 (userId, modelType, 'DEFAULT')
        if (request.modelType() != AiModelType.EMBEDDING) {
            Optional<ResolvedAiConfig> defaultPref = resolveFromPreference(
                    request.userId(), request.modelType(), AiUserContext.DEFAULT_SCENE);
            if (defaultPref.isPresent()) {
                return defaultPref.get();
            }
        }

        // 第 5 级：SYSTEM 全局兜底默认模型
        return resolveSystemDefault(request.modelType());
    }

    /**
     * 为后台「测试连通性」组装配置快照：复用完全一致的协议回退、Header 合并与 Key 解密逻辑，
     * 但不要求 provider/model 处于 enabled 状态（便于上线前先探测）。
     */
    public ResolvedAiConfig resolveForProbe(AiProviderSnapshot provider, AiModelSnapshot model) {
        if (provider == null) {
            throw new BusinessException(ErrorCode.PROVIDER_NOT_FOUND, "供应商配置不能为空");
        }
        if (model == null) {
            throw new BusinessException(ErrorCode.AI_MODEL_NOT_FOUND, "模型配置不能为空");
        }
        if (!Objects.equals(model.providerId(), provider.id())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "模型(" + model.id() + ") 不属于供应商(" + provider.id() + ")");
        }
        return assemble(provider, model);
    }

    // ==================== 各级解析实现 ====================

    private ResolvedAiConfig resolveExplicitModel(Long userId, AiModelType expectedType, Long modelId) {
        AiModelSnapshot model = aiModelConfigStore.findModelById(modelId)
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.AI_MODEL_NOT_FOUND, "AI 模型不存在: " + modelId));

        if (!isVisibleToUser(model.scope(), model.ownerUserId(), userId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权访问该 AI 模型: " + modelId);
        }
        if (model.modelType() != expectedType) {
            throw new BusinessException(ErrorCode.AI_PROTOCOL_MISMATCH,
                    "模型类型不匹配: 期望 " + expectedType + "，实际为 " + model.modelType());
        }
        if (!model.enabled()) {
            throw new BusinessException(ErrorCode.AI_MODEL_DISABLED,
                    "AI 模型已禁用: " + model.displayName());
        }

        AiProviderSnapshot provider = loadEnabledProviderOrThrow(model.providerId(), userId);
        return assemble(provider, model);
    }

    private ResolvedAiConfig resolveByProviderCode(Long userId, AiModelType modelType, String providerCode) {
        AiProviderSnapshot provider = findVisibleProviderByCode(userId, providerCode)
                .orElseThrow(() -> new BusinessException(ErrorCode.PROVIDER_NOT_FOUND, "未找到 AI 供应商: " + providerCode));

        if (!provider.enabled()) {
            throw new BusinessException(ErrorCode.AI_MODEL_DISABLED, "AI 供应商已禁用: " + provider.displayName());
        }

        List<AiModelSnapshot> candidates = aiModelConfigStore
                .findEnabledModelsByProviderId(provider.id())
                .stream()
                .filter(m -> m.modelType() == modelType)
                .toList();

        AiModelSnapshot selected = candidates.stream()
                .filter(AiModelSnapshot::defaultModel)
                .findFirst()
                .orElseGet(() -> candidates.isEmpty() ? null : candidates.getFirst());

        if (selected == null) {
            throw new BusinessException(ErrorCode.AI_MODEL_NOT_CONFIGURED,
                    "供应商 '" + providerCode + "' 下未配置已启用的 " + modelType + " 模型");
        }
        return assemble(provider, selected);
    }

    private Optional<ResolvedAiConfig> resolveFromPreference(Long userId, AiModelType modelType, String scene) {
        Optional<UserAiPreferenceSnapshot> prefOpt = aiModelConfigStore.findUserPreference(userId, modelType, scene);
        if (prefOpt.isEmpty()) {
            return Optional.empty();
        }
        UserAiPreferenceSnapshot pref = prefOpt.get();

        Optional<AiModelSnapshot> modelOpt = aiModelConfigStore.findModelById(pref.modelId());
        if (modelOpt.isEmpty()) {
            log.warn("用户偏好指向的模型已不存在，自动降级: userId={}, type={}, scene={}, modelId={}", userId, modelType, scene, pref.modelId());
            return Optional.empty();
        }
        AiModelSnapshot model = modelOpt.get();
        if (!model.enabled() || model.modelType() != modelType || !isVisibleToUser(model.scope(), model.ownerUserId(), userId)) {
            log.warn("用户偏好指向的模型不可用或已禁用，自动降级: userId={}, type={}, scene={}, modelId={}", userId, modelType, scene, model.id());
            return Optional.empty();
        }

        Optional<AiProviderSnapshot> providerOpt = aiModelConfigStore.findProviderById(model.providerId());
        if (providerOpt.isEmpty() || !providerOpt.get().enabled() || !isVisibleToUser(providerOpt.get().scope(), providerOpt.get().ownerUserId(), userId)) {
            log.warn("用户偏好指向的供应商不可用或已禁用，自动降级: userId={}, type={}, scene={}, providerId={}", userId, modelType, scene, model.providerId());
            return Optional.empty();
        }

        return Optional.of(assemble(providerOpt.get(), model));
    }

    private ResolvedAiConfig resolveSystemDefault(AiModelType modelType) {
        AiModelSnapshot defaultModel = aiModelConfigStore.findActiveSystemDefaultModel(modelType)
                .orElseThrow(() -> new BusinessException(ErrorCode.AI_MODEL_NOT_CONFIGURED, "系统尚未配置默认 " + modelType + " 模型，请先前往后台添加并设为默认"));

        AiProviderSnapshot provider = aiModelConfigStore.findProviderById(defaultModel.providerId())
                .filter(AiProviderSnapshot::enabled)
                .orElseThrow(() -> new BusinessException(ErrorCode.AI_MODEL_NOT_CONFIGURED, "系统默认 " + modelType + " 模型所属供应商不可用"));

        return assemble(provider, defaultModel);
    }

    // ==================== 合并、解密与不可变快照拼装 ====================

    private ResolvedAiConfig assemble(AiProviderSnapshot provider, AiModelSnapshot model) {
        String rawProtocol = StringUtils.hasText(model.apiProtocol()) ? model.apiProtocol() : provider.defaultProtocol();
        if (!StringUtils.hasText(rawProtocol)) {
            throw new BusinessException(ErrorCode.AI_PROTOCOL_MISMATCH, "模型与供应商均未配置有效协议: providerId=" + provider.id() + ", modelId=" + model.id());
        }
        String effectiveProtocol = rawProtocol.trim().toUpperCase(Locale.ROOT);

        AiProtocolAdapter adapter = protocolRegistry.getRequired(effectiveProtocol);
        if (!adapter.descriptor().supportedModelTypes().contains(model.modelType())) {
            throw new BusinessException(ErrorCode.AI_PROTOCOL_MISMATCH, "协议 '" + effectiveProtocol + "' 不支持模型类型 " + model.modelType());
        }

        // 1. 合并请求头：provider.extraHeaders ∪ protocol_configs[effectiveProtocol].headers（协议级覆盖全局级）
        Map<String, String> mergedHeaders = new LinkedHashMap<>();
        putNonNullStrings(mergedHeaders, provider.extraHeaders());

        ProtocolEndpointConfig endpointConfig =
                findProtocolEndpointConfig(provider.protocolConfigs(), effectiveProtocol);
        String endpointPath = adapter.descriptor().defaultEndpointPath();
        if (endpointConfig != null) {
            if (StringUtils.hasText(endpointConfig.getEndpointPath())) {
                endpointPath = endpointConfig.getEndpointPath().trim();
            }
            putNonNullStrings(mergedHeaders, endpointConfig.getHeaders());
        }

        // 2. 过滤 null 键值，避免 ResolvedAiConfig 内部 Map.copyOf 抛出 NPE
        Map<String, Object> mergedParams = copyNonNullMap(model.defaultParams());
        Map<String, Object> extraConfig = copyNonNullMap(provider.extraConfig());

        // 3. 运行时按需解密 API Key
        String decryptedApiKey = StringUtils.hasText(provider.apiKeyEncrypted())
                ? cryptoService.decrypt(provider.apiKeyEncrypted())
                : null;

        // 4. 拼装版本缓存锚点：provider 与 model 任一配置变更均会触发新版本
        String configVersion = "p" + safeVersion(provider.version())
                + ":m" + safeVersion(model.version());

        int timeoutMs = provider.timeoutMs() != null && provider.timeoutMs() > 0
                ? provider.timeoutMs()
                : DEFAULT_TIMEOUT_MS;
        int maxRetries = provider.maxRetries() != null && provider.maxRetries() >= 0
                ? provider.maxRetries()
                : DEFAULT_MAX_RETRIES;

        return ResolvedAiConfig.builder()
                .modelId(model.id())
                .providerId(provider.id())
                .scope(provider.scope())
                .vendorType(provider.vendorType())
                .effectiveProtocol(effectiveProtocol)
                .baseUrl(provider.baseUrl())
                .endpointPath(endpointPath)
                .modelName(model.modelName())
                .modelType(model.modelType())
                .decryptedApiKey(decryptedApiKey)
                .mergedHeaders(mergedHeaders)
                .mergedParams(mergedParams)
                .extraConfig(extraConfig)
                .timeoutMs(timeoutMs)
                .maxRetries(maxRetries)
                .configVersion(configVersion)
                .build();
    }

    private AiProviderSnapshot loadEnabledProviderOrThrow(Long providerId, Long userId) {
        AiProviderSnapshot provider = aiModelConfigStore.findProviderById(providerId)
                .orElseThrow(() -> new BusinessException(ErrorCode.PROVIDER_NOT_FOUND, "AI 供应商不存在: " + providerId));
        if (!isVisibleToUser(provider.scope(), provider.ownerUserId(), userId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权访问该 AI 供应商: " + providerId);
        }
        if (!provider.enabled()) {
            throw new BusinessException(ErrorCode.AI_MODEL_DISABLED, "AI 供应商已禁用: " + provider.displayName());
        }
        return provider;
    }

    private Optional<AiProviderSnapshot> findVisibleProviderByCode(Long userId, String providerCode) {
        if (userId != null && userId > AiUserContext.SYSTEM_OWNER_KEY) {
            Optional<AiProviderSnapshot> userProvider = aiModelConfigStore.findProviderByScopeAndOwnerKeyAndCode(AiScope.USER, userId, providerCode);
            if (userProvider.isPresent()) {
                return userProvider;
            }
        }
        return aiModelConfigStore.findProviderByScopeAndOwnerKeyAndCode(AiScope.SYSTEM, AiUserContext.SYSTEM_OWNER_KEY, providerCode);
    }

    private boolean isVisibleToUser(AiScope scope, Long ownerUserId, Long currentUserId) {
        return scope == AiScope.SYSTEM
                || (scope == AiScope.USER && Objects.equals(ownerUserId, currentUserId));
    }

    private ProtocolEndpointConfig findProtocolEndpointConfig(
            Map<String, ProtocolEndpointConfig> protocolConfigs,
            String effectiveProtocol) {
        if (protocolConfigs == null || protocolConfigs.isEmpty()) {
            return null;
        }
        ProtocolEndpointConfig exact = protocolConfigs.get(effectiveProtocol);
        if (exact != null) {
            return exact;
        }
        for (Map.Entry<String, ProtocolEndpointConfig> entry : protocolConfigs.entrySet()) {
            if (entry.getKey() != null && entry.getKey().trim().equalsIgnoreCase(effectiveProtocol)) {
                return entry.getValue();
            }
        }
        return null;
    }

    private void putNonNullStrings(Map<String, String> target, Map<String, String> source) {
        if (source == null || source.isEmpty()) {
            return;
        }
        source.forEach((k, v) -> {
            if (StringUtils.hasText(k) && v != null) {
                target.put(k.trim(), v);
            }
        });
    }

    private Map<String, Object> copyNonNullMap(Map<String, Object> source) {
        if (source == null || source.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> result = new LinkedHashMap<>();
        source.forEach((k, v) -> {
            if (StringUtils.hasText(k) && v != null) {
                result.put(k.trim(), v);
            }
        });
        return result;
    }

    private long safeVersion(Long version) {
        return version == null ? 0L : version;
    }
}
