package com.manbo.infrastructure.ai.protocol;

import com.manbo.infrastructure.ai.model.AiModelType;
import com.manbo.infrastructure.ai.model.AiProtocol;
import com.manbo.infrastructure.ai.model.ProviderTestResult;
import com.manbo.infrastructure.ai.runtime.ResolvedAiConfig;
import com.openai.client.OpenAIClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * OpenAI 兼容 Chat Completions 协议适配器（{@code POST /chat/completions}）。
 */
@Component
public class OpenAiChatCompletionsAdapter implements AiProtocolAdapter {

    private static final String DEFAULT_ENDPOINT_PATH = "/chat/completions";
    private static final double DEFAULT_TEMPERATURE = 0.2;

    private static final ProtocolDescriptor DESCRIPTOR = ProtocolDescriptor.builder()
            .protocol(AiProtocol.OPENAI_CHAT_COMPLETIONS.name())
            .displayName("OpenAI Chat Completions 兼容")
            .apiKeyRequired(false)
            .defaultBaseUrl("https://api.openai.com/v1")
            .defaultEndpointPath(DEFAULT_ENDPOINT_PATH)
            .supportedModelTypes(Set.of(AiModelType.CHAT))
            .build();

    @Override
    public String protocol() {
        return AiProtocol.OPENAI_CHAT_COMPLETIONS.name();
    }

    @Override
    public ProtocolDescriptor descriptor() {
        return DESCRIPTOR;
    }

    @Override
    public ChatModel createChatModel(ResolvedAiConfig config, ModelBuildContext ctx) {
        OpenAIClient openAiClient = ProtocolSupport.buildOpenAiClient(config, ctx);

        Double temperature = ProtocolSupport.getDoubleParam(config.mergedParams(), "temperature");
        Integer maxTokens = ProtocolSupport.getIntParam(config.mergedParams(), "max_tokens");
        Double topP = ProtocolSupport.getDoubleParam(config.mergedParams(), "top_p");

        OpenAiChatOptions.Builder optionsBuilder = OpenAiChatOptions.builder()
                .model(config.modelName())
                .temperature(temperature != null ? temperature : DEFAULT_TEMPERATURE)
                .streamUsage(true);
        if (maxTokens != null && maxTokens > 0) {
            optionsBuilder.maxTokens(maxTokens);
        }
        if (topP != null) {
            optionsBuilder.topP(topP);
        }

        return OpenAiChatModel.builder()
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
        body.put("messages", List.of(Map.of(
                "role", "user",
                "content", "Reply with OK only."
        )));
        body.put("max_tokens", 1);

        return ProtocolSupport.postJsonProbe(config, ctx, DEFAULT_ENDPOINT_PATH, body, true);
    }
}
