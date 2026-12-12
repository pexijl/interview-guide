package com.manbo.modules.aiprovider.dto;

import com.manbo.infrastructure.ai.model.AiModelType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.util.List;
import java.util.Map;

public record BatchCreateModelsRequest(
        @NotEmpty(message = "请至少选择一个模型")
        List<@Valid Item> models
) {
    public record Item(
            @NotBlank(message = "modelName 不能为空")
            String modelName,
            String displayName,
            @NotNull(message = "modelType 不能为空")
            AiModelType modelType,
            String apiProtocol,
            Integer contextWindow,
            Integer maxOutputTokens,
            Map<String, Object> capabilities,
            Map<String, Object> defaultParams
    ) {
    }
}
