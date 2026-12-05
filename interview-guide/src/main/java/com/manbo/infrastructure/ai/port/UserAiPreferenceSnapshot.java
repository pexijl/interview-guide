package com.manbo.infrastructure.ai.port;

import com.manbo.infrastructure.ai.model.AiModelType;
import lombok.Builder;

/**
 * 用户动态切换偏好只读快照。
 */
@Builder
public record UserAiPreferenceSnapshot(
        Long id,
        Long userId,
        AiModelType modelType,
        String scene,
        Long providerId,
        Long modelId
) {
}
