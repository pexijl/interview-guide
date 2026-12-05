package com.manbo.infrastructure.ai.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 协议级端点覆盖与专属请求头配置，对应 {@code protocol_configs} JSONB 中的值对象。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ProtocolEndpointConfig {

    /**
     * 协议端点路径。
     */
    @JsonProperty("endpoint_path")
    private String endpointPath;

    /**
     * 协议专属请求头。
     */
    @Builder.Default
    private Map<String, String> headers = new LinkedHashMap<>();
}
