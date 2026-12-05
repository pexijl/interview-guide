package com.manbo.infrastructure.ai.protocol;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.infrastructure.ai.runtime.ResolvedAiConfig;
import com.manbo.infrastructure.ai.model.ProviderTestResult;
import com.manbo.infrastructure.ai.model.AiModelType;
import com.manbo.modules.aiprovider.model.AiProtocol;
import com.manbo.modules.aiprovider.model.AiProviderConfig;
import org.jspecify.annotations.NonNull;
import org.springframework.ai.document.Document;
import org.springframework.ai.document.MetadataMode;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingOptions;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.ai.ollama.OllamaEmbeddingModel;
import org.springframework.ai.ollama.api.OllamaApi;
import org.springframework.ai.ollama.api.OllamaEmbeddingOptions;
import org.springframework.stereotype.Component;
import org.springframework.util.Assert;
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

        OllamaEmbeddingOptions defaultOptions = optionsBuilder.build();
        OllamaEmbeddingModel delegate = OllamaEmbeddingModel.builder()
                .ollamaApi(ollamaApi)
                .options(defaultOptions)
                .observationRegistry(ProtocolSupport.safeObservationRegistry(ctx))
                .build();

        // 规避 Spring AI 2.1.0 Bug：当请求携带 EmbeddingOptions.EMPTY（非 OllamaEmbeddingOptions）时，
        // OllamaEmbeddingModel.mergeOptions 会跳过 keepAlive / truncate / numCtx 等默认选项合并。
        return new EmbeddingModel() {
            @Override
            public @NonNull EmbeddingResponse call(@NonNull EmbeddingRequest request) {
                EmbeddingOptions runtimeOptions = request.getOptions();
                if (runtimeOptions instanceof OllamaEmbeddingOptions) {
                    return delegate.call(request);
                }
                OllamaEmbeddingOptions effectiveOptions = defaultOptions;
                if (runtimeOptions != null
                        && (StringUtils.hasText(runtimeOptions.getModel()) || runtimeOptions.getDimensions() != null)) {
                    effectiveOptions = OllamaEmbeddingOptions.builder()
                            .model(StringUtils.hasText(runtimeOptions.getModel())
                                    ? runtimeOptions.getModel()
                                    : defaultOptions.getModel())
                            .dimensions(runtimeOptions.getDimensions() != null
                                    ? runtimeOptions.getDimensions()
                                    : defaultOptions.getDimensions())
                            .keepAlive(defaultOptions.getKeepAlive())
                            .truncate(defaultOptions.getTruncate())
                            .numCtx(defaultOptions.getNumCtx())
                            .build();
                }
                return delegate.call(new EmbeddingRequest(request.getInstructions(), effectiveOptions));
            }

            @Override
            public float @NonNull [] embed(@NonNull Document document) {
                Assert.notNull(document, "Document must not be null");
                // 走本代理的 call(...)，避免 delegate.embed(document) 绕过选项标准化
                return this.embed(document.getFormattedContent(MetadataMode.EMBED));
            }

            @Override
            public int dimensions() {
                return dimensions != null && dimensions > 0 ? dimensions : delegate.dimensions();
            }
        };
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
