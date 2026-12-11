package com.manbo.modules.aiprovider.service;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.infrastructure.ai.model.AiScope;
import com.manbo.infrastructure.ai.model.ProtocolEndpointConfig;
import com.manbo.infrastructure.ai.model.ProviderTestResult;
import com.manbo.infrastructure.ai.model.ProviderTestStatus;
import com.manbo.infrastructure.ai.protocol.AiProtocolRegistry;
import com.manbo.infrastructure.ai.runtime.AiClientFactory;
import com.manbo.infrastructure.ai.runtime.AiConfigResolver;
import com.manbo.infrastructure.ai.runtime.ResolvedAiConfig;
import com.manbo.infrastructure.crypto.AesGcmCryptoService;
import com.manbo.modules.aiprovider.dto.CreateProviderConfigRequest;
import com.manbo.modules.aiprovider.dto.ProviderConfigDTO;
import com.manbo.modules.aiprovider.dto.UpdateProviderConfigRequest;
import com.manbo.modules.aiprovider.model.AiModel;
import com.manbo.modules.aiprovider.model.AiProviderConfig;
import com.manbo.modules.aiprovider.repository.AiModelRepository;
import com.manbo.modules.aiprovider.repository.AiProviderConfigRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.time.OffsetDateTime;
import java.util.*;

