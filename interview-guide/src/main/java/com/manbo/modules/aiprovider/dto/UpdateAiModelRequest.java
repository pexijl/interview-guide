package com.manbo.modules.aiprovider.dto;

import java.util.Map;

public record UpdateAiModelRequest(
        String modelName,
        String displayName,
        /* 非空时覆盖协议；传空字符串 "" 表示清空并回退到供应商 defaultProtocol；null 表示不修改 */
        String apiProtocol,
        Integer contextWindow,
        Integer maxOutputTokens,
        Map<String, Object> capabilities,
        Map<String, Object> defaultParams,
        Boolean enabled,
        Integer priority
) {
}
