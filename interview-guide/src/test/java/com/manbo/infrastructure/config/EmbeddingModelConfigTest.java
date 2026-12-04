package com.manbo.infrastructure.config;

import com.manbo.infrastructure.ai.runtime.AiClientFactory;
import com.manbo.infrastructure.ai.runtime.AiConfigResolver;
import com.manbo.infrastructure.ai.runtime.AiRouteRequest;
import com.manbo.infrastructure.ai.runtime.EmbeddingModelScope;
import com.manbo.infrastructure.ai.runtime.ResolvedAiConfig;
import com.manbo.modules.aiprovider.model.AiModelType;
import com.manbo.modules.aiprovider.model.AiScope;
import com.manbo.modules.aiprovider.model.AiVendorType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("EmbeddingModelConfig 惰性委托与 ScopedValue 路由测试")
class EmbeddingModelConfigTest {

    @Mock
    private AiConfigResolver configResolver;

    @Mock
    private AiClientFactory clientFactory;

    @Mock
    private EmbeddingModel delegateModel;

    private final EmbeddingModelConfig config = new EmbeddingModelConfig();

    @Test
    @DisplayName("用例 1：dimensions() 完全惰性返回固定维度，冷启动期零查库零建连")
    void dimensionsIsLazyAndDoesNotTouchResolverOrFactory() {
        AiProviderProperties properties = new AiProviderProperties();
        properties.setEmbeddingDimensions(1024);

        EmbeddingModel proxy = config.embeddingModel(configResolver, clientFactory, properties);

        assertThat(proxy.dimensions()).isEqualTo(1024);
        verifyNoInteractions(configResolver, clientFactory);

        // 未配置或非正数时同样兜底返回 1024 且不触发任何外部调用
        AiProviderProperties fallbackProps = new AiProviderProperties();
        fallbackProps.setEmbeddingDimensions(null);
        EmbeddingModel fallbackProxy = config.embeddingModel(configResolver, clientFactory, fallbackProps);

        assertThat(fallbackProxy.dimensions()).isEqualTo(1024);
        verifyNoInteractions(configResolver, clientFactory);
    }

    @Test
    @DisplayName("用例 2：ScopedValue 绑定 modelId 走第 1 级显式路由，退出作用域后自动回退第 4 级 SYSTEM 默认")
    void scopedValueRoutesExplicitModelAndRestoresAfterExit() {
        AiProviderProperties properties = new AiProviderProperties();
        EmbeddingModel proxy = config.embeddingModel(configResolver, clientFactory, properties);

        ResolvedAiConfig explicitConfig = resolvedEmbeddingConfig(101L);
        ResolvedAiConfig defaultConfig = resolvedEmbeddingConfig(202L);
        EmbeddingModel explicitDelegate = mock(EmbeddingModel.class);
        EmbeddingRequest request = new EmbeddingRequest(List.of("测试文本"), null);
        EmbeddingResponse expectedResponse = new EmbeddingResponse(List.of());

        when(configResolver.resolve(AiRouteRequest.embedding(101L))).thenReturn(explicitConfig);
        when(clientFactory.getEmbeddingModel(explicitConfig)).thenReturn(explicitDelegate);
        when(explicitDelegate.call(request)).thenReturn(expectedResponse);

        // 1. 作用域内：显式路由到 101L
        EmbeddingResponse response = EmbeddingModelScope.callWithModelId(101L, () -> proxy.call(request));
        assertThat(response).isSameAs(expectedResponse);
        verify(configResolver).resolve(AiRouteRequest.embedding(101L));
        verify(explicitDelegate).call(request);

        // 2. 退出作用域：自动还原为 null，再次调用走 SYSTEM 默认（第 4 级）
        assertThat(EmbeddingModelScope.currentModelId()).isNull();

        Document doc = new Document("hello");
        when(configResolver.resolve(AiRouteRequest.embedding(null))).thenReturn(defaultConfig);
        when(clientFactory.getEmbeddingModel(defaultConfig)).thenReturn(delegateModel);
        when(delegateModel.embed(doc)).thenReturn(new float[]{0.1f, 0.2f});

        float[] vector = proxy.embed(doc);
        assertThat(vector).containsExactly(0.1f, 0.2f);
        verify(configResolver).resolve(AiRouteRequest.embedding(null));
        verify(delegateModel).embed(doc);
    }

    private ResolvedAiConfig resolvedEmbeddingConfig(Long modelId) {
        return ResolvedAiConfig.builder()
                .modelId(modelId)
                .providerId(1L)
                .scope(AiScope.SYSTEM)
                .vendorType(AiVendorType.OPENAI)
                .effectiveProtocol("OPENAI_EMBEDDINGS")
                .baseUrl("http://localhost:11434/v1")
                .endpointPath("/embeddings")
                .modelName("text-embedding-v3")
                .modelType(AiModelType.EMBEDDING)
                .timeoutMs(30_000)
                .maxRetries(2)
                .configVersion("p0:m0")
                .build();
    }
}
