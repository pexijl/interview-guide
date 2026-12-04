package com.manbo.infrastructure.ai.protocol;

import com.manbo.modules.aiprovider.model.AiModelType;
import lombok.Builder;

import java.util.Set;

/**
 * 协议插件自描述元数据，供 {@code GET /api/ai/protocols} 驱动前端动态表单以及入库校验使用。
 */
@Builder
public record ProtocolDescriptor(
        String protocol,
        String displayName,
        boolean apiKeyRequired,
        String defaultBaseUrl,
        String defaultEndpointPath,
        Set<AiModelType> supportedModelTypes
) {
    public ProtocolDescriptor {
        supportedModelTypes = supportedModelTypes == null ? Set.of() : Set.copyOf(supportedModelTypes);
    }
}
