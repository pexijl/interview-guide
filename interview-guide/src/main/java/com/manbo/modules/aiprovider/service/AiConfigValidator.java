package com.manbo.modules.aiprovider.service;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.infrastructure.ai.model.AiModelType;
import com.manbo.infrastructure.ai.model.AiProtocol;
import com.manbo.infrastructure.ai.model.AiScope;
import com.manbo.infrastructure.ai.port.AiProviderSnapshot;
import com.manbo.infrastructure.ai.protocol.*;
import com.manbo.infrastructure.config.AiProviderProperties;
import com.manbo.modules.aiprovider.model.AiModel;
import com.manbo.modules.aiprovider.model.AiProviderConfig;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.*;
import java.util.regex.Pattern;

/**
 * AI 三表配置统一 Fail-Fast 校验器（协议能力与专属规则均由 {@link AiProtocolRegistry} 动态驱动）。
 */
@Component
public class AiConfigValidator {

    /**
     * 新建供应商编码最大长度：与 interview_sessions / voice_interview_sessions 的 ai_provider VARCHAR(50) 对齐。
     */
    public static final int MAX_NEW_PROVIDER_CODE_LENGTH = 50;
    /**
     * 禁止出现在 base_url 末尾的具体端点路径后缀。
     */
    private static final List<String> FORBIDDEN_ENDPOINT_SUFFIXES = List.of(
            "/chat/completions",
            "/responses",
            "/messages",
            "/embeddings",
            "/api/chat",
            "/api/embed",
            "/api/embeddings",
            "/api/generate",
            "/realtime"
    );
    /**
     * Ollama 原生端点协议集合（约定 base_url 不应带 /v1）。
     */
    private static final Set<String> OLLAMA_NATIVE_PROTOCOLS = Set.of(
            AiProtocol.OLLAMA_CHAT.name(),
            AiProtocol.OLLAMA_EMBED.name()
    );
    /**
     * ai_provider_configs.provider_code 数据库列宽上限（兼容历史存量记录编辑）。
     */
    private static final int MAX_DB_PROVIDER_CODE_LENGTH = 64;

    /**
     * 新建/显式传入 providerCode 允许格式：小写字母或数字开头，仅允许小写字母、数字、点、下划线、连字符。
     */
    private static final Pattern NEW_PROVIDER_CODE_PATTERN = Pattern.compile("^[a-z0-9][a-z0-9._-]{0,49}$");

    private final AiProviderProperties aiProviderProperties;
    private final AiProtocolRegistry protocolRegistry;
    private final DnsResolver dnsResolver;

    @Autowired
    public AiConfigValidator(
            AiProviderProperties aiProviderProperties,
            AiProtocolRegistry protocolRegistry) {
        this(aiProviderProperties, protocolRegistry, InetAddress::getAllByName);
    }

    /**
     * 兼容纯单元测试：未显式传入注册表时，使用内置 4 个默认协议适配器。
     */
    AiConfigValidator(AiProviderProperties aiProviderProperties) {
        this(aiProviderProperties, defaultProtocolRegistry(), InetAddress::getAllByName);
    }

    /**
     * 包级构造器，便于单元测试注入 Mock DNS 解析器以稳定覆盖 SSRF 分支。
     */
    AiConfigValidator(AiProviderProperties aiProviderProperties, DnsResolver dnsResolver) {
        this(aiProviderProperties, defaultProtocolRegistry(), dnsResolver);
    }

    AiConfigValidator(
            AiProviderProperties aiProviderProperties,
            AiProtocolRegistry protocolRegistry,
            DnsResolver dnsResolver) {
        this.aiProviderProperties = aiProviderProperties;
        this.protocolRegistry = Objects.requireNonNull(protocolRegistry, "protocolRegistry must not be null");
        this.dnsResolver = Objects.requireNonNull(dnsResolver, "dnsResolver must not be null");
    }

    private static AiProtocolRegistry defaultProtocolRegistry() {
        return new AiProtocolRegistry(List.of(
                new OpenAiChatCompletionsAdapter(),
                new OpenAiEmbeddingsAdapter(),
                new OllamaChatAdapter(),
                new OllamaEmbedAdapter()
        ));
    }

    // ==================== 1. 供应商配置入库校验 ====================

