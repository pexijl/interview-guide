package com.manbo.modules.aiprovider.service;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.infrastructure.ai.AiProviderRegistry;
import com.manbo.infrastructure.crypto.AesGcmCryptoService;
import com.manbo.modules.aiprovider.dto.CreateProviderConfigRequest;
import com.manbo.modules.aiprovider.dto.ProviderConfigDTO;
import com.manbo.modules.aiprovider.dto.ProviderTestResult;
import com.manbo.modules.aiprovider.dto.UpdateProviderConfigRequest;
import com.manbo.modules.aiprovider.model.*;
import com.manbo.modules.aiprovider.repository.AiModelRepository;
import com.manbo.modules.aiprovider.repository.AiProviderConfigRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.boot.http.client.HttpRedirects;
import org.springframework.boot.http.client.InetAddressFilter;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.net.InetAddress;
import java.net.URI;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.*;

/**
 * AI 供应商配置服务（对应 {@code ai_provider_configs}）。
 *
 * <p>核心约束：
 * <ul>
 *   <li>列表与详情读取直接返回 {@code api_key_mask}，零解密；</li>
 *   <li>连通性探活在事务外发起网络请求，并经定制 SQL 回写状态，不递增 {@code version}；</li>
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
    private final AiProviderRegistry registry;
    private final TransactionTemplate transactionTemplate;

    // ==================== 查询（零解密） ====================

    @Transactional(readOnly = true)
    public List<ProviderConfigDTO> listVisibleProviders() {
        Long userId = currentUserContext.currentUserId();
        return providerConfigRepository.findAllVisibleForUser(userId).stream()
                .map(this::toDTO)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<ProviderConfigDTO> listProvidersByScope(AiScope scope) {
        AiScope targetScope = scope == null ? AiScope.SYSTEM : scope;
        Long ownerKey = resolveOwnerKeyForScope(targetScope);
        return providerConfigRepository.findByScopeAndOwnerKeyOrderByPriorityAscIdAsc(targetScope, ownerKey).stream()
                .map(this::toDTO)
                .toList();
    }

    @Transactional(readOnly = true)
    public ProviderConfigDTO getProvider(Long id) {
        AiProviderConfig entity = getProviderOrThrow(id);
        validator.validateReadable(entity.getScope(), entity.getOwnerUserId(), currentUserContext.currentUserId());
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
        registry.reload();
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
        registry.reload();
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
        registry.reload();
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
        registry.reload();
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
        registry.reload();
        log.info("删除 AI 供应商配置成功: id={}, code={}", id, entity.getProviderCode());
    }

    public void reloadProviders() {
        registry.reload();
        log.info("已手动触发 AI 客户端缓存重载");
    }

    // ==================== 连通性探活（事务外发请求 + 定制 SQL 回写不递增 version） ====================

    /**
     * 对指定供应商执行连通性探活（不加外层事务，避免外部网络耗时占用数据库连接）。
     *
     * @param providerId 供应商 ID
     * @param modelId    可选：指定用于探测的模型 ID；为空时自动选取该供应商下优先级最高的启用模型
     */
    public ProviderTestResult testProvider(Long providerId, Long modelId) {
        ProbeSnapshot snapshot = transactionTemplate.execute(status -> loadProbeSnapshot(providerId, modelId));
        if (snapshot == null) {
            throw new BusinessException(ErrorCode.PROVIDER_NOT_FOUND, "供应商不存在: " + providerId);
        }

        // 发请求前再做一次 base_url 与作用域 SSRF 校验（防历史脏数据）
        validator.validateBaseUrl(snapshot.baseUrl(), snapshot.scope(), snapshot.supportedProtocols());

        ProviderTestResult result = executeProbeHttp(snapshot);
        ProviderTestStatus testStatus = result.success() ? ProviderTestStatus.SUCCESS : ProviderTestStatus.FAILED;

        // 严格走定制 SQL 回写，不递增 version、不刷新 updated_at
        transactionTemplate.executeWithoutResult(status ->
                providerConfigRepository.updateTestStatus(providerId, OffsetDateTime.now(), testStatus));

        return result;
    }

    private ProbeSnapshot loadProbeSnapshot(Long providerId, Long modelId) {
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

        String effectiveProtocol = StringUtils.hasText(targetModel.getApiProtocol())
                ? targetModel.getApiProtocol().trim()
                : provider.getDefaultProtocol();

        String plainApiKey = StringUtils.hasText(provider.getApiKeyEncrypted())
                ? cryptoService.decrypt(provider.getApiKeyEncrypted())
                : null;

        Map<String, String> mergedHeaders = new LinkedHashMap<>();
        if (provider.getExtraHeaders() != null) {
            mergedHeaders.putAll(provider.getExtraHeaders());
        }
        String customEndpointPath = null;
        if (provider.getProtocolConfigs() != null && provider.getProtocolConfigs().containsKey(effectiveProtocol)) {
            AiProviderConfig.ProtocolEndpointConfig epCfg = provider.getProtocolConfigs().get(effectiveProtocol);
            if (epCfg != null) {
                customEndpointPath = trimOrNull(epCfg.getEndpointPath());
                if (epCfg.getHeaders() != null) {
                    mergedHeaders.putAll(epCfg.getHeaders());
                }
            }
        }

        return new ProbeSnapshot(
                provider.getId(),
                provider.getScope(),
                provider.getBaseUrl(),
                plainApiKey,
                effectiveProtocol,
                customEndpointPath,
                provider.getSupportedProtocols() != null ? List.copyOf(provider.getSupportedProtocols()) : List.of(),
                mergedHeaders,
                targetModel.getModelName(),
                provider.getTimeoutMs() != null ? provider.getTimeoutMs() : 10000
        );
    }

    private ProviderTestResult executeProbeHttp(ProbeSnapshot snapshot) {
        try {
            int readTimeoutMs = Math.clamp(snapshot.timeoutMs(), 3000, 15000);
            HttpClientSettings settings = HttpClientSettings.defaults()
                    .withConnectTimeout(Duration.ofSeconds(5))
                    .withReadTimeout(Duration.ofMillis(readTimeoutMs))
                    .withRedirects(HttpRedirects.DONT_FOLLOW)
                    .withInetAddressFilter(buildInetAddressFilter(snapshot.scope()));

            RestClient.Builder builder = RestClient.builder()
                    .requestFactory(ClientHttpRequestFactoryBuilder.jdk().build(settings));

            // 鉴权头：Anthropic 默认 x-api-key，其余默认 Bearer（若有密钥）
            if (StringUtils.hasText(snapshot.plainApiKey())) {
                if (AiProtocol.ANTHROPIC_MESSAGES.name().equals(snapshot.effectiveProtocol())) {
                    builder.defaultHeader("x-api-key", snapshot.plainApiKey());
                } else {
                    builder.defaultHeader("Authorization", "Bearer " + snapshot.plainApiKey());
                }
            }
            if (AiProtocol.ANTHROPIC_MESSAGES.name().equals(snapshot.effectiveProtocol())
                    && !snapshot.headers().containsKey("anthropic-version")) {
                builder.defaultHeader("anthropic-version", "2023-06-01");
            }
            snapshot.headers().forEach(builder::defaultHeader);

            RestClient restClient = builder.build();
            String targetUrl = resolveProbeUrl(snapshot.baseUrl(), snapshot.effectiveProtocol(), snapshot.customEndpointPath());
            Map<String, Object> body = buildProbeRequestBody(snapshot.effectiveProtocol(), snapshot.modelName());

            restClient.post()
                    .uri(URI.create(targetUrl))
                    .body(body)
                    .retrieve()
                    .toEntity(String.class);

            log.info("AI 供应商连通性探测成功: providerId={}, protocol={}, url={}, model={}",
                    snapshot.providerId(), snapshot.effectiveProtocol(), targetUrl, snapshot.modelName());
            return ProviderTestResult.builder()
                    .success(true)
                    .message("连接成功")
                    .model(snapshot.modelName())
                    .build();
        } catch (RestClientResponseException e) {
            String summary = abbreviate(e.getResponseBodyAsString());
            log.warn("AI 供应商连通性探测失败(HTTP {}): providerId={}, protocol={}, body={}",
                    e.getStatusCode().value(), snapshot.providerId(), snapshot.effectiveProtocol(), summary);
            return ProviderTestResult.builder()
                    .success(false)
                    .message("连接失败: HTTP " + e.getStatusCode().value() + ", body=" + summary)
                    .model(snapshot.modelName())
                    .build();
        } catch (Exception e) {
            log.warn("AI 供应商连通性探测异常: providerId={}, protocol={}, error={}",
                    snapshot.providerId(), snapshot.effectiveProtocol(), e.getMessage());
            return ProviderTestResult.builder()
                    .success(false)
                    .message("连接失败: " + e.getMessage())
                    .model(snapshot.modelName())
                    .build();
        }
    }

    private InetAddressFilter buildInetAddressFilter(AiScope scope) {
        if (scope == AiScope.USER) {
            return InetAddressFilter.externalAddresses();
        }
        return InetAddressFilter.externalAddresses()
                .or(InetAddressFilter.adapt(InetAddress::isLoopbackAddress))
                .or(InetAddressFilter.adapt(InetAddress::isSiteLocalAddress))
                .or("198.18.0.0/15");
    }

    private String resolveProbeUrl(String baseUrl, String protocol, String customEndpointPath) {
        String normalizedBase = stripTrailingSlashes(baseUrl);
        String endpointPath = StringUtils.hasText(customEndpointPath)
                ? (customEndpointPath.startsWith("/") ? customEndpointPath : "/" + customEndpointPath)
                : defaultEndpointPath(protocol);
        return normalizedBase + endpointPath;
    }

    private String defaultEndpointPath(String protocol) {
        return switch (protocol) {
            case "OPENAI_RESPONSES" -> "/responses";
            case "OPENAI_EMBEDDINGS" -> "/embeddings";
            case "ANTHROPIC_MESSAGES" -> "/messages";
            case "OLLAMA_CHAT" -> "/api/chat";
            case "OLLAMA_EMBED" -> "/api/embed";
            default -> "/chat/completions";
        };
    }

    private Map<String, Object> buildProbeRequestBody(String protocol, String modelName) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", modelName);
        switch (protocol) {
            case "OPENAI_EMBEDDINGS", "OLLAMA_EMBED" -> body.put("input", "ping");
            case "OPENAI_RESPONSES" -> {
                body.put("input", "Reply OK");
                body.put("max_output_tokens", 1);
            }
            case "OLLAMA_CHAT" -> {
                body.put("messages", List.of(Map.of("role", "user", "content", "Reply OK")));
                body.put("stream", false);
            }
            default -> {
                body.put("messages", List.of(Map.of("role", "user", "content", "Reply with OK only.")));
                body.put("max_tokens", 1);
            }
        }
        return body;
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

    private Map<String, AiProviderConfig.ProtocolEndpointConfig> copyProtocolConfigs(
            Map<String, AiProviderConfig.ProtocolEndpointConfig> source) {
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

    private String abbreviate(String text) {
        if (!StringUtils.hasText(text)) {
            return "[no body]";
        }
        String normalized = text.replaceAll("\\s+", " ").trim();
        return normalized.length() <= 200 ? normalized : normalized.substring(0, 200) + "...";
    }

    private record ProbeSnapshot(
            Long providerId,
            AiScope scope,
            String baseUrl,
            String plainApiKey,
            String effectiveProtocol,
            String customEndpointPath,
            List<String> supportedProtocols,
            Map<String, String> headers,
            String modelName,
            int timeoutMs
    ) {
    }
}
