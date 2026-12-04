package com.manbo.infrastructure.ai.runtime;

import com.manbo.modules.aiprovider.model.AiModelType;
import com.manbo.modules.aiprovider.model.AiScope;
import com.manbo.modules.aiprovider.model.AiVendorType;
import lombok.Builder;

import java.util.Map;

/**
 * AiConfigResolver 解析完成后的不可变运行时快照。
 *
 * <p>同时服务于数据面（AiClientFactory 构建客户端）与控制面（探活），确保两边 URL、Header 与解密行为完全一致。
 */
@Builder
public record ResolvedAiConfig(
        Long modelId,
        Long providerId,
        AiScope scope,
        AiVendorType vendorType,
        String effectiveProtocol,
        String baseUrl,
        String endpointPath,
        String modelName,
        AiModelType modelType,
        String decryptedApiKey,
        Map<String, String> mergedHeaders,
        Map<String, Object> mergedParams,
        Map<String, Object> extraConfig,
        int timeoutMs,
        int maxRetries,
        String configVersion
) {
    public ResolvedAiConfig {
        mergedHeaders = mergedHeaders == null ? Map.of() : Map.copyOf(mergedHeaders);
        mergedParams = mergedParams == null ? Map.of() : Map.copyOf(mergedParams);
        extraConfig = extraConfig == null ? Map.of() : Map.copyOf(extraConfig);
        if (timeoutMs <= 0) {
            timeoutMs = 30_000;
        }
        if (maxRetries < 0) {
            maxRetries = 0;
        }
    }
}
