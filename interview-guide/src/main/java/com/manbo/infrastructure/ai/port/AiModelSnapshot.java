package com.manbo.infrastructure.ai.port;

import com.manbo.infrastructure.ai.model.AiModelType;
import com.manbo.infrastructure.ai.model.AiScope;
import lombok.Builder;

import java.util.Map;

/**
 * AI 模型配置只读快照（与 JPA 实体解耦）。
 */
@Builder
public record AiModelSnapshot(
        Long id,
        Long providerId,
        AiScope scope,
        Long ownerUserId,
        Long ownerKey,
        String modelName,
        String displayName,
        AiModelType modelType,
        String apiProtocol,
        Integer contextWindow,
        Integer maxOutputTokens,
        Map<String, Object> capabilities,
        Map<String, Object> defaultParams,
        boolean enabled,
        boolean defaultModel,
        Integer priority,
        Long version
) {
}
