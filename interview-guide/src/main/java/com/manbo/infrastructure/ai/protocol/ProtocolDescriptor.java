package com.manbo.infrastructure.ai.protocol;

import com.manbo.infrastructure.ai.model.AiModelType;
import lombok.Builder;

import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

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
        Set<AiModelType> supportedModelTypes,
        Set<String> allowedSchemes
) {
    /**
     * 标准 HTTP/HTTPS 协议允许的 URL Scheme 集合（默认值）。
     */
    public static final Set<String> HTTP_SCHEMES = Set.of("http", "https");

    /**
     * 实时 WebSocket 语音协议允许的 URL Scheme 集合。
     */
    public static final Set<String> WS_SCHEMES = Set.of("ws", "wss");

    public ProtocolDescriptor {
        supportedModelTypes = supportedModelTypes == null ? Set.of() : Set.copyOf(supportedModelTypes);
        if (allowedSchemes == null || allowedSchemes.isEmpty()) {
            allowedSchemes = HTTP_SCHEMES;
        } else {
            Set<String> normalized = allowedSchemes.stream()
                    .filter(s -> s != null && !s.isBlank())
                    .map(s -> s.trim().toLowerCase(Locale.ROOT))
                    .collect(Collectors.toUnmodifiableSet());
            allowedSchemes = normalized.isEmpty() ? HTTP_SCHEMES : normalized;
        }
    }
}
