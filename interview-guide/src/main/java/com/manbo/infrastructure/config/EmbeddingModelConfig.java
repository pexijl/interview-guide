package com.manbo.infrastructure.config;

import com.manbo.infrastructure.ai.runtime.*;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/**
 * 向量嵌入模型的完全惰性动态委托 Bean（对接 {@code PgVectorStore}）。
 *
 * <p>设计要点：
 * <ol>
 *   <li><b>冷启动零依赖</b>：{@link EmbeddingModel#dimensions()} 直接返回表结构固定维度（默认 1024），
 *       绝不在启动期查库或发起网络请求，确保空库/零 AI Key 状态下容器正常启动；</li>
 *   <li><b>显式路由优先</b>：每次调用 {@code call()} / {@code embed()} 时，优先读取
 *       {@link EmbeddingModelScope#currentModelId()} 走解析链第 1 级显式路由（知识库固化模型）；
 *       未绑定时再走第 4 级 SYSTEM 默认 Embedding 模型。</li>
 * </ol>
 */
@Configuration(proxyBeanMethods = false)
@Slf4j
public class EmbeddingModelConfig {

    private static final int DEFAULT_VECTOR_DIMENSIONS = 1024;

    private static int resolveFixedDimensions(AiProviderProperties properties) {
        if (properties != null && properties.getEmbeddingDimensions() != null
                && properties.getEmbeddingDimensions() > 0) {
            return properties.getEmbeddingDimensions();
        }
        return DEFAULT_VECTOR_DIMENSIONS;
    }

    @Bean
    @Primary
    public EmbeddingModel embeddingModel(
            AiConfigResolver configResolver,
            AiClientFactory clientFactory,
            AiProviderProperties providerProperties
    ) {
        int fixedDimensions = resolveFixedDimensions(providerProperties);
        log.info("EmbeddingModel 已注册为惰性动态委托 (fixedDimensions={})", fixedDimensions);

        return new EmbeddingModel() {

            @Override
            public @NonNull EmbeddingResponse call(@NonNull EmbeddingRequest request) {
                return resolveDelegate().call(request);
            }

            @Override
            public float @NonNull [] embed(@NonNull Document document) {
                return resolveDelegate().embed(document);
            }

            /**
             * 启动期 PgVectorStore 可能调用此方法探测维度：直接返回固定表维度，
             * 不触发数据库查询与外部 API 调用。
             */
            @Override
            public int dimensions() {
                return fixedDimensions;
            }

            private EmbeddingModel resolveDelegate() {
                Long explicitModelId = EmbeddingModelScope.currentModelId();
                ResolvedAiConfig config = configResolver.resolve(AiRouteRequest.embedding(explicitModelId));
                return clientFactory.getEmbeddingModel(config);
            }
        };
    }
}
