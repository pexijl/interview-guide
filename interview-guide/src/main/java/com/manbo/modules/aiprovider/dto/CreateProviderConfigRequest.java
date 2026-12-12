package com.manbo.modules.aiprovider.dto;

import com.manbo.infrastructure.ai.model.AiScope;
import com.manbo.infrastructure.ai.model.AiVendorType;
import com.manbo.infrastructure.ai.model.ProtocolEndpointConfig;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.util.List;
import java.util.Map;

public record CreateProviderConfigRequest(
        AiScope scope,
        /* 可选：留空时由后端自动生成稳定且唯一的编码；显式传入时需符合规范且同作用域唯一 */
        String providerCode,
        @NotBlank(message = "displayName 不能为空")
        String displayName,
        @NotNull(message = "vendorType 不能为空")
        AiVendorType vendorType,
        @NotBlank(message = "baseUrl 不能为空")
        String baseUrl,
        String apiKey,
        @NotBlank(message = "defaultProtocol 不能为空")
        String defaultProtocol,
        @NotEmpty(message = "supportedProtocols 不能为空")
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
