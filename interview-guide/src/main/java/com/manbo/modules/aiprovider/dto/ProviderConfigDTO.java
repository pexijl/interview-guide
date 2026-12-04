package com.manbo.modules.aiprovider.dto;

import com.manbo.modules.aiprovider.model.AiProviderConfig;
import com.manbo.modules.aiprovider.model.AiScope;
import com.manbo.modules.aiprovider.model.AiVendorType;
import com.manbo.modules.aiprovider.model.ProviderTestStatus;
import lombok.Builder;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

@Builder
public record ProviderConfigDTO(
        Long id,
        AiScope scope,
        Long ownerUserId,
        String providerCode,
        String displayName,
        AiVendorType vendorType,
        String baseUrl,
        String apiKeyMask,
        boolean hasApiKey,
        String defaultProtocol,
        List<String> supportedProtocols,
        Map<String, AiProviderConfig.ProtocolEndpointConfig> protocolConfigs,
        Map<String, String> extraHeaders,
        Map<String, Object> extraConfig,
        Integer timeoutMs,
        Short maxRetries,
        boolean enabled,
        boolean defaultProvider,
        Integer priority,
        OffsetDateTime lastTestedAt,
        ProviderTestStatus lastTestStatus,
        Long version,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
) {
}
