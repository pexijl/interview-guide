package com.manbo.infrastructure.ai.runtime;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.infrastructure.ai.model.AiModelType;
import com.manbo.infrastructure.ai.model.AiScope;
import com.manbo.infrastructure.ai.model.ProtocolEndpointConfig;
import com.manbo.infrastructure.ai.protocol.AiProtocolAdapter;
import com.manbo.infrastructure.ai.protocol.AiProtocolRegistry;
import com.manbo.infrastructure.crypto.AesGcmCryptoService;
import com.manbo.modules.aiprovider.model.*;
import com.manbo.modules.aiprovider.repository.AiModelRepository;
import com.manbo.modules.aiprovider.repository.AiProviderConfigRepository;
import com.manbo.modules.aiprovider.repository.UserAiPreferenceRepository;
import com.manbo.modules.aiprovider.service.CurrentUserContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.*;

/**
 * AI 运行时纯配置解析器（零 HTTP/SDK 副作用，便于纯单元测试）。
 *
 * <p>同时服务于两类场景，确保线上推理与后台探活的协议、URL、Header 与解密逻辑 100% 一致：
 * <ol>
 *   <li>数据面 {@link #resolve(AiRouteRequest)}：四级优先级路由 + 防 IDOR 校验 + 禁用自动降级；</li>
 *   <li>控制面 {@link #resolveForProbe(AiProviderConfig, AiModel)}：对指定供应商/模型组装探活快照（允许探测尚未启用的草稿配置）。</li>
 * </ol>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AiConfigResolver {

    private static final int DEFAULT_TIMEOUT_MS = 30_000;
    private static final int DEFAULT_MAX_RETRIES = 2;

    private final AiProviderConfigRepository providerConfigRepository;
    private final AiModelRepository modelRepository;
    private final UserAiPreferenceRepository preferenceRepository;
    private final AesGcmCryptoService cryptoService;
    private final AiProtocolRegistry protocolRegistry;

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

        // 第 1 级：显式指定 modelId（如会话级切模型、知识库固化 embedding_model_id）
        if (request.modelId() != null) {
            return resolveExplicitModel(request.userId(), request.modelType(), request.modelId());
        }

        // 过渡兼容：旧业务按 providerCode 字符串路由（如 "aliyun" / "deepseek"）
        if (request.providerCode() != null) {
            return resolveByProviderCode(request.userId(), request.modelType(), request.providerCode());
        }

        // EMBEDDING 仅由 SYSTEM 维护，不走用户偏好表，直达第 4 级
        if (request.modelType() != AiModelType.EMBEDDING) {
            // 第 2 级：用户场景偏好 (userId, modelType, scene)
            Optional<ResolvedAiConfig> scenePref = resolveFromPreference(
                    request.userId(), request.modelType(), request.scene());
            if (scenePref.isPresent()) {
                return scenePref.get();
            }

            // 第 3 级：用户通用默认偏好 (userId, modelType, 'DEFAULT')
            if (!UserAiPreference.DEFAULT_SCENE.equals(request.scene())) {
                Optional<ResolvedAiConfig> defaultPref = resolveFromPreference(
                        request.userId(), request.modelType(), UserAiPreference.DEFAULT_SCENE);
                if (defaultPref.isPresent()) {
                    return defaultPref.get();
                }
            }
        }

        // 第 4 级：SYSTEM 全局兜底默认模型
        return resolveSystemDefault(request.modelType());
    }

    /**
     * 为后台「测试连通性」组装配置快照：复用完全一致的协议回退、Header 合并与 Key 解密逻辑，
     * 但不要求 provider/model 处于 enabled 状态（便于上线前先探测）。
     */
    public ResolvedAiConfig resolveForProbe(AiProviderConfig provider, AiModel model) {
        if (provider == null) {
            throw new BusinessException(ErrorCode.PROVIDER_NOT_FOUND, "供应商配置不能为空");
        }
        if (model == null) {
            throw new BusinessException(ErrorCode.AI_MODEL_NOT_FOUND, "模型配置不能为空");
        }
        if (!Objects.equals(model.getProviderId(), provider.getId())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "模型(" + model.getId() + ") 不属于供应商(" + provider.getId() + ")");
        }
        return assemble(provider, model);
    }

    // ==================== 各级解析实现 ====================

    private ResolvedAiConfig resolveExplicitModel(Long userId, AiModelType expectedType, Long modelId) {
        AiModel model = modelRepository.findById(modelId)
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.AI_MODEL_NOT_FOUND, "AI 模型不存在: " + modelId));

        if (!isVisibleToUser(model.getScope(), model.getOwnerUserId(), userId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权访问该 AI 模型: " + modelId);
        }
        if (model.getModelType() != expectedType) {
            throw new BusinessException(ErrorCode.AI_PROTOCOL_MISMATCH,
                    "模型类型不匹配: 期望 " + expectedType + "，实际为 " + model.getModelType());
        }
        if (!model.isEnabled()) {
            throw new BusinessException(ErrorCode.AI_MODEL_DISABLED,
                    "AI 模型已禁用: " + model.getDisplayName());
        }

        AiProviderConfig provider = loadEnabledProviderOrThrow(model.getProviderId(), userId);
        return assemble(provider, model);
    }

    private ResolvedAiConfig resolveByProviderCode(Long userId, AiModelType modelType, String providerCode) {
        AiProviderConfig provider = findVisibleProviderByCode(userId, providerCode)
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.PROVIDER_NOT_FOUND, "未找到 AI 供应商: " + providerCode));

        if (!provider.isEnabled()) {
            throw new BusinessException(ErrorCode.AI_MODEL_DISABLED,
                    "AI 供应商已禁用: " + provider.getDisplayName());
        }

        List<AiModel> candidates = modelRepository
                .findByProviderIdAndEnabledTrueOrderByPriorityAscIdAsc(provider.getId())
                .stream()
                .filter(m -> m.getModelType() == modelType)
                .toList();

        AiModel selected = candidates.stream()
                .filter(AiModel::isDefaultModel)
                .findFirst()
                .orElseGet(() -> candidates.isEmpty() ? null : candidates.getFirst());

        if (selected == null) {
            throw new BusinessException(ErrorCode.AI_MODEL_NOT_CONFIGURED,
                    "供应商 '" + providerCode + "' 下未配置已启用的 " + modelType + " 模型");
        }
        return assemble(provider, selected);
    }

    private Optional<ResolvedAiConfig> resolveFromPreference(Long userId, AiModelType modelType, String scene) {
        Optional<UserAiPreference> prefOpt = preferenceRepository
                .findByUserIdAndModelTypeAndScene(userId, modelType, scene);
        if (prefOpt.isEmpty()) {
            return Optional.empty();
        }
        UserAiPreference pref = prefOpt.get();

        Optional<AiModel> modelOpt = modelRepository.findById(pref.getModelId());
        if (modelOpt.isEmpty()) {
            log.warn("用户偏好指向的模型已不存在，自动降级: userId={}, type={}, scene={}, modelId={}",
                    userId, modelType, scene, pref.getModelId());
            return Optional.empty();
        }
        AiModel model = modelOpt.get();
        if (!model.isEnabled()
                || model.getModelType() != modelType
                || !isVisibleToUser(model.getScope(), model.getOwnerUserId(), userId)) {
            log.warn("用户偏好指向的模型不可用或已禁用，自动降级: userId={}, type={}, scene={}, modelId={}",
                    userId, modelType, scene, model.getId());
            return Optional.empty();
        }

        Optional<AiProviderConfig> providerOpt = providerConfigRepository.findById(model.getProviderId());
        if (providerOpt.isEmpty()
                || !providerOpt.get().isEnabled()
                || !isVisibleToUser(providerOpt.get().getScope(), providerOpt.get().getOwnerUserId(), userId)) {
            log.warn("用户偏好指向的供应商不可用或已禁用，自动降级: userId={}, type={}, scene={}, providerId={}",
                    userId, modelType, scene, model.getProviderId());
            return Optional.empty();
        }

        return Optional.of(assemble(providerOpt.get(), model));
    }

    private ResolvedAiConfig resolveSystemDefault(AiModelType modelType) {
        AiModel defaultModel = modelRepository.findActiveSystemDefaultModel(modelType)
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.AI_MODEL_NOT_CONFIGURED,
                        "系统尚未配置默认 " + modelType + " 模型，请先前往后台添加并设为默认"));

        AiProviderConfig provider = providerConfigRepository.findById(defaultModel.getProviderId())
                .filter(AiProviderConfig::isEnabled)
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.AI_MODEL_NOT_CONFIGURED,
                        "系统默认 " + modelType + " 模型所属供应商不可用"));

        return assemble(provider, defaultModel);
    }

    // ==================== 合并、解密与不可变快照拼装 ====================

    private ResolvedAiConfig assemble(AiProviderConfig provider, AiModel model) {
        String rawProtocol = StringUtils.hasText(model.getApiProtocol())
                ? model.getApiProtocol()
                : provider.getDefaultProtocol();
        if (!StringUtils.hasText(rawProtocol)) {
            throw new BusinessException(ErrorCode.AI_PROTOCOL_MISMATCH,
                    "模型与供应商均未配置有效协议: providerId=" + provider.getId() + ", modelId=" + model.getId());
        }
        String effectiveProtocol = rawProtocol.trim().toUpperCase(Locale.ROOT);

        AiProtocolAdapter adapter = protocolRegistry.getRequired(effectiveProtocol);
        if (!adapter.descriptor().supportedModelTypes().contains(model.getModelType())) {
            throw new BusinessException(ErrorCode.AI_PROTOCOL_MISMATCH,
                    "协议 '" + effectiveProtocol + "' 不支持模型类型 " + model.getModelType());
        }

        // 1. 合并请求头：provider.extraHeaders ∪ protocol_configs[effectiveProtocol].headers（协议级覆盖全局级）
        Map<String, String> mergedHeaders = new LinkedHashMap<>();
        putNonNullStrings(mergedHeaders, provider.getExtraHeaders());

        ProtocolEndpointConfig endpointConfig =
                findProtocolEndpointConfig(provider.getProtocolConfigs(), effectiveProtocol);
        String endpointPath = adapter.descriptor().defaultEndpointPath();
        if (endpointConfig != null) {
            if (StringUtils.hasText(endpointConfig.getEndpointPath())) {
                endpointPath = endpointConfig.getEndpointPath().trim();
            }
            putNonNullStrings(mergedHeaders, endpointConfig.getHeaders());
        }

        // 2. 过滤 null 键值，避免 ResolvedAiConfig 内部 Map.copyOf 抛出 NPE
        Map<String, Object> mergedParams = copyNonNullMap(model.getDefaultParams());
        Map<String, Object> extraConfig = copyNonNullMap(provider.getExtraConfig());

        // 3. 运行时按需解密 API Key
        String decryptedApiKey = StringUtils.hasText(provider.getApiKeyEncrypted())
                ? cryptoService.decrypt(provider.getApiKeyEncrypted())
                : null;

        // 4. 拼装版本缓存锚点：provider 与 model 任一配置变更均会触发新版本
        String configVersion = "p" + safeVersion(provider.getVersion())
                + ":m" + safeVersion(model.getVersion());

        int timeoutMs = provider.getTimeoutMs() != null && provider.getTimeoutMs() > 0
                ? provider.getTimeoutMs()
                : DEFAULT_TIMEOUT_MS;
        int maxRetries = provider.getMaxRetries() != null && provider.getMaxRetries() >= 0
                ? provider.getMaxRetries()
                : DEFAULT_MAX_RETRIES;

        return ResolvedAiConfig.builder()
                .modelId(model.getId())
                .providerId(provider.getId())
                .scope(provider.getScope())
                .vendorType(provider.getVendorType())
                .effectiveProtocol(effectiveProtocol)
                .baseUrl(provider.getBaseUrl())
                .endpointPath(endpointPath)
                .modelName(model.getModelName())
                .modelType(model.getModelType())
                .decryptedApiKey(decryptedApiKey)
                .mergedHeaders(mergedHeaders)
                .mergedParams(mergedParams)
                .extraConfig(extraConfig)
                .timeoutMs(timeoutMs)
                .maxRetries(maxRetries)
                .configVersion(configVersion)
                .build();
    }

    private AiProviderConfig loadEnabledProviderOrThrow(Long providerId, Long userId) {
        AiProviderConfig provider = providerConfigRepository.findById(providerId)
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.PROVIDER_NOT_FOUND, "AI 供应商不存在: " + providerId));
        if (!isVisibleToUser(provider.getScope(), provider.getOwnerUserId(), userId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权访问该 AI 供应商: " + providerId);
        }
        if (!provider.isEnabled()) {
            throw new BusinessException(ErrorCode.AI_MODEL_DISABLED,
                    "AI 供应商已禁用: " + provider.getDisplayName());
        }
        return provider;
    }

    private Optional<AiProviderConfig> findVisibleProviderByCode(Long userId, String providerCode) {
        if (userId != null && userId > CurrentUserContext.SYSTEM_OWNER_KEY) {
            Optional<AiProviderConfig> userProvider = providerConfigRepository
                    .findByScopeAndOwnerKeyAndProviderCode(AiScope.USER, userId, providerCode);
            if (userProvider.isPresent()) {
                return userProvider;
            }
        }
        return providerConfigRepository.findByScopeAndOwnerKeyAndProviderCode(
                AiScope.SYSTEM, CurrentUserContext.SYSTEM_OWNER_KEY, providerCode);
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
