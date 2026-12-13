package com.manbo.modules.aiprovider.dto;

import com.manbo.infrastructure.ai.model.AiModelType;
import lombok.Builder;

import java.util.List;
import java.util.Map;

/**
 * 供应商远程/预置模型发现结果（供 GET /api/ai/providers/{id}/remote-models 返回）。
 */
@Builder
public record RemoteModelDiscoveryDTO(
        Long providerId,
        /* REMOTE（远程接口拉取） / PRESET（官方静态预置，如 WebSocket 语音） / FALLBACK_PRESET（远程失败后回退预置） / FAILED */
        String source,
        String notice,
        List<DiscoveredModelItem> models
) {
    @Builder
    public record DiscoveredModelItem(
            String modelName,
            String displayName,
            String group,
            AiModelType modelType,
            String apiProtocol,
            Integer contextWindow,
            Integer maxOutputTokens,
            Map<String, Object> capabilities,
            Map<String, Object> defaultParams,
            boolean recommended,
            boolean alreadyAdded,
            boolean selectable,
            String disabledReason
    ) {
    }
}
