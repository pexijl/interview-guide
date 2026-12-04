package com.manbo.modules.aiprovider.dto;

import com.manbo.modules.aiprovider.model.AiModelType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.util.Map;

public record CreateAiModelRequest(
        @NotNull(message = "providerId 不能为空")
        Long providerId,
        @NotBlank(message = "modelName 不能为空")
        String modelName,
        @NotBlank(message = "displayName 不能为空")
        String displayName,
        @NotNull(message = "modelType 不能为空")
        AiModelType modelType,
        String apiProtocol,
        Integer contextWindow,
        Integer maxOutputTokens,
        Map<String, Object> capabilities,
        Map<String, Object> defaultParams,
        Boolean enabled,
        Boolean defaultModel,
        Integer priority
) {
}
