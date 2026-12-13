package com.manbo.modules.aiprovider.dto;

import com.manbo.infrastructure.ai.model.AiScope;
import com.manbo.infrastructure.ai.model.AiVendorType;
import com.manbo.infrastructure.ai.model.ProtocolEndpointConfig;

import java.util.List;
import java.util.Map;

/**
 * 创建 AI 供应商请求：
 * <ul>
 *   <li>官方预设模式：传 {@code presetId} + {@code apiKey} 即可，{@code providerCode} / {@code displayName} /
 *       {@code vendorType} / {@code baseUrl} / 协议列表均由后端按预设自动补全；</li>
 *   <li>自定义模式：传 {@code presetId="custom"}（或留空）+ {@code displayName} + {@code baseUrl} +
 *       {@code apiStyle}（或显式协议列表）。</li>
 * </ul>
 */
public record CreateProviderConfigRequest(
        AiScope scope,
        String presetId,
        String apiStyle,
        String providerCode,
        String displayName,
        AiVendorType vendorType,
        String baseUrl,
        String apiKey,
        String defaultProtocol,
        List<String> supportedProtocols,
        Map<String, ProtocolEndpointConfig> protocolConfigs,
        Map<String, String> extraHeaders,
        Map<String, Object> extraConfig,
        Integer timeoutMs,
        Short maxRetries,
        Boolean enabled,
        Boolean defaultProvider,
        Integer priority
) {
}