/**
 * AI 供应商配置服务（对应 {@code ai_provider_configs}）。
 *
 * <p>核心约束：
 * <ul>
 *   <li>列表与详情读取直接返回 {@code api_key_mask}，零解密；</li>
 *   <li>配置变更通过数据库 {@code version} 递增自动触发 {@link AiClientFactory} 版本化热切，不中断流式请求；</li>
 *   <li>连通性探活复用 {@link AiConfigResolver} 与 {@link AiProtocolRegistry}，在事务外发请求并经定制 SQL 回写状态，不递增 {@code version}；</li>
 *   <li>批量切换默认/启用状态显式递增 {@code version} 并刷新 {@code updated_at}。</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiProviderConfigService {

    private final AiProviderConfigRepository providerConfigRepository;
    private final AiModelRepository modelRepository;
    private final AesGcmCryptoService cryptoService;
    private final AiConfigValidator validator;
    private final CurrentUserContext currentUserContext;
    private final AiConfigResolver configResolver;
    private final AiProtocolRegistry protocolRegistry;
    private final AiClientFactory aiClientFactory;
    private final TransactionTemplate transactionTemplate;

    // ==================== 查询（零解密） ====================

    @Transactional(readOnly = true)
    public List<ProviderConfigDTO> listVisibleProviders() {
        Long userId = currentUserContext.currentUserId();
        List<AiProviderConfig> providers = currentUserContext.isAdmin()
                ? providerConfigRepository.findAllVisibleForUser(userId)
                : providerConfigRepository.findByScopeAndOwnerKeyOrderByPriorityAscIdAsc(AiScope.USER, userId);
        return providers.stream()
                .map(this::toDTO)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<ProviderConfigDTO> listProvidersByScope(AiScope scope) {
        AiScope targetScope = scope == null ? AiScope.SYSTEM : scope;
        if (targetScope == AiScope.SYSTEM && !currentUserContext.isAdmin()) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "仅管理员可查看系统级 AI 供应商配置");
        }
        Long ownerKey = resolveOwnerKeyForScope(targetScope);
        return providerConfigRepository.findByScopeAndOwnerKeyOrderByPriorityAscIdAsc(targetScope, ownerKey).stream()
                .map(this::toDTO)
                .toList();
    }

    @Transactional(readOnly = true)
    public ProviderConfigDTO getProvider(Long id) {
        AiProviderConfig entity = getProviderOrThrow(id);
        validator.validateReadable(entity.getScope(), entity.getOwnerUserId(),
                currentUserContext.currentUserId(), currentUserContext.isAdmin());
        return toDTO(entity);
    }

    // ==================== 写入 ====================

    @Transactional
    public ProviderConfigDTO createProvider(CreateProviderConfigRequest request) {
        AiScope scope = request.scope() != null ? request.scope() : AiScope.SYSTEM;
        Long ownerUserId = scope == AiScope.SYSTEM ? null : currentUserContext.currentUserId();
        Long ownerKey = scope == AiScope.SYSTEM ? CurrentUserContext.SYSTEM_OWNER_KEY : ownerUserId;

        validator.validateScopeAndOwner(scope, ownerUserId);
        validator.validateWritable(scope, ownerUserId, currentUserContext.currentUserId(), currentUserContext.isAdmin());

        String providerCode = trimOrNull(request.providerCode());
        if (providerCode != null && providerConfigRepository.existsByScopeAndOwnerKeyAndProviderCode(scope, ownerKey, providerCode)) {
            throw new BusinessException(ErrorCode.PROVIDER_ALREADY_EXISTS,
                    "供应商编码 '" + providerCode + "' 在当前作用域下已存在");
        }

        List<String> normalizedProtocols = normalizeProtocols(request.supportedProtocols());
        String defaultProtocol = trimOrNull(request.defaultProtocol());
        String plainApiKey = trimOrNull(request.apiKey());
        boolean enabled = request.enabled() == null || request.enabled();
        boolean isDefault = Boolean.TRUE.equals(request.defaultProvider());

        AiProviderConfig entity = AiProviderConfig.builder()
                .scope(scope)
                .ownerUserId(ownerUserId)
                .providerCode(providerCode)
                .displayName(trimOrNull(request.displayName()))
                .vendorType(request.vendorType())
                .baseUrl(stripTrailingSlashes(request.baseUrl()))
                .apiKeyEncrypted(plainApiKey != null ? cryptoService.encrypt(plainApiKey) : null)
                .apiKeyMask(ApiKeyMasker.mask(plainApiKey))
                .defaultProtocol(defaultProtocol)
                .supportedProtocols(normalizedProtocols)
                .protocolConfigs(copyProtocolConfigs(request.protocolConfigs()))
                .extraHeaders(copyStringMap(request.extraHeaders()))
                .extraConfig(copyObjectMap(request.extraConfig()))
                .timeoutMs(request.timeoutMs() != null ? request.timeoutMs() : 30000)
                .maxRetries(request.maxRetries() != null ? request.maxRetries() : (short) 2)
                .enabled(enabled)
                .defaultProvider(isDefault)
                .priority(request.priority() != null ? request.priority() : 100)
                .lastTestStatus(ProviderTestStatus.UNTESTED)
                .build();

        validator.validateProviderConfig(entity);

        if (isDefault) {
            providerConfigRepository.clearDefaultByScopeAndOwnerKey(scope, ownerKey, OffsetDateTime.now());
        }

        AiProviderConfig saved = providerConfigRepository.save(entity);
        log.info("创建 AI 供应商配置成功: id={}, scope={}, code={}", saved.getId(), saved.getScope(), saved.getProviderCode());
        return toDTO(saved);
    }

    @Transactional
    public ProviderConfigDTO updateProvider(Long id, UpdateProviderConfigRequest request) {
        AiProviderConfig entity = getProviderOrThrow(id);
        validator.validateWritable(entity.getScope(), entity.getOwnerUserId(),
                currentUserContext.currentUserId(), currentUserContext.isAdmin());

        boolean connectivityChanged = false;

        if (request.displayName() != null) {
            entity.setDisplayName(trimOrNull(request.displayName()));
        }
        if (request.vendorType() != null) {
            entity.setVendorType(request.vendorType());
        }
        if (request.baseUrl() != null) {
            String normalizedUrl = stripTrailingSlashes(request.baseUrl());
            if (!Objects.equals(entity.getBaseUrl(), normalizedUrl)) {
                entity.setBaseUrl(normalizedUrl);
                connectivityChanged = true;
            }
        }
        if (Boolean.TRUE.equals(request.clearApiKey())) {
            entity.setApiKeyEncrypted(null);
            entity.setApiKeyMask(null);
            connectivityChanged = true;
        } else if (request.apiKey() != null) {
            String plainApiKey = trimOrNull(request.apiKey());
            if (plainApiKey == null) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "apiKey 不能为空白；如需清空密钥请传 clearApiKey=true");
            }
            entity.setApiKeyEncrypted(cryptoService.encrypt(plainApiKey));
            entity.setApiKeyMask(ApiKeyMasker.mask(plainApiKey));
            connectivityChanged = true;
        }
        if (request.supportedProtocols() != null) {
            entity.setSupportedProtocols(normalizeProtocols(request.supportedProtocols()));
            connectivityChanged = true;
        }
        if (request.defaultProtocol() != null) {
            entity.setDefaultProtocol(trimOrNull(request.defaultProtocol()));
            connectivityChanged = true;
        }
        if (request.protocolConfigs() != null) {
            entity.setProtocolConfigs(copyProtocolConfigs(request.protocolConfigs()));
            connectivityChanged = true;
        }
        if (request.extraHeaders() != null) {
            entity.setExtraHeaders(copyStringMap(request.extraHeaders()));
            connectivityChanged = true;
        }
        if (request.extraConfig() != null) {
            entity.setExtraConfig(copyObjectMap(request.extraConfig()));
        }
        if (request.timeoutMs() != null) {
            entity.setTimeoutMs(request.timeoutMs());
        }
        if (request.maxRetries() != null) {
            entity.setMaxRetries(request.maxRetries());
        }
        if (request.priority() != null) {
            entity.setPriority(request.priority());
        }
        if (request.enabled() != null && entity.isEnabled() != request.enabled()) {
            if (!request.enabled()) {
                validator.validateProviderDisableable(entity);
            }
            entity.setEnabled(request.enabled());
        }

        if (connectivityChanged) {
            entity.setLastTestStatus(ProviderTestStatus.UNTESTED);
        }

        validator.validateProviderConfig(entity);
        AiProviderConfig saved = providerConfigRepository.save(entity);
        log.info("更新 AI 供应商配置成功: id={}, code={}, version={}", saved.getId(), saved.getProviderCode(), saved.getVersion());
        return toDTO(saved);
    }

    @Transactional
    public void setProviderEnabled(Long id, boolean enabled) {
        AiProviderConfig entity = getProviderOrThrow(id);
        validator.validateWritable(entity.getScope(), entity.getOwnerUserId(),
                currentUserContext.currentUserId(), currentUserContext.isAdmin());
        if (!enabled) {
            validator.validateProviderDisableable(entity);
        }
        if (entity.isEnabled() == enabled) {
            return;
        }
        providerConfigRepository.updateEnabledById(id, enabled, OffsetDateTime.now());
        log.info("变更 AI 供应商启用状态: id={}, enabled={}", id, enabled);
    }

    @Transactional
    public void setDefaultProvider(Long id) {
        AiProviderConfig entity = getProviderOrThrow(id);
        validator.validateWritable(entity.getScope(), entity.getOwnerUserId(),
                currentUserContext.currentUserId(), currentUserContext.isAdmin());
        if (!entity.isEnabled()) {
            throw new BusinessException(ErrorCode.AI_DEFAULT_CANNOT_DISABLE_OR_DELETE,
                    "禁用的供应商不能设为默认供应商");
        }
        if (entity.isDefaultProvider()) {
            return;
        }
        Long ownerKey = entity.getScope() == AiScope.SYSTEM
                ? CurrentUserContext.SYSTEM_OWNER_KEY
                : entity.getOwnerUserId();
        providerConfigRepository.clearDefaultByScopeAndOwnerKey(entity.getScope(), ownerKey, OffsetDateTime.now());

        AiProviderConfig refreshed = getProviderOrThrow(id);
        refreshed.setDefaultProvider(true);
        providerConfigRepository.save(refreshed);
        log.info("切换默认 AI 供应商成功: id={}, scope={}, code={}", id, refreshed.getScope(), refreshed.getProviderCode());
    }

    @Transactional
    public void deleteProvider(Long id) {
        AiProviderConfig entity = getProviderOrThrow(id);
        validator.validateWritable(entity.getScope(), entity.getOwnerUserId(),
                currentUserContext.currentUserId(), currentUserContext.isAdmin());
        long modelCount = modelRepository.countByProviderId(id);
        validator.validateProviderDeletable(entity, modelCount);

        providerConfigRepository.delete(entity);
        log.info("删除 AI 供应商配置成功: id={}, code={}", id, entity.getProviderCode());
    }

    /**
     * 可选手动触发轻量包装缓存清空（不关闭底层共享连接池，正在进行的流式响应不受影响）。
     */
    public void reloadProviders() {
        if (!currentUserContext.isAdmin()) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "仅管理员可刷新全局 AI 客户端缓存");
        }
        aiClientFactory.invalidateAll();
        log.info("已手动触发 AI 客户端缓存清空");
    }

    // ==================== 连通性探活（复用 AiConfigResolver + AiProtocolRegistry） ====================

    /**
     * 对指定供应商执行连通性探活（不加外层事务，避免外部网络耗时占用数据库连接）。
     *
     * @param providerId 供应商 ID
     * @param modelId    可选：指定用于探测的模型 ID；为空时自动选取该供应商下优先级最高的启用模型
     */
    public ProviderTestResult testProvider(Long providerId, Long modelId) {
        ProbeContext probeCtx = transactionTemplate.execute(status -> loadProbeContext(providerId, modelId));
        if (probeCtx == null) {
            throw new BusinessException(ErrorCode.PROVIDER_NOT_FOUND, "供应商不存在: " + providerId);
        }

        ResolvedAiConfig resolved = probeCtx.resolved();
        // 发请求前再做一次 base_url 与作用域 SSRF 校验（防历史脏数据）
        validator.validateBaseUrl(resolved.baseUrl(), resolved.scope(), probeCtx.supportedProtocols());

        ProviderTestResult result = protocolRegistry
                .getRequired(resolved.effectiveProtocol())
                .testConnectivity(resolved, aiClientFactory);
        ProviderTestStatus testStatus = result.success() ? ProviderTestStatus.SUCCESS : ProviderTestStatus.FAILED;

        // 严格走定制 SQL 回写，不递增 version、不刷新 updated_at
        transactionTemplate.executeWithoutResult(status ->
                providerConfigRepository.updateTestStatus(providerId, OffsetDateTime.now(), testStatus));

        return result;
    }

    private ProbeContext loadProbeContext(Long providerId, Long modelId) {
        AiProviderConfig provider = getProviderOrThrow(providerId);
        validator.validateWritable(provider.getScope(), provider.getOwnerUserId(),
                currentUserContext.currentUserId(), currentUserContext.isAdmin());

        AiModel targetModel;
        if (modelId != null) {
            targetModel = modelRepository.findById(modelId)
                    .filter(m -> Objects.equals(m.getProviderId(), providerId))
                    .orElseThrow(() -> new BusinessException(ErrorCode.AI_MODEL_NOT_FOUND,
                            "供应商下不存在指定模型: " + modelId));
        } else {
            targetModel = modelRepository.findByProviderIdAndEnabledTrueOrderByPriorityAscIdAsc(providerId)
                    .stream()
                    .findFirst()
                    .orElseThrow(() -> new BusinessException(ErrorCode.AI_MODEL_NOT_CONFIGURED,
                            "该供应商下尚未配置启用模型，请先添加至少一个模型后再测试连通性"));
        }

        ResolvedAiConfig resolved = configResolver.resolveForProbe(
                JpaAiModelConfigStore.toProviderSnapshot(provider),
                JpaAiModelConfigStore.toModelSnapshot(targetModel));
        List<String> supportedProtocols = provider.getSupportedProtocols() != null
                ? List.copyOf(provider.getSupportedProtocols())
                : List.of();
        return new ProbeContext(resolved, supportedProtocols);
    }

    // ==================== 辅助方法 ====================

    AiProviderConfig getProviderOrThrow(Long id) {
        return providerConfigRepository.findById(id)
                .orElseThrow(() -> new BusinessException(ErrorCode.PROVIDER_NOT_FOUND, "AI 供应商不存在: " + id));
    }

    private Long resolveOwnerKeyForScope(AiScope scope) {
        if (scope == AiScope.SYSTEM) {
            return CurrentUserContext.SYSTEM_OWNER_KEY;
        }
        return currentUserContext.currentUserId();
    }

    private ProviderConfigDTO toDTO(AiProviderConfig entity) {
        return ProviderConfigDTO.builder()
                .id(entity.getId())
                .scope(entity.getScope())
                .ownerUserId(entity.getOwnerUserId())
                .providerCode(entity.getProviderCode())
                .displayName(entity.getDisplayName())
                .vendorType(entity.getVendorType())
                .baseUrl(entity.getBaseUrl())
                .apiKeyMask(entity.getApiKeyMask())
                .hasApiKey(StringUtils.hasText(entity.getApiKeyEncrypted()))
                .defaultProtocol(entity.getDefaultProtocol())
                .supportedProtocols(entity.getSupportedProtocols() != null ? List.copyOf(entity.getSupportedProtocols()) : List.of())
                .protocolConfigs(copyProtocolConfigs(entity.getProtocolConfigs()))
                .extraHeaders(copyStringMap(entity.getExtraHeaders()))
                .extraConfig(copyObjectMap(entity.getExtraConfig()))
                .timeoutMs(entity.getTimeoutMs())
                .maxRetries(entity.getMaxRetries())
                .enabled(entity.isEnabled())
                .defaultProvider(entity.isDefaultProvider())
                .priority(entity.getPriority())
                .lastTestedAt(entity.getLastTestedAt())
                .lastTestStatus(entity.getLastTestStatus())
                .version(entity.getVersion())
                .createdAt(entity.getCreatedAt())
                .updatedAt(entity.getUpdatedAt())
                .build();
    }

    private List<String> normalizeProtocols(List<String> raw) {
        if (raw == null) {
            return new ArrayList<>();
        }
        LinkedHashSet<String> dedup = new LinkedHashSet<>();
        for (String item : raw) {
            String trimmed = trimOrNull(item);
            if (trimmed != null) {
                dedup.add(trimmed);
            }
        }
        return new ArrayList<>(dedup);
    }

    private Map<String, ProtocolEndpointConfig> copyProtocolConfigs(
            Map<String, ProtocolEndpointConfig> source) {
        return source == null ? new LinkedHashMap<>() : new LinkedHashMap<>(source);
    }

    private Map<String, String> copyStringMap(Map<String, String> source) {
        return source == null ? new LinkedHashMap<>() : new LinkedHashMap<>(source);
    }

    private Map<String, Object> copyObjectMap(Map<String, Object> source) {
        return source == null ? new LinkedHashMap<>() : new LinkedHashMap<>(source);
    }

    private String stripTrailingSlashes(String value) {
        String trimmed = trimOrNull(value);
        if (trimmed == null) {
            return null;
        }
        int end = trimmed.length();
        while (end > 0 && trimmed.charAt(end - 1) == '/') {
            end--;
        }
        return trimmed.substring(0, end);
    }

    private String trimOrNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private record ProbeContext(ResolvedAiConfig resolved, List<String> supportedProtocols) {
    }
}
