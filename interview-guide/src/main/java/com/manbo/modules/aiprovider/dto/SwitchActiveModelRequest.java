package com.manbo.modules.aiprovider.dto;

import com.manbo.modules.aiprovider.model.AiModelType;
import jakarta.validation.constraints.NotNull;

public record SwitchActiveModelRequest(
        @NotNull(message = "modelType 不能为空")
        AiModelType modelType,
        String scene,
        @NotNull(message = "modelId 不能为空")
        Long modelId
) {
}
