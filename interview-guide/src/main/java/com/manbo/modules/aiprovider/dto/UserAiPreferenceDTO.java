package com.manbo.modules.aiprovider.dto;

import com.manbo.modules.aiprovider.model.AiModelType;
import lombok.Builder;

import java.time.OffsetDateTime;

@Builder
public record UserAiPreferenceDTO(
        Long id,
        Long userId,
        AiModelType modelType,
        String scene,
        Long providerId,
        Long modelId,
        OffsetDateTime updatedAt
) {
}
