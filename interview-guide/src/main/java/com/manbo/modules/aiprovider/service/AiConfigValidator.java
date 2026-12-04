package com.manbo.modules.aiprovider.service;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.infrastructure.config.AiProviderProperties;
import com.manbo.modules.aiprovider.model.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.*;

/**
 * AI 三表配置统一 Fail-Fast 校验器
 */
@Component
public class AiConfigValidator {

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
            "/api/generate"
    );

    /**
     * Ollama 原生端点协议集合（约定 base_url 不应带 /v1）。
     */
    private static final Set<String> OLLAMA_NATIVE_PROTOCOLS = Set.of(
            AiProtocol.OLLAMA_CHAT.name(),
            AiProtocol.OLLAMA_EMBED.name()
    );

    /**
     * 协议与支持模型类型的静态映射（P2 落地 AiProtocolRegistry 后可替换为动态注册表查询）。
     */
    private static final Map<AiProtocol, Set<AiModelType>> PROTOCOL_SUPPORTED_TYPES;

    static {
        Map<AiProtocol, Set<AiModelType>> map = new EnumMap<>(AiProtocol.class);
        map.put(AiProtocol.OPENAI_CHAT_COMPLETIONS, Set.of(AiModelType.CHAT));
        map.put(AiProtocol.OPENAI_RESPONSES, Set.of(AiModelType.CHAT));
        map.put(AiProtocol.OPENAI_EMBEDDINGS, Set.of(AiModelType.EMBEDDING));
        map.put(AiProtocol.ANTHROPIC_MESSAGES, Set.of(AiModelType.CHAT));
        map.put(AiProtocol.OLLAMA_CHAT, Set.of(AiModelType.CHAT));
        map.put(AiProtocol.OLLAMA_EMBED, Set.of(AiModelType.EMBEDDING));
        PROTOCOL_SUPPORTED_TYPES = Map.copyOf(map);
    }

    private final AiProviderProperties aiProviderProperties;
    private final DnsResolver dnsResolver;

    @Autowired
    public AiConfigValidator(AiProviderProperties aiProviderProperties) {
        this(aiProviderProperties, InetAddress::getAllByName);
    }

    /**
     * 包级构造器，便于单元测试注入 Mock DNS 解析器以稳定覆盖 SSRF 分支。
     */
    AiConfigValidator(AiProviderProperties aiProviderProperties, DnsResolver dnsResolver) {
        this.aiProviderProperties = aiProviderProperties;
        this.dnsResolver = Objects.requireNonNull(dnsResolver, "dnsResolver must not be null");
    }

    // ==================== 1. 供应商配置入库校验 ====================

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
        if (!StringUtils.hasText(provider.getDisplayName())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "displayName 不能为空");
        }
        if (provider.getVendorType() == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "vendorType 不能为空");
        }

        validateSupportedAndDefaultProtocols(provider.getDefaultProtocol(), provider.getSupportedProtocols());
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

        // 协议归属与能力匹配校验
        validateModelProtocol(provider, model.getApiProtocol(), model.getModelType());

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
    }

    // ==================== 3. 用户动态偏好切换校验 ====================

    /**
     * 写入 {@code user_ai_preferences} 前执行可见性、归属一致性与启用态校验。
     */
    public void validatePreferenceSwitch(
            Long currentUserId,
            AiModelType targetModelType,
            AiProviderConfig provider,
            AiModel model) {
        if (currentUserId == null || currentUserId < 0) {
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

        validateReadable(provider.getScope(), provider.getOwnerUserId(), currentUserId);
        validateReadable(model.getScope(), model.getOwnerUserId(), currentUserId);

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

    /**
     * 校验资源对当前用户是否可读/可调用（SYSTEM 均可见，USER 仅本人可见）。
     */
    public void validateReadable(AiScope scope, Long ownerUserId, Long currentUserId) {
        if (scope == AiScope.SYSTEM) {
            return;
        }
        if (currentUserId == null || !Objects.equals(ownerUserId, currentUserId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权访问该私有 AI 配置");
        }
    }

    /**
     * 校验当前用户是否有权修改/删除/探测指定配置（SYSTEM 仅管理员，USER 仅本人）。
     */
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

    /**
     * 校验供应商是否允许删除。
     *
     * @param provider              待删除的供应商配置实体
     * @param associatedModelCount  该供应商当前关联的 AI 模型数量
     * @throws BusinessException 当供应商为默认供应商，或仍有关联模型时抛出
     */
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

    /**
     * 校验供应商是否允许禁用。
     */
    public void validateProviderDisableable(AiProviderConfig provider) {
        if (provider.isDefaultProvider()) {
            throw new BusinessException(ErrorCode.AI_DEFAULT_CANNOT_DISABLE_OR_DELETE,
                    "默认供应商不可禁用，请先切换默认供应商");
        }
    }

    /**
     * 校验模型是否允许删除或禁用。
     */
    public void validateModelDeletableOrDisableable(AiModel model) {
        if (model.isDefaultModel()) {
            throw new BusinessException(ErrorCode.AI_DEFAULT_CANNOT_DISABLE_OR_DELETE,
                    "默认模型不可禁用或删除，请先切换同类型的默认模型");
        }
    }

    // ==================== 6. Base URL 边界与分级 SSRF 校验 ====================

    /**
     * 校验 base_url 格式、端点路径边界，以及按 scope 分级的 SSRF 防护。
     */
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

        String scheme = uri.getScheme();
        if (scheme == null
                || (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))) {
            throw new BusinessException(ErrorCode.AI_INVALID_BASE_URL,
                    "baseUrl 仅支持 http 或 https 协议");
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

        // 校验不能包含具体端点后缀
        String normalizedPath = stripTrailingSlashes(uri.getPath()).toLowerCase(Locale.ROOT);
        for (String suffix : FORBIDDEN_ENDPOINT_SUFFIXES) {
            if (normalizedPath.endsWith(suffix)) {
                throw new BusinessException(ErrorCode.AI_INVALID_BASE_URL,
                        "baseUrl 不应包含具体端点路径 '" + suffix + "'，请填写到版本前缀即可");
            }
        }

        // 纯 Ollama 原生协议约定不带 /v1
        if (supportedProtocols != null
                && !supportedProtocols.isEmpty()
                && OLLAMA_NATIVE_PROTOCOLS.containsAll(supportedProtocols)
                && normalizedPath.endsWith("/v1")) {
            throw new BusinessException(ErrorCode.AI_INVALID_BASE_URL,
                    "Ollama 原生协议的 baseUrl 不应包含 /v1 后缀（如 http://localhost:11434）");
        }

        // 分级 SSRF 防护：SYSTEM 允许本地/内网（兼容 Ollama），USER 强制拦截所有非公网地址
        if (scope == AiScope.USER) {
            validateExternalHost(uri.getHost());
        }
    }

    // ==================== 内部辅助方法 ====================

    /**
     * 校验 AI 配置的作用域（scope）与所有者（ownerUserId）的业务合法性。
     *
     * <p>校验规则如下：
     * <ul>
     *   <li>scope 不能为空</li>
     *   <li>SYSTEM 作用域：ownerUserId 必须为 null（表示全局共享，不归属特定用户）</li>
     *   <li>USER 作用域：ownerUserId 必须非空且大于 0（表示归属特定用户）</li>
     * </ul>
     *
     * @param scope       作用域类型，如 SYSTEM（系统级）或 USER（用户级）
     * @param ownerUserId 所有者用户ID，SYSTEM 作用域下应为 null，USER 作用域下必须大于 0
     * @throws BusinessException 当 scope 为空，或 scope 与 ownerUserId 的组合不符合业务规则时抛出
     */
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

    private void validateSupportedAndDefaultProtocols(String defaultProtocol, List<String> supportedProtocols) {
        if (supportedProtocols == null || supportedProtocols.isEmpty()) {
            throw new BusinessException(ErrorCode.AI_PROTOCOL_MISMATCH,
                    "supportedProtocols 至少需要配置一个协议");
        }
        for (String protocol : supportedProtocols) {
            parseKnownProtocol(protocol);
        }
        if (!StringUtils.hasText(defaultProtocol)) {
            throw new BusinessException(ErrorCode.AI_PROTOCOL_MISMATCH, "defaultProtocol 不能为空");
        }
        parseKnownProtocol(defaultProtocol);
        if (!supportedProtocols.contains(defaultProtocol)) {
            throw new BusinessException(ErrorCode.AI_PROTOCOL_MISMATCH,
                    "defaultProtocol '" + defaultProtocol + "' 必须包含在 supportedProtocols 中");
        }
    }

    private void validateModelProtocol(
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

        AiProtocol parsed = parseKnownProtocol(effectiveProtocol);
        Set<AiModelType> supportedTypes = PROTOCOL_SUPPORTED_TYPES.getOrDefault(parsed, Set.of());
        if (!supportedTypes.contains(modelType)) {
            throw new BusinessException(ErrorCode.AI_PROTOCOL_MISMATCH,
                    "协议 '" + parsed.name() + "' 不支持模型类型 '" + modelType.name() + "'");
        }
    }

    private AiProtocol parseKnownProtocol(String protocol) {
        if (!StringUtils.hasText(protocol)) {
            throw new BusinessException(ErrorCode.AI_PROTOCOL_MISMATCH, "协议名称不能为空");
        }
        try {
            return AiProtocol.valueOf(protocol.trim());
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ErrorCode.AI_PROTOCOL_MISMATCH,
                    "不支持或未注册的协议: '" + protocol + "'");
        }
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

    /**
     * 判断 IP 是否属于非公网地址（Loopback / Link-Local / RFC1918 / CGNAT / IPv6 ULA / Multicast / 保留段）。
     */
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
            // fc00::/7 (IPv6 Unique Local Address)
            if ((b0 & 0xFE) == 0xFC) {
                return true;
            }
            // fe80::/10 (IPv6 Link-Local)
            if (b0 == 0xFE && (b1 & 0xC0) == 0x80) {
                return true;
            }
            // ::ffff:0:0/96 (IPv4-mapped IPv6)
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
            return true; // 0.0.0.0/8
        }
        if (b0 == 10) {
            return true; // 10.0.0.0/8 (RFC1918)
        }
        if (b0 == 100 && (b1 & 0xC0) == 64) {
            return true; // 100.64.0.0/10 (CGNAT RFC6598)
        }
        if (b0 == 127) {
            return true; // 127.0.0.0/8 (Loopback)
        }
        if (b0 == 169 && b1 == 254) {
            return true; // 169.254.0.0/16 (Link-Local / Cloud Metadata)
        }
        if (b0 == 172 && (b1 & 0xF0) == 16) {
            return true; // 172.16.0.0/12 (RFC1918)
        }
        if (b0 == 192 && b1 == 0 && b2 == 0) {
            return true; // 192.0.0.0/24 (IETF Protocol Assignments)
        }
        if (b0 == 192 && b1 == 168) {
            return true; // 192.168.0.0/16 (RFC1918)
        }
        if (b0 == 198 && (b1 & 0xFE) == 18) {
            return true; // 198.18.0.0/15 (Benchmarking)
        }
        return b0 >= 224; // 224.0.0.0/4 (Multicast) & 240.0.0.0/4 (Reserved / Broadcast)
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
