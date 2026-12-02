package com.manbo.infrastructure.config;

import com.manbo.infrastructure.ai.LlmProviderRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

@Configuration(proxyBeanMethods = false)
@Slf4j
public class EmbeddingModelConfig {

    /**
     * 动态委托型 EmbeddingModel：每次调用时才向 registry 取当前默认 provider，
     * 因此切换默认 provider 后立即生效，无需重启。
     *
     * <p>@Primary 不可省略：spring-ai-starter-model-openai 的自动配置会另外注册一个
     * {@code OpenAiEmbeddingModel}（其 @ConditionalOnMissingBean 按自身类型判断，本 bean 拦不住），
     * 不做主候选时任何 EmbeddingModel 注入点都会歧义。</p>
     */
    @Bean
    @Primary
    public EmbeddingModel embeddingModel(LlmProviderRegistry registry) {
        log.info("EmbeddingModel 已注册为 registry 动态委托");
        return new EmbeddingModel() {

            @Override
            public EmbeddingResponse call(EmbeddingRequest request) {
                return registry.getDefaultEmbeddingModel().call(request);
            }

            @Override
            public float[] embed(Document document) {
                return registry.getDefaultEmbeddingModel().embed(document);
            }

            /**
             * 接口默认实现是 embed("Test String").length，会触发一次真实 API 调用；
             * 显式转发给实际模型，避免多绕一层匿名实现。
             */
            @Override
            public int dimensions() {
                return registry.getDefaultEmbeddingModel().dimensions();
            }
        };
    }
}
