package com.manbo.modules.aiprovider.dto;

import com.manbo.modules.aiprovider.model.AiProviderConfig;
import com.manbo.modules.aiprovider.model.AiScope;
import com.manbo.modules.aiprovider.model.AiVendorType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.util.List;
import java.util.Map;

public record CreateProviderConfigRequest(
        AiScope scope,
        @NotBlank(message = "providerCode 不能为空")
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
        Map<String, AiProviderConfig.ProtocolEndpointConfig> protocolConfigs,
        Map<String, String> extraHeaders,
        Map<String, Object> extraConfig,
        Integer timeoutMs,
        Short maxRetries,
        Boolean enabled,
        Boolean defaultProvider,
        Integer priority
) {
}
