package com.manbo.modules.aiprovider.dto;

import lombok.Builder;

import java.util.List;

@Builder
public record BatchCreateModelsResultDTO(
        List<AiModelDTO> created,
        int createdCount,
        int skippedCount
) {
}
