package com.manbo.infrastructure.ai.protocol;

import com.manbo.infrastructure.ai.runtime.ResolvedAiConfig;
import com.manbo.modules.aiprovider.dto.ProviderTestResult;
import com.manbo.modules.aiprovider.model.AiModelType;
import com.manbo.modules.aiprovider.model.AiProtocol;
import com.openai.client.OpenAIClient;
import org.springframework.ai.document.MetadataMode;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.openai.OpenAiEmbeddingModel;
import org.springframework.ai.openai.OpenAiEmbeddingOptions;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * OpenAI 兼容 Embeddings 协议适配器（{@code POST /embeddings}）。
 */
@Component
public class OpenAiEmbeddingsAdapter implements AiProtocolAdapter {

    private static final String DEFAULT_ENDPOINT_PATH = "/embeddings";

    private static final ProtocolDescriptor DESCRIPTOR = ProtocolDescriptor.builder()
            .protocol(AiProtocol.OPENAI_EMBEDDINGS.name())
            .displayName("OpenAI Embeddings 兼容")
            .apiKeyRequired(false)
            .defaultBaseUrl("https://api.openai.com/v1")
            .defaultEndpointPath(DEFAULT_ENDPOINT_PATH)
            .supportedModelTypes(Set.of(AiModelType.EMBEDDING))
            .build();

    @Override
    public String protocol() {
        return AiProtocol.OPENAI_EMBEDDINGS.name();
    }

    @Override
    public ProtocolDescriptor descriptor() {
        return DESCRIPTOR;
    }

    @Override
    public EmbeddingModel createEmbeddingModel(ResolvedAiConfig config, ModelBuildContext ctx) {
        OpenAIClient openAiClient = ProtocolSupport.buildOpenAiClient(config, ctx);

        OpenAiEmbeddingOptions.Builder optionsBuilder = OpenAiEmbeddingOptions.builder()
                .model(config.modelName());
        Integer dimensions = ProtocolSupport.getIntParam(config.mergedParams(), "dimensions");
        if (dimensions != null && dimensions > 0) {
            optionsBuilder.dimensions(dimensions);
        }

        return OpenAiEmbeddingModel.builder()
                .openAiClient(openAiClient)
                .metadataMode(MetadataMode.EMBED)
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
