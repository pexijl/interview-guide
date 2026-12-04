package com.manbo.infrastructure.ai.protocol;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.infrastructure.ai.runtime.ResolvedAiConfig;
import com.manbo.modules.aiprovider.dto.ProviderTestResult;
import com.manbo.modules.aiprovider.model.AiModelType;
import com.manbo.modules.aiprovider.model.AiProtocol;
import com.manbo.modules.aiprovider.model.AiProviderConfig;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.ollama.OllamaEmbeddingModel;
import org.springframework.ai.ollama.api.OllamaApi;
import org.springframework.ai.ollama.api.OllamaEmbeddingOptions;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Ollama 原生向量协议适配器（{@code POST /api/embed}，baseUrl 不带 {@code /v1}）。
 */
@Component
public class OllamaEmbedAdapter implements AiProtocolAdapter {

    private static final String DEFAULT_ENDPOINT_PATH = "/api/embed";

    private static final ProtocolDescriptor DESCRIPTOR = ProtocolDescriptor.builder()
            .protocol(AiProtocol.OLLAMA_EMBED.name())
            .displayName("Ollama 原生 Embed")
            .apiKeyRequired(false)
            .defaultBaseUrl("http://localhost:11434")
            .defaultEndpointPath(DEFAULT_ENDPOINT_PATH)
            .supportedModelTypes(Set.of(AiModelType.EMBEDDING))
            .build();

    @Override
    public String protocol() {
        return AiProtocol.OLLAMA_EMBED.name();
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
    public EmbeddingModel createEmbeddingModel(ResolvedAiConfig config, ModelBuildContext ctx) {
        OllamaApi ollamaApi = ProtocolSupport.buildOllamaApi(config, ctx);

        OllamaEmbeddingOptions.Builder optionsBuilder = OllamaEmbeddingOptions.builder()
                .model(config.modelName());

        Integer dimensions = ProtocolSupport.getIntParam(config.mergedParams(), "dimensions");
        String keepAlive = ProtocolSupport.getStringParam(config.mergedParams(), "keep_alive");
        Boolean truncate = ProtocolSupport.getBooleanParam(config.mergedParams(), "truncate");
        Integer numCtx = ProtocolSupport.getIntParam(config.mergedParams(), "num_ctx");

        if (dimensions != null && dimensions > 0) {
            optionsBuilder.dimensions(dimensions);
        }
        if (keepAlive != null) {
            optionsBuilder.keepAlive(keepAlive);
        }
        if (truncate != null) {
            optionsBuilder.truncate(truncate);
        }
        if (numCtx != null && numCtx > 0) {
            optionsBuilder.numCtx(numCtx);
        }

        return OllamaEmbeddingModel.builder()
                .ollamaApi(ollamaApi)
                .options(optionsBuilder.build())
                .observationRegistry(ProtocolSupport.safeObservationRegistry(ctx))
                .build();
    }

    @Override
    public ProviderTestResult testConnectivity(ResolvedAiConfig config, ModelBuildContext ctx) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", config.modelName());
        body.put("input", "ping");
        Integer dimensions = ProtocolSupport.getIntParam(config.mergedParams(), "dimensions");
        if (dimensions != null && dimensions > 0) {
            body.put("dimensions", dimensions);
        }

        return ProtocolSupport.postJsonProbe(config, ctx, DEFAULT_ENDPOINT_PATH, body, true);
    }
}
