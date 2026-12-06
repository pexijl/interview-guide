package com.manbo.infrastructure.ai.protocol;

import com.anthropic.client.AnthropicClient;
import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.infrastructure.ai.model.AiModelType;
import com.manbo.infrastructure.ai.model.AiProtocol;
import com.manbo.infrastructure.ai.model.ProviderTestResult;
import com.manbo.infrastructure.ai.runtime.ResolvedAiConfig;
import org.springframework.ai.anthropic.AnthropicChatModel;
import org.springframework.ai.anthropic.AnthropicChatOptions;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Anthropic Messages 原生协议适配器（{@code POST /v1/messages}）。
 *
 * <p>基于 Spring AI 2.1.0 官方 SDK 集成的 {@link AnthropicChatModel}，复用双共享 OkHttp 连接池。</p>
 */
@Component
public class AnthropicMessagesAdapter implements AiProtocolAdapter {

    private static final String DEFAULT_BASE_URL = "https://api.anthropic.com";
    private static final String DEFAULT_ENDPOINT_PATH = "/v1/messages";
    private static final String DEFAULT_ANTHROPIC_VERSION = "2023-06-01";
    private static final double DEFAULT_TEMPERATURE = 0.2;
    private static final int DEFAULT_MAX_TOKENS = 4096;

    private static final ProtocolDescriptor DESCRIPTOR = ProtocolDescriptor.builder()
            .protocol(AiProtocol.ANTHROPIC_MESSAGES.name())
            .displayName("Anthropic Messages 原生")
            .apiKeyRequired(true)
            .defaultBaseUrl(DEFAULT_BASE_URL)
            .defaultEndpointPath(DEFAULT_ENDPOINT_PATH)
            .supportedModelTypes(Set.of(AiModelType.CHAT))
            .build();

    @Override
    public String protocol() {
        return AiProtocol.ANTHROPIC_MESSAGES.name();
    }

    @Override
    public ProtocolDescriptor descriptor() {
        return DESCRIPTOR;
    }

    @Override
    public ChatModel createChatModel(ResolvedAiConfig config, ModelBuildContext ctx) {
        if (!StringUtils.hasText(config.decryptedApiKey())) {
            throw new BusinessException(ErrorCode.AI_API_KEY_INVALID,
                    "协议 'ANTHROPIC_MESSAGES' 必须配置 API Key");
        }
        AnthropicClient anthropicClient = ProtocolSupport.buildAnthropicClient(config, ctx);
        Map<String, Object> params = config.mergedParams();

        Double temperature = ProtocolSupport.getDoubleParam(params, "temperature");
        Double topP = ProtocolSupport.getDoubleParam(params, "top_p");
        Integer topK = ProtocolSupport.getIntParam(params, "top_k");
        Integer maxTokens = ProtocolSupport.getIntParam(params, "max_tokens");
        if (maxTokens == null) {
            maxTokens = ProtocolSupport.getIntParam(params, "max_output_tokens");
        }

        // Anthropic API 要求 max_tokens 必填，未配置时给合理默认值
        AnthropicChatOptions.Builder optionsBuilder = AnthropicChatOptions.builder()
                .model(config.modelName())
                .maxTokens(maxTokens != null && maxTokens > 0 ? maxTokens : DEFAULT_MAX_TOKENS);

        // 自2.1.0已弃用
        // .temperature(temperature != null ? temperature : DEFAULT_TEMPERATURE)
        // if (topP != null) {
        //     optionsBuilder.topP(topP);
        // }
        // if (topK != null && topK > 0) {
        //     optionsBuilder.topK(topK);
        // }

        return AnthropicChatModel.builder()
                .anthropicClient(anthropicClient)
                .anthropicClientAsync(anthropicClient.async())
                .options(optionsBuilder.build())
                .observationRegistry(ProtocolSupport.safeObservationRegistry(ctx))
                .build();
    }

    @Override
    public ProviderTestResult testConnectivity(ResolvedAiConfig config, ModelBuildContext ctx) {
        if (!StringUtils.hasText(config.decryptedApiKey())) {
            return ProviderTestResult.builder()
                    .success(false)
                    .message("连接失败: 未配置 API Key")
                    .model(config.modelName())
                    .build();
        }

        // 若用户 baseUrl 填了 /v1，先剥离避免与 /v1/messages 拼重
        ResolvedAiConfig normalizedConfig = ResolvedAiConfig.builder()
                .modelId(config.modelId())
                .providerId(config.providerId())
                .scope(config.scope())
                .vendorType(config.vendorType())
                .effectiveProtocol(config.effectiveProtocol())
                .baseUrl(ProtocolSupport.normalizeAnthropicBaseUrl(config.baseUrl()))
                .endpointPath(config.endpointPath())
                .modelName(config.modelName())
                .modelType(config.modelType())
                .decryptedApiKey(config.decryptedApiKey())
                .mergedHeaders(config.mergedHeaders())
                .mergedParams(config.mergedParams())
                .extraConfig(config.extraConfig())
                .timeoutMs(config.timeoutMs())
                .maxRetries(config.maxRetries())
                .configVersion(config.configVersion())
                .build();

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", config.modelName());
        body.put("max_tokens", 1);
        body.put("messages", List.of(Map.of(
                "role", "user",
                "content", "Reply with OK only."
        )));

        Map<String, String> authHeaders = new LinkedHashMap<>();
        authHeaders.put("x-api-key", config.decryptedApiKey().trim());
        authHeaders.put("anthropic-version", DEFAULT_ANTHROPIC_VERSION);

        return ProtocolSupport.postJsonProbe(
                normalizedConfig, ctx, DEFAULT_ENDPOINT_PATH, body, false, authHeaders);
    }
}