    /**
     * 校验新建供应商的编码（长度 ≤ 50、合规字符集、禁止保留字 "default"）。
     * 与 {@link #validateProviderConfig} 分离，避免编辑历史存量供应商时被过严的新规则误拦截。
     */
    public void validateNewProviderCode(String providerCode) {
        if (!StringUtils.hasText(providerCode)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "providerCode 不能为空");
        }
        if (providerCode.length() > MAX_NEW_PROVIDER_CODE_LENGTH) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "providerCode 长度不能超过 " + MAX_NEW_PROVIDER_CODE_LENGTH + " 个字符");
        }
        if ("default".equalsIgnoreCase(providerCode)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "providerCode 不能使用保留字 'default'");
        }
        if (!NEW_PROVIDER_CODE_PATTERN.matcher(providerCode).matches()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "providerCode 仅支持小写字母、数字、连字符(-)、下划线(_)或点(.)，且须以字母或数字开头");
        }
    }

    /**
     * 新增或更新 {@link AiProviderConfig} 前执行全量 Fail-Fast 校验。
     */
    public void validateProviderConfig(AiProviderConfig provider) {
        if (provider == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "供应商配置不能为空");
        }
        validateScopeAndOwner(provider.getScope(), provider.getOwnerUserId());

        if (!StringUtils.hasText(provider.getProviderCode())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "providerCode 不能为空");
        }
        if (provider.getProviderCode().length() > MAX_DB_PROVIDER_CODE_LENGTH) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "providerCode 长度不能超过 " + MAX_DB_PROVIDER_CODE_LENGTH + " 个字符");
        }
        if ("default".equalsIgnoreCase(provider.getProviderCode().trim())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "providerCode 不能使用保留字 'default'");
        }
        if (!StringUtils.hasText(provider.getDisplayName())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "displayName 不能为空");
        }
        if (provider.getVendorType() == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "vendorType 不能为空");
        }

        List<AiProtocolAdapter> adapters = validateSupportedAndDefaultProtocols(
                provider.getDefaultProtocol(), provider.getSupportedProtocols());
        validateBaseUrl(provider.getBaseUrl(), provider.getScope(), provider.getSupportedProtocols());

        if (provider.getTimeoutMs() == null || provider.getTimeoutMs() <= 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "timeoutMs 必须为正整数");
        }
        if (provider.getMaxRetries() == null || provider.getMaxRetries() < 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "maxRetries 不能为负数");
        }
        if (provider.isDefaultProvider() && !provider.isEnabled()) {
            throw new BusinessException(ErrorCode.AI_DEFAULT_CANNOT_DISABLE_OR_DELETE,
                    "禁用的供应商不能设为默认供应商");
        }
        AiProviderSnapshot providerSnapshot = JpaAiModelConfigStore.toProviderSnapshot(provider);
        // 触发各已声明协议适配器的专属供应商校验（如必填 apiKey、协议特殊约束等）
        for (AiProtocolAdapter adapter : adapters) {
            if (adapter.descriptor().apiKeyRequired() && !StringUtils.hasText(provider.getApiKeyEncrypted())) {
                throw new BusinessException(ErrorCode.BAD_REQUEST,
                        "协议 '" + adapter.protocol() + "' 必须配置 API Key");
            }
            adapter.validateProvider(providerSnapshot);
        }
    }

    // ==================== 2. 模型配置入库校验 ====================

    /**
     * 新增或更新 {@link AiModel} 前执行全量 Fail-Fast 校验。
     */
    public void validateModelConfig(AiProviderConfig provider, AiModel model) {
        if (provider == null) {
            throw new BusinessException(ErrorCode.PROVIDER_NOT_FOUND, "所属供应商不存在");
        }
        if (model == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "模型配置不能为空");
        }

        validateScopeAndOwner(model.getScope(), model.getOwnerUserId());

        // 跨作用域越权拦截（Service 层第一防线，DB 复合外键第二防线）
        if (model.getScope() != provider.getScope()
                || !Objects.equals(model.getOwnerUserId(), provider.getOwnerUserId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN,
                    "模型与所属供应商的 scope 或归属用户不一致");
        }

        if (!StringUtils.hasText(model.getModelName())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "modelName 不能为空");
        }
        if (!StringUtils.hasText(model.getDisplayName())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "displayName 不能为空");
        }
        if (model.getModelType() == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "modelType 不能为空");
        }

        // EMBEDDING 权限与维度校验
        if (model.getModelType() == AiModelType.EMBEDDING) {
            if (model.getScope() != AiScope.SYSTEM) {
                throw new BusinessException(ErrorCode.FORBIDDEN,
                        "EMBEDDING 模型仅允许 SYSTEM 管理员维护");
            }
            validateEmbeddingDimensions(model.getDefaultParams());
        }

        // 协议归属与能力匹配校验（动态查 AiProtocolRegistry）
        AiProtocolAdapter adapter = validateModelProtocol(provider, model.getApiProtocol(), model.getModelType());

        if (model.getContextWindow() != null && model.getContextWindow() <= 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "contextWindow 必须为正整数");
        }
        if (model.getMaxOutputTokens() != null && model.getMaxOutputTokens() <= 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "maxOutputTokens 必须为正整数");
        }
        if (model.isDefaultModel() && !model.isEnabled()) {
            throw new BusinessException(ErrorCode.AI_DEFAULT_CANNOT_DISABLE_OR_DELETE,
                    "禁用的模型不能设为默认模型");
        }

        // 触发协议适配器的模型级专属校验
        adapter.validateModel(
                JpaAiModelConfigStore.toProviderSnapshot(provider),
                JpaAiModelConfigStore.toModelSnapshot(model));
    }

    // ==================== 3. 用户动态偏好切换校验 ====================

    public void validatePreferenceSwitch(
            Long currentUserId,
            boolean isAdmin,
            AiModelType targetModelType,
            AiProviderConfig provider,
            AiModel model) {
        if (currentUserId == null || currentUserId <= 0) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "无效的用户身份");
        }
        if (targetModelType == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "modelType 不能为空");
        }
        if (targetModelType == AiModelType.EMBEDDING) {
            throw new BusinessException(ErrorCode.FORBIDDEN,
                    "EMBEDDING 模型由系统统一管理，不支持个人偏好切换");
        }
        if (model == null) {
            throw new BusinessException(ErrorCode.AI_MODEL_NOT_FOUND, "目标模型不存在");
        }
        if (provider == null || !Objects.equals(model.getProviderId(), provider.getId())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "目标模型与供应商归属不匹配");
        }
        if (model.getModelType() != targetModelType) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "模型类型不匹配：期望 " + targetModelType + "，实际 " + model.getModelType());
        }

        validateReadable(provider.getScope(), provider.getOwnerUserId(), currentUserId, isAdmin);
        validateReadable(model.getScope(), model.getOwnerUserId(), currentUserId, isAdmin);

        if (!provider.isEnabled()) {
            throw new BusinessException(ErrorCode.AI_MODEL_DISABLED,
                    "供应商 '" + provider.getDisplayName() + "' 已禁用，无法切换");
        }
        if (!model.isEnabled()) {
            throw new BusinessException(ErrorCode.AI_MODEL_DISABLED,
                    "模型 '" + model.getDisplayName() + "' 已禁用，无法切换");
        }
    }

    // ==================== 4. RBAC 读写隔离与防 IDOR ====================

    public void validateReadable(AiScope scope, Long ownerUserId, Long currentUserId, boolean isAdmin) {
        if (scope == AiScope.SYSTEM) {
            if (!isAdmin) {
                throw new BusinessException(ErrorCode.FORBIDDEN, "无权访问系统级 AI 配置");
            }
            return;
        }
        if (currentUserId == null || !Objects.equals(ownerUserId, currentUserId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权访问该私有 AI 配置");
        }
    }

    public void validateWritable(AiScope scope, Long ownerUserId, Long currentUserId, boolean isAdmin) {
        if (scope == AiScope.SYSTEM) {
            if (!isAdmin) {
                throw new BusinessException(ErrorCode.FORBIDDEN, "仅管理员可维护 SYSTEM 级 AI 配置");
            }
            return;
        }
        if (currentUserId == null || !Objects.equals(ownerUserId, currentUserId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权修改他人的私有 AI 配置");
        }
    }

    // ==================== 5. 删除与禁用保护 ====================

    public void validateProviderDeletable(AiProviderConfig provider, long associatedModelCount) {
        if (provider.isDefaultProvider()) {
            throw new BusinessException(ErrorCode.PROVIDER_DEFAULT_CANNOT_DELETE,
                    "默认供应商不可直接删除，请先切换默认供应商");
        }
        if (associatedModelCount > 0) {
            throw new BusinessException(ErrorCode.AI_PROVIDER_HAS_MODELS,
                    "该供应商下仍关联 " + associatedModelCount + " 个模型，请先清理模型后再删除");
        }
    }

    public void validateProviderDisableable(AiProviderConfig provider) {
        if (provider.isDefaultProvider()) {
            throw new BusinessException(ErrorCode.AI_DEFAULT_CANNOT_DISABLE_OR_DELETE,
                    "默认供应商不可禁用，请先切换默认供应商");
        }
    }

    public void validateModelDeletableOrDisableable(AiModel model) {
        if (model.isDefaultModel()) {
            throw new BusinessException(ErrorCode.AI_DEFAULT_CANNOT_DISABLE_OR_DELETE,
                    "默认模型不可禁用或删除，请先切换同类型的默认模型");
        }
    }

    // ==================== 6. Base URL 边界与分级 SSRF 校验 ====================

    public void validateBaseUrl(String rawBaseUrl, AiScope scope, List<String> supportedProtocols) {
        if (!StringUtils.hasText(rawBaseUrl)) {
            throw new BusinessException(ErrorCode.AI_INVALID_BASE_URL, "baseUrl 不能为空");
        }

        String trimmed = rawBaseUrl.trim();
        URI uri;
        try {
            uri = new URI(trimmed);
        } catch (URISyntaxException e) {
            throw new BusinessException(ErrorCode.AI_INVALID_BASE_URL,
                    "baseUrl 格式非法: " + e.getMessage());
        }

        Set<String> allowedSchemes = resolveAllowedSchemes(supportedProtocols);
        String scheme = uri.getScheme();
        if (scheme == null || !allowedSchemes.contains(scheme.toLowerCase(Locale.ROOT))) {
            String supportedDisplay = allowedSchemes.stream().sorted().collect(java.util.stream.Collectors.joining(" / "));
            throw new BusinessException(ErrorCode.AI_INVALID_BASE_URL,
                    "baseUrl 仅支持 " + supportedDisplay + " 协议");
        }
        if (!StringUtils.hasText(uri.getHost())) {
            throw new BusinessException(ErrorCode.AI_INVALID_BASE_URL, "baseUrl 缺少合法的主机名");
        }
        if (uri.getRawUserInfo() != null) {
            throw new BusinessException(ErrorCode.AI_INVALID_BASE_URL,
                    "baseUrl 不允许包含用户信息片段");
        }
        if (uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw new BusinessException(ErrorCode.AI_INVALID_BASE_URL,
                    "baseUrl 不允许携带查询参数或锚点");
        }

        String normalizedPath = stripTrailingSlashes(uri.getPath()).toLowerCase(Locale.ROOT);
        for (String suffix : FORBIDDEN_ENDPOINT_SUFFIXES) {
            if (normalizedPath.endsWith(suffix)) {
                throw new BusinessException(ErrorCode.AI_INVALID_BASE_URL,
                        "baseUrl 不应包含具体端点路径 '" + suffix + "'，请填写到版本前缀即可");
            }
        }

        if (supportedProtocols != null
                && !supportedProtocols.isEmpty()
                && OLLAMA_NATIVE_PROTOCOLS.containsAll(supportedProtocols)
                && normalizedPath.endsWith("/v1")) {
            throw new BusinessException(ErrorCode.AI_INVALID_BASE_URL,
                    "Ollama 原生协议的 baseUrl 不应包含 /v1 后缀（如 http://localhost:11434）");
        }

        if (scope == AiScope.USER) {
            validateExternalHost(uri.getHost());
        }
    }

    /**
     * 计算供应商声明的所有协议允许的 URL Scheme 交集；未匹配到已注册协议时回落默认 http/https。
     * 若混配了不兼容 Scheme（如同时选了 http 文本协议与 ws 语音协议），交集为空直接拦截。
     */
    private Set<String> resolveAllowedSchemes(List<String> supportedProtocols) {
        if (supportedProtocols == null || supportedProtocols.isEmpty()) {
            return ProtocolDescriptor.HTTP_SCHEMES;
        }
        Set<String> intersection = null;
        for (String protocol : supportedProtocols) {
            Optional<AiProtocolAdapter> adapterOpt = protocolRegistry.find(protocol);
            if (adapterOpt.isEmpty()) {
                continue;
            }
            Set<String> schemes = adapterOpt.get().descriptor().allowedSchemes();
            if (intersection == null) {
                intersection = new LinkedHashSet<>(schemes);
            } else {
                intersection.retainAll(schemes);
            }
        }
        if (intersection == null) {
            return ProtocolDescriptor.HTTP_SCHEMES;
        }
        if (intersection.isEmpty()) {
            throw new BusinessException(ErrorCode.AI_INVALID_BASE_URL,
                    "所选协议要求的 URL Scheme 存在冲突（如 http/https 与 ws/wss 不能共用同一 baseUrl），请拆分为独立供应商");
        }
        return intersection;
    }

    // ==================== 内部辅助方法 ====================

    public void validateScopeAndOwner(AiScope scope, Long ownerUserId) {
        if (scope == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "scope 不能为空");
        }
        if (scope == AiScope.SYSTEM && ownerUserId != null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "SYSTEM 作用域的 ownerUserId 必须为空");
        }
        if (scope == AiScope.USER && (ownerUserId == null || ownerUserId <= 0)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "USER 作用域必须指定大于 0 的 ownerUserId");
        }
    }

    /**
     * 验证支持的协议和默认协议是否匹配，并返回已注册的协议适配器列表。
     */
    private List<AiProtocolAdapter> validateSupportedAndDefaultProtocols(
            String defaultProtocol, List<String> supportedProtocols) {
        if (supportedProtocols == null || supportedProtocols.isEmpty()) {
            throw new BusinessException(ErrorCode.AI_PROTOCOL_MISMATCH,
                    "supportedProtocols 至少需要配置一个协议");
        }
        List<AiProtocolAdapter> resolvedAdapters = new ArrayList<>(supportedProtocols.size());
        for (String protocol : supportedProtocols) {
            resolvedAdapters.add(requireRegisteredAdapter(protocol));
        }
        if (!StringUtils.hasText(defaultProtocol)) {
            throw new BusinessException(ErrorCode.AI_PROTOCOL_MISMATCH, "defaultProtocol 不能为空");
        }
        requireRegisteredAdapter(defaultProtocol);
        if (!supportedProtocols.contains(defaultProtocol)) {
            throw new BusinessException(ErrorCode.AI_PROTOCOL_MISMATCH,
                    "defaultProtocol '" + defaultProtocol + "' 必须包含在 supportedProtocols 中");
        }
        return resolvedAdapters;
    }

    private AiProtocolAdapter validateModelProtocol(
            AiProviderConfig provider,
            String explicitModelProtocol,
            AiModelType modelType) {
        String effectiveProtocol;
        if (StringUtils.hasText(explicitModelProtocol)) {
            effectiveProtocol = explicitModelProtocol.trim();
            if (provider.getSupportedProtocols() == null
                    || !provider.getSupportedProtocols().contains(effectiveProtocol)) {
                throw new BusinessException(ErrorCode.AI_PROTOCOL_MISMATCH,
                        "协议 '" + effectiveProtocol + "' 不在供应商支持的协议列表中");
            }
        } else {
            effectiveProtocol = provider.getDefaultProtocol();
        }

        AiProtocolAdapter adapter = requireRegisteredAdapter(effectiveProtocol);
        if (!adapter.descriptor().supportedModelTypes().contains(modelType)) {
            throw new BusinessException(ErrorCode.AI_PROTOCOL_MISMATCH,
                    "协议 '" + adapter.protocol() + "' 不支持模型类型 '" + modelType.name() + "'");
        }
        return adapter;
    }

    private AiProtocolAdapter requireRegisteredAdapter(String protocol) {
        if (!StringUtils.hasText(protocol)) {
            throw new BusinessException(ErrorCode.AI_PROTOCOL_MISMATCH, "协议名称不能为空");
        }
        return protocolRegistry.getRequired(protocol.trim());
    }

    /**
     * 获取当前系统配置的全局 Embedding 期望维度（批量导入向量模型时自动补齐）。
     */
    public Integer expectedEmbeddingDimensions() {
        return aiProviderProperties != null && aiProviderProperties.getEmbeddingDimensions() != null
                ? aiProviderProperties.getEmbeddingDimensions()
                : 1024;
    }

    private void validateEmbeddingDimensions(Map<String, Object> defaultParams) {
        if (defaultParams == null || !defaultParams.containsKey("dimensions")) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "EMBEDDING 模型必须在 defaultParams 中配置正整数 dimensions");
        }
        Integer dimensions = parsePositiveInt(defaultParams.get("dimensions"));
        if (dimensions == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "EMBEDDING 模型的 defaultParams.dimensions 必须为正整数");
        }
        Integer expectedDimensions = aiProviderProperties != null
                ? aiProviderProperties.getEmbeddingDimensions()
                : null;
        if (expectedDimensions != null && expectedDimensions > 0 && !expectedDimensions.equals(dimensions)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "EMBEDDING 维度 (" + dimensions + ") 与向量库固定维度 (" + expectedDimensions + ") 不兼容");
        }
    }

    private Integer parsePositiveInt(Object raw) {
        switch (raw) {
            case null -> {
                return null;
            }
            case Integer i -> {
                return i > 0 ? i : null;
            }
            case Long l -> {
                return (l > 0 && l <= Integer.MAX_VALUE) ? l.intValue() : null;
            }
            case Number n -> {
                double d = n.doubleValue();
                if (d > 0 && d == Math.rint(d) && d <= Integer.MAX_VALUE) {
                    return (int) d;
                }
                return null;
            }
            case String s when StringUtils.hasText(s) -> {
                try {
                    int parsed = Integer.parseInt(s.trim());
                    return parsed > 0 ? parsed : null;
                } catch (NumberFormatException ignored) {
                    return null;
                }
            }
            default -> {
            }
        }
        return null;
    }

    private void validateExternalHost(String host) {
        InetAddress[] addresses;
        try {
            addresses = dnsResolver.resolveAll(host);
        } catch (UnknownHostException e) {
            throw new BusinessException(ErrorCode.AI_INVALID_BASE_URL,
                    "无法解析 baseUrl 主机名: " + host);
        }
        if (addresses == null || addresses.length == 0) {
            throw new BusinessException(ErrorCode.AI_INVALID_BASE_URL,
                    "无法解析 baseUrl 主机名: " + host);
        }
        for (InetAddress address : addresses) {
            if (isNonPublicAddress(address)) {
                throw new BusinessException(ErrorCode.AI_INVALID_BASE_URL,
                        "USER 作用域禁止访问回环、内网或保留网段地址: " + host);
            }
        }
    }

    private boolean isNonPublicAddress(InetAddress addr) {
        if (addr.isAnyLocalAddress()
                || addr.isLoopbackAddress()
                || addr.isLinkLocalAddress()
                || addr.isSiteLocalAddress()
                || addr.isMulticastAddress()) {
            return true;
        }
        byte[] bytes = addr.getAddress();
        if (bytes.length == 4) {
            return isNonPublicIpv4(bytes, 0);
        }
        if (bytes.length == 16) {
            int b0 = bytes[0] & 0xFF;
            int b1 = bytes[1] & 0xFF;
            if ((b0 & 0xFE) == 0xFC) {
                return true;
            }
            if (b0 == 0xFE && (b1 & 0xC0) == 0x80) {
                return true;
            }
            if (isIpv4MappedIpv6(bytes)) {
                return isNonPublicIpv4(bytes, 12);
            }
        }
        return false;
    }

    private boolean isNonPublicIpv4(byte[] bytes, int offset) {
        int b0 = bytes[offset] & 0xFF;
        int b1 = bytes[offset + 1] & 0xFF;
        int b2 = bytes[offset + 2] & 0xFF;

        if (b0 == 0) {
            return true;
        }
        if (b0 == 10) {
            return true;
        }
        if (b0 == 100 && (b1 & 0xC0) == 64) {
            return true;
        }
        if (b0 == 127) {
            return true;
        }
        if (b0 == 169 && b1 == 254) {
            return true;
        }
        if (b0 == 172 && (b1 & 0xF0) == 16) {
            return true;
        }
        if (b0 == 192 && b1 == 0 && b2 == 0) {
            return true;
        }
        if (b0 == 192 && b1 == 168) {
            return true;
        }
        if (b0 == 198 && (b1 & 0xFE) == 18) {
            return true;
        }
        return b0 >= 224;
    }

    private boolean isIpv4MappedIpv6(byte[] bytes) {
        for (int i = 0; i < 10; i++) {
            if (bytes[i] != 0) {
                return false;
            }
        }
        return (bytes[10] & 0xFF) == 0xFF && (bytes[11] & 0xFF) == 0xFF;
    }

    private String stripTrailingSlashes(String path) {
        if (path == null || path.isEmpty()) {
            return "";
        }
        int end = path.length();
        while (end > 0 && path.charAt(end - 1) == '/') {
            end--;
        }
        return path.substring(0, end);
    }

    @FunctionalInterface
    interface DnsResolver {
        InetAddress[] resolveAll(String host) throws UnknownHostException;
    }
}
