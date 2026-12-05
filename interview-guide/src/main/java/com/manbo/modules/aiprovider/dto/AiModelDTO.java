package com.manbo.modules.aiprovider.dto;

import com.manbo.infrastructure.ai.model.AiModelType;
import com.manbo.infrastructure.ai.model.AiScope;
import lombok.Builder;

import java.time.OffsetDateTime;
import java.util.Map;

@Builder
public record AiModelDTO(
        Long id,
        Long providerId,
        AiScope scope,
        Long ownerUserId,
        String modelName,
        String displayName,
        AiModelType modelType,
        String apiProtocol,
        String effectiveProtocol,
        Integer contextWindow,
        Integer maxOutputTokens,
        Map<String, Object> capabilities,
        Map<String, Object> defaultParams,
        boolean enabled,
        boolean defaultModel,
        Integer priority,
        Long version,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
) {
}
