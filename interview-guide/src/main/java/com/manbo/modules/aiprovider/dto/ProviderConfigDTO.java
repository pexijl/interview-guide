package com.manbo.modules.aiprovider.dto;

import com.manbo.infrastructure.ai.model.AiScope;
import com.manbo.infrastructure.ai.model.AiVendorType;
import com.manbo.infrastructure.ai.model.ProviderTestStatus;
import com.manbo.infrastructure.ai.model.ProtocolEndpointConfig;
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
        Map<String, ProtocolEndpointConfig> protocolConfigs,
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
