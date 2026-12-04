package com.manbo.infrastructure.ai.protocol;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.infrastructure.ai.runtime.ResolvedAiConfig;
import com.manbo.modules.aiprovider.dto.ProviderTestResult;
import com.manbo.modules.aiprovider.model.AiModelType;
import com.manbo.modules.aiprovider.model.AiProtocol;
import com.manbo.modules.aiprovider.model.AiProviderConfig;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.ai.ollama.api.OllamaApi;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.*;

/**
 * Ollama 原生对话协议适配器（{@code POST /api/chat}，baseUrl 不带 {@code /v1}）。
 */
@Component
public class OllamaChatAdapter implements AiProtocolAdapter {

    private static final String DEFAULT_ENDPOINT_PATH = "/api/chat";
    private static final double DEFAULT_TEMPERATURE = 0.2;

    private static final ProtocolDescriptor DESCRIPTOR = ProtocolDescriptor.builder()
            .protocol(AiProtocol.OLLAMA_CHAT.name())
            .displayName("Ollama 原生 Chat")
            .apiKeyRequired(false)
            .defaultBaseUrl("http://localhost:11434")
            .defaultEndpointPath(DEFAULT_ENDPOINT_PATH)
            .supportedModelTypes(Set.of(AiModelType.CHAT))
            .build();

    @Override
    public String protocol() {
        return AiProtocol.OLLAMA_CHAT.name();
    }

    @Override
    public ProtocolDescriptor descriptor() {
        return DESCRIPTOR;
    }

    @Override
    public void validateProvider(AiProviderConfig provider) {
        if (provider != null && StringUtils.hasText(provider.getBaseUrl())) {
            String normalized = ProtocolSupport.normalizeBaseUrl(provider.getBaseUrl())
                    .toLowerCase(Locale.ROOT);
            if (normalized.endsWith("/v1")) {
                throw new BusinessException(ErrorCode.AI_INVALID_BASE_URL,
                        "Ollama 原生协议 baseUrl 不应包含 /v1（如 http://localhost:11434）");
            }
        }
    }

    @Override
    public ChatModel createChatModel(ResolvedAiConfig config, ModelBuildContext ctx) {
        OllamaApi ollamaApi = ProtocolSupport.buildOllamaApi(config, ctx);

        Double temperature = ProtocolSupport.getDoubleParam(config.mergedParams(), "temperature");
        Integer numCtx = ProtocolSupport.getIntParam(config.mergedParams(), "num_ctx");
        Integer numPredict = ProtocolSupport.getIntParam(config.mergedParams(), "num_predict");
        String keepAlive = ProtocolSupport.getStringParam(config.mergedParams(), "keep_alive");
        Boolean truncate = ProtocolSupport.getBooleanParam(config.mergedParams(), "truncate");

        OllamaChatOptions.Builder optionsBuilder = OllamaChatOptions.builder()
                .model(config.modelName())
                .temperature(temperature != null ? temperature : DEFAULT_TEMPERATURE);
        if (numCtx != null && numCtx > 0) {
            optionsBuilder.numCtx(numCtx);
        }
        if (numPredict != null && numPredict > 0) {
            optionsBuilder.numPredict(numPredict);
        }
        if (keepAlive != null) {
            optionsBuilder.keepAlive(keepAlive);
        }
        if (truncate != null) {
            optionsBuilder.truncate(truncate);
        }

        return OllamaChatModel.builder()
                .ollamaApi(ollamaApi)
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
        body.put("stream", false);
        body.put("options", Map.of("num_predict", 1));

        return ProtocolSupport.postJsonProbe(config, ctx, DEFAULT_ENDPOINT_PATH, body, true);
    }
}
