package com.manbo.infrastructure.ai.protocol;

import com.manbo.infrastructure.ai.model.AiModelType;
import com.manbo.infrastructure.ai.model.AiProtocol;
import com.manbo.infrastructure.ai.model.ProviderTestResult;
import com.manbo.infrastructure.ai.runtime.ResolvedAiConfig;
import com.openai.client.OpenAIClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.openai.responses.OpenAiResponsesChatModel;
import org.springframework.ai.openai.responses.OpenAiResponsesChatOptions;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * OpenAI Responses 协议适配器（{@code POST /responses}）。
 *
 * <p>基于 Spring AI 2.1.0 原生 {@link OpenAiResponsesChatModel}，复用全局双共享 OkHttp 连接池，
 * 支持推理强度（{@code reasoning_effort}）与工具调用并存。</p>
 */
@Component
public class OpenAiResponsesAdapter implements AiProtocolAdapter {

    private static final String DEFAULT_ENDPOINT_PATH = "/responses";
    private static final double DEFAULT_TEMPERATURE = 0.2;
    private static final int PROBE_MIN_OUTPUT_TOKENS = 16;

    private static final ProtocolDescriptor DESCRIPTOR = ProtocolDescriptor.builder()
            .protocol(AiProtocol.OPENAI_RESPONSES.name())
            .displayName("OpenAI Responses API")
            .apiKeyRequired(false)
            .defaultBaseUrl("https://api.openai.com/v1")
            .defaultEndpointPath(DEFAULT_ENDPOINT_PATH)
            .supportedModelTypes(Set.of(AiModelType.CHAT))
            .build();

    @Override
    public String protocol() {
        return AiProtocol.OPENAI_RESPONSES.name();
    }

    @Override
    public ProtocolDescriptor descriptor() {
        return DESCRIPTOR;
    }

    @Override
    public ChatModel createChatModel(ResolvedAiConfig config, ModelBuildContext ctx) {
        OpenAIClient openAiClient = ProtocolSupport.buildOpenAiClient(config, ctx);
        Map<String, Object> params = config.mergedParams();

        Double temperature = ProtocolSupport.getDoubleParam(params, "temperature");
        Double topP = ProtocolSupport.getDoubleParam(params, "top_p");
        Integer maxOutputTokens = ProtocolSupport.getIntParam(params, "max_output_tokens");
        if (maxOutputTokens == null) {
            maxOutputTokens = ProtocolSupport.getIntParam(params, "max_tokens");
        }
        String reasoningEffort = ProtocolSupport.getStringParam(params, "reasoning_effort");
        String reasoningSummary = ProtocolSupport.getStringParam(params, "reasoning_summary");
        String verbosity = ProtocolSupport.getStringParam(params, "verbosity");
        String truncation = ProtocolSupport.getStringParam(params, "truncation");
        String serviceTier = ProtocolSupport.getStringParam(params, "service_tier");
        String promptCacheKey = ProtocolSupport.getStringParam(params, "prompt_cache_key");

        OpenAiResponsesChatOptions.Builder optionsBuilder = OpenAiResponsesChatOptions.builder()
                .model(config.modelName());
        // 推理模型配置了 reasoning_effort 时，仅在显式配置了 temperature 时才透传
        if (temperature != null) {
            optionsBuilder.temperature(temperature);
        } else if (reasoningEffort == null) {
            optionsBuilder.temperature(DEFAULT_TEMPERATURE);
        }
        if (topP != null) {
            optionsBuilder.topP(topP);
        }
        if (maxOutputTokens != null && maxOutputTokens > 0) {
            optionsBuilder.maxOutputTokens(maxOutputTokens);
        }
        if (reasoningEffort != null) {
            optionsBuilder.reasoningEffort(reasoningEffort);
        }
        if (reasoningSummary != null) {
            optionsBuilder.reasoningSummary(reasoningSummary);
        }
        if (verbosity != null) {
            optionsBuilder.verbosity(verbosity);
        }
        if (truncation != null) {
            optionsBuilder.truncation(truncation);
        }
        if (serviceTier != null) {
            optionsBuilder.serviceTier(serviceTier);
        }
        if (promptCacheKey != null) {
            optionsBuilder.promptCacheKey(promptCacheKey);
        }

        return OpenAiResponsesChatModel.builder()
                .openAiClient(openAiClient)
                .openAiClientAsync(openAiClient.async())
                .options(optionsBuilder.build())
                .observationRegistry(ProtocolSupport.safeObservationRegistry(ctx))
                .build();
    }

    @Override
    public ProviderTestResult testConnectivity(ResolvedAiConfig config, ModelBuildContext ctx) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", config.modelName());
        body.put("input", "Reply with OK only.");
        body.put("max_output_tokens", PROBE_MIN_OUTPUT_TOKENS);

        return ProtocolSupport.postJsonProbe(config, ctx, DEFAULT_ENDPOINT_PATH, body, true);
    }
}
