package com.manbo.infrastructure.ai.port;

import com.manbo.infrastructure.ai.model.AiScope;
import com.manbo.infrastructure.ai.model.AiVendorType;
import com.manbo.infrastructure.ai.model.ProtocolEndpointConfig;
import lombok.Builder;

import java.util.List;
import java.util.Map;

/**
 * AI 供应商配置只读快照（与 JPA 实体解耦）。
 */
@Builder
public record AiProviderSnapshot(
        Long id,
        AiScope scope,
        Long ownerUserId,
        Long ownerKey,
        String providerCode,
        String displayName,
        AiVendorType vendorType,
        String baseUrl,
        String apiKeyEncrypted,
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
        Long version
) {
}
