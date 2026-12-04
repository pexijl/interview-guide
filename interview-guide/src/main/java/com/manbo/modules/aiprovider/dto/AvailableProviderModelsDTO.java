package com.manbo.modules.aiprovider.dto;

import com.manbo.modules.aiprovider.model.AiModelType;
import com.manbo.modules.aiprovider.model.AiScope;
import com.manbo.modules.aiprovider.model.AiVendorType;
import lombok.Builder;

import java.util.List;
import java.util.Map;

@Builder
public record AvailableProviderModelsDTO(
        Long providerId,
        String providerCode,
        String displayName,
        AiVendorType vendorType,
        AiScope scope,
        List<AvailableModelItem> models
) {
    @Builder
    public record AvailableModelItem(
            Long modelId,
            String modelName,
            String displayName,
            AiModelType modelType,
            String effectiveProtocol,
            AiScope scope,
            Integer contextWindow,
            Integer maxOutputTokens,
            Map<String, Object> capabilities,
            boolean defaultModel,
            boolean active
    ) {
    }
}
