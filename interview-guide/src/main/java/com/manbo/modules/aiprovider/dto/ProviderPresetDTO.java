package com.manbo.modules.aiprovider.dto;

import com.manbo.infrastructure.ai.model.AiModelType;
import com.manbo.infrastructure.ai.model.AiVendorType;
import lombok.Builder;

import java.util.List;
import java.util.Map;

/**
 * 供应商预设模板元数据（供 GET /api/ai/provider-presets 驱动前端极简接入表单）。
 */
@Builder
public record ProviderPresetDTO(
        String presetId,
        boolean official,
        AiVendorType vendorType,
        String displayName,
        String description,
        String defaultBaseUrl,
        String defaultProtocol,
        List<String> supportedProtocols,
        boolean apiKeyRequired,
        boolean systemOnly,
        boolean supportsRemoteDiscovery,
        List<PresetModelItem> presetModels
) {
    @Builder
    public record PresetModelItem(
            String modelName,
            String displayName,
            AiModelType modelType,
            String apiProtocol,
            Integer contextWindow,
            Integer maxOutputTokens,
            Map<String, Object> defaultParams
    ) {
    }
}
