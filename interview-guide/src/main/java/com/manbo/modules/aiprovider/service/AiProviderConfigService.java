package com.manbo.modules.aiprovider.service;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.infrastructure.ai.model.*;
import com.manbo.infrastructure.ai.protocol.AiProtocolRegistry;
import com.manbo.infrastructure.ai.runtime.AiClientFactory;
import com.manbo.infrastructure.ai.runtime.AiConfigResolver;
import com.manbo.infrastructure.ai.runtime.ResolvedAiConfig;
import com.manbo.infrastructure.crypto.AesGcmCryptoService;
import com.manbo.modules.aiprovider.dto.CreateProviderConfigRequest;
import com.manbo.modules.aiprovider.dto.ProviderConfigDTO;
import com.manbo.modules.aiprovider.dto.ProviderPresetDTO;
import com.manbo.modules.aiprovider.dto.UpdateProviderConfigRequest;
import com.manbo.modules.aiprovider.model.AiModel;
import com.manbo.modules.aiprovider.model.AiProviderConfig;
import com.manbo.modules.aiprovider.repository.AiModelRepository;
import com.manbo.modules.aiprovider.repository.AiProviderConfigRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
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

    private static final int MAX_CODE_GENERATE_ATTEMPTS = 5;
    private static final String PROVIDER_CODE_UNIQUE_CONSTRAINT = "uk_ai_provider_scope_owner_code";
    private final AiProviderConfigRepository providerConfigRepository;
    private final AiModelRepository modelRepository;
    private final AesGcmCryptoService cryptoService;
    private final AiConfigValidator validator;
    private final CurrentUserContext currentUserContext;
    private final AiConfigResolver configResolver;
    private final AiProtocolRegistry protocolRegistry;
    private final AiClientFactory aiClientFactory;
    private final TransactionTemplate transactionTemplate;
    private final ProviderCodeGenerator providerCodeGenerator;
    private final ProviderPresetRegistry presetRegistry;
    private final AiModelDiscoveryService modelDiscoveryService;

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

    public ProviderConfigDTO createProvider(CreateProviderConfigRequest request) {
        AiScope scope = request.scope() != null ? request.scope() : AiScope.SYSTEM;
        Long ownerUserId = scope == AiScope.SYSTEM ? null : currentUserContext.currentUserId();
        Long ownerKey = scope == AiScope.SYSTEM ? CurrentUserContext.SYSTEM_OWNER_KEY : ownerUserId;

        validator.validateScopeAndOwner(scope, ownerUserId);
        validator.validateWritable(scope, ownerUserId, currentUserContext.currentUserId(), currentUserContext.isAdmin());

        ProviderPresetDTO preset = resolvePresetIfPresent(request.presetId());
        boolean isOfficialPreset = preset != null && preset.official();
        if (isOfficialPreset && preset.systemOnly() && scope != AiScope.SYSTEM) {
            throw new BusinessException(ErrorCode.FORBIDDEN,
                    "供应商预设 '" + preset.displayName() + "' 仅允许在 SYSTEM 作用域配置");
        }

        // 1. 解析厂商、协议、地址与默认展示名（官方预设由后端权威决定协议与默认名称）
        AiVendorType vendorType = isOfficialPreset
                ? preset.vendorType()
                : (request.vendorType() != null ? request.vendorType() : AiVendorType.CUSTOM);

        List<String> normalizedProtocols;
        String defaultProtocol;
        if (isOfficialPreset) {
            normalizedProtocols = new ArrayList<>(preset.supportedProtocols());
            defaultProtocol = preset.defaultProtocol();
        } else if (request.supportedProtocols() != null && !request.supportedProtocols().isEmpty()) {
            normalizedProtocols = normalizeProtocols(request.supportedProtocols());
            String requestedDefaultProtocol = trimOrNull(request.defaultProtocol());
            defaultProtocol = requestedDefaultProtocol != null
                    ? requestedDefaultProtocol
                    : (normalizedProtocols.isEmpty() ? null : normalizedProtocols.getFirst());
        } else {
            normalizedProtocols = new ArrayList<>(
                    presetRegistry.resolveProtocolsByApiStyle(request.apiStyle(), scope == AiScope.SYSTEM));
            defaultProtocol = normalizedProtocols.getFirst();
        }

        validateOllamaSystemOnly(scope, vendorType, normalizedProtocols);

        String requestedBaseUrl = stripTrailingSlashes(request.baseUrl());
        String baseUrl = StringUtils.hasText(requestedBaseUrl)
                ? requestedBaseUrl
                : (isOfficialPreset ? stripTrailingSlashes(preset.defaultBaseUrl()) : null);

        String requestedDisplayName = trimOrNull(request.displayName());
        if (!isOfficialPreset && requestedDisplayName == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "displayName 不能为空");
        }

        String rawCode = trimOrNull(request.providerCode());
        boolean autoGenerateCode = rawCode == null;
        String explicitCode = autoGenerateCode ? null : rawCode.toLowerCase(Locale.ROOT);
        if (!autoGenerateCode) {
            validator.validateNewProviderCode(explicitCode);
        }

        String plainApiKey = trimOrNull(request.apiKey());
        String encryptedApiKey = plainApiKey != null ? cryptoService.encrypt(plainApiKey) : null;
        String apiKeyMask = ApiKeyMasker.mask(plainApiKey);
        Map<String, Object> extraConfig = copyObjectMap(request.extraConfig());
        if (preset != null) {
            extraConfig.put("presetId", preset.presetId());
        }
        boolean enabled = request.enabled() == null || request.enabled();
        boolean isDefault = Boolean.TRUE.equals(request.defaultProvider());
        int timeoutMs = request.timeoutMs() != null ? request.timeoutMs() : 30000;
        short maxRetries = request.maxRetries() != null ? request.maxRetries() : (short) 2;
        int priority = request.priority() != null ? request.priority() : 100;

        int maxAttempts = autoGenerateCode ? MAX_CODE_GENERATE_ATTEMPTS : 1;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                return transactionTemplate.execute(status -> {
                    String providerCode = autoGenerateCode
                            ? generateUniqueProviderCode(scope, ownerKey, vendorType)
                            : explicitCode;

                    if (!autoGenerateCode
                            && providerConfigRepository.existsByScopeAndOwnerKeyAndProviderCode(scope, ownerKey, providerCode)) {
                        throw new BusinessException(ErrorCode.PROVIDER_ALREADY_EXISTS,
                                "供应商编码 '" + providerCode + "' 在当前作用域下已存在");
                    }

                    String displayName = requestedDisplayName != null
                            ? requestedDisplayName
                            : resolveUniqueOfficialDisplayName(scope, ownerKey, preset.displayName());

                    AiProviderConfig entity = AiProviderConfig.builder()
                            .scope(scope)
                            .ownerUserId(ownerUserId)
                            .providerCode(providerCode)
                            .displayName(displayName)
                            .vendorType(vendorType)
                            .baseUrl(baseUrl)
                            .apiKeyEncrypted(encryptedApiKey)
                            .apiKeyMask(apiKeyMask)
                            .defaultProtocol(defaultProtocol)
                            .supportedProtocols(new ArrayList<>(normalizedProtocols))
                            .protocolConfigs(copyProtocolConfigs(request.protocolConfigs()))
                            .extraHeaders(copyStringMap(request.extraHeaders()))
                            .extraConfig(new LinkedHashMap<>(extraConfig))
                            .timeoutMs(timeoutMs)
                            .maxRetries(maxRetries)
                            .enabled(enabled)
                            .defaultProvider(isDefault)
                            .priority(priority)
                            .lastTestStatus(ProviderTestStatus.UNTESTED)
                            .build();

                    validator.validateProviderConfig(entity);

                    if (isDefault) {
                        providerConfigRepository.clearDefaultByScopeAndOwnerKey(scope, ownerKey, OffsetDateTime.now());
                    }

                    AiProviderConfig saved = providerConfigRepository.saveAndFlush(entity);
                    log.info("创建 AI 供应商配置成功: id={}, scope={}, preset={}, code={}",
                            saved.getId(), saved.getScope(), preset != null ? preset.presetId() : "legacy", saved.getProviderCode());
                    return toDTO(saved);
                });
            } catch (DataIntegrityViolationException e) {
                if (!isProviderCodeUniqueViolation(e)) {
                    throw e;
                }
                if (!autoGenerateCode) {
                    throw new BusinessException(ErrorCode.PROVIDER_ALREADY_EXISTS,
                            "供应商编码 '" + explicitCode + "' 在当前作用域下已存在");
                }
                log.warn("自动生成的供应商编码冲突，重试中: scope={}, ownerKey={}, attempt={}/{}",
                        scope, ownerKey, attempt, maxAttempts);
            }
        }

        throw new BusinessException(ErrorCode.PROVIDER_CONFIG_WRITE_FAILED, "自动生成供应商编码冲突，请重试");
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
        validateOllamaSystemOnly(entity.getScope(), entity.getVendorType(), entity.getSupportedProtocols());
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

        ProviderTestResult result;
        if (probeCtx.resolved() != null) {
            ResolvedAiConfig resolved = probeCtx.resolved();
            // 发请求前再做一次 base_url 与作用域 SSRF 校验（防历史脏数据）
            validator.validateBaseUrl(resolved.baseUrl(), resolved.scope(), probeCtx.supportedProtocols());
            result = protocolRegistry
                    .getRequired(resolved.effectiveProtocol())
                    .testConnectivity(resolved, aiClientFactory);
        } else {
            // 尚未添加任何启用模型时，降级通过 /models 或 /api/tags 做鉴权与连通性初检
            result = modelDiscoveryService.probeViaModelList(providerId);
        }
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

        List<String> supportedProtocols = provider.getSupportedProtocols() != null
                ? List.copyOf(provider.getSupportedProtocols())
                : List.of();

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
                    .orElse(null);
            if (targetModel == null) {
                return new ProbeContext(null, supportedProtocols);
            }
        }

        ResolvedAiConfig resolved = configResolver.resolveForProbe(
                JpaAiModelConfigStore.toProviderSnapshot(provider),
                JpaAiModelConfigStore.toModelSnapshot(targetModel));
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

    private ProviderPresetDTO resolvePresetIfPresent(String rawPresetId) {
        String presetId = trimOrNull(rawPresetId);
        if (presetId == null) {
            return null;
        }
        return presetRegistry.findById(presetId)
                .orElseThrow(() -> new BusinessException(ErrorCode.BAD_REQUEST, "未知的供应商预设: " + presetId));
    }

    private String resolveUniqueOfficialDisplayName(AiScope scope, Long ownerKey, String baseName) {
        Set<String> existingNames = new HashSet<>();
        for (AiProviderConfig existing : providerConfigRepository.findByScopeAndOwnerKeyOrderByPriorityAscIdAsc(scope, ownerKey)) {
            if (existing.getDisplayName() != null) {
                existingNames.add(existing.getDisplayName().trim());
            }
        }
        if (!existingNames.contains(baseName)) {
            return baseName;
        }
        for (int index = 2; index < 100; index++) {
            String candidate = baseName + " (" + index + ")";
            if (!existingNames.contains(candidate)) {
                return candidate;
            }
        }
        return baseName + " (" + System.currentTimeMillis() % 10000 + ")";
    }

    /**
     * Ollama 厂商及其原生协议仅允许 SYSTEM 作用域（管理员）配置，普通用户的自定义接入一律拒绝。
     */
    private void validateOllamaSystemOnly(AiScope scope, AiVendorType vendorType, List<String> protocols) {
        if (scope == AiScope.SYSTEM) {
            return;
        }
        boolean usesOllamaProtocol = protocols != null && (
                protocols.contains(AiProtocol.OLLAMA_CHAT.name())
                        || protocols.contains(AiProtocol.OLLAMA_EMBED.name())
        );
        if (vendorType == AiVendorType.OLLAMA || usesOllamaProtocol) {
            throw new BusinessException(ErrorCode.FORBIDDEN,
                    "Ollama 仅允许在 SYSTEM 作用域由管理员配置");
        }
    }

    private String generateUniqueProviderCode(AiScope scope, Long ownerKey, AiVendorType vendorType) {
        for (int i = 0; i < MAX_CODE_GENERATE_ATTEMPTS; i++) {
            String candidate = providerCodeGenerator.generate(vendorType);
            if (!providerConfigRepository.existsByScopeAndOwnerKeyAndProviderCode(scope, ownerKey, candidate)) {
                return candidate;
            }
        }
        throw new BusinessException(ErrorCode.PROVIDER_CONFIG_WRITE_FAILED, "自动生成唯一供应商编码失败，请重试");
    }

    private boolean isProviderCodeUniqueViolation(Throwable ex) {
        Throwable cursor = ex;
        while (cursor != null) {
            String msg = cursor.getMessage();
            if (msg != null && msg.toLowerCase(Locale.ROOT).contains(PROVIDER_CODE_UNIQUE_CONSTRAINT)) {
                return true;
            }
            cursor = cursor.getCause();
        }
        return false;
    }

    private record ProbeContext(ResolvedAiConfig resolved, List<String> supportedProtocols) {
    }
}
