package com.manbo.modules.aiprovider.dto;

import com.manbo.modules.aiprovider.model.AiProviderConfig;
import com.manbo.modules.aiprovider.model.AiVendorType;

import java.util.List;
import java.util.Map;

public record UpdateProviderConfigRequest(
        String displayName,
        AiVendorType vendorType,
        String baseUrl,
        /* 非空时替换密钥并同步刷新脱敏掩码；null 表示保持原密钥不变 */
        String apiKey,
        /* true 时显式清空已保存密钥（如切到无鉴权本地 Ollama） */
        Boolean clearApiKey,
        String defaultProtocol,
        List<String> supportedProtocols,
        Map<String, AiProviderConfig.ProtocolEndpointConfig> protocolConfigs,
        Map<String, String> extraHeaders,
        Map<String, Object> extraConfig,
        Integer timeoutMs,
        Short maxRetries,
        Boolean enabled,
        Integer priority
) {
}
