package com.manbo.infrastructure.config;

import com.manbo.infrastructure.ai.AiProviderRegistry;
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
 * 向量嵌入模型的动态委托 Bean。
 *
 * <p>嵌入模型统一由 {@link AiProviderRegistry} 按数据库中的供应商配置动态创建，不依赖 Spring AI 的
 * Embedding 自动配置。这里只提供一个轻量的匿名委托实现，让 VectorStore（如 PgVector）等容器内消费者
 * 拿到的 EmbeddingModel 始终指向「当前默认嵌入供应商」：每次调用时才向 registry 要模型，
 * Bean 自身不持有、不缓存任何模型实例。
 *
 * <p>因此后台切换默认嵌入供应商后（AiProviderConfigService 会调用 registry.reload() 重建缓存），
 * 后续向量化调用即走新供应商，无需重启应用。
 *
 * <p>proxyBeanMethods = false：本类内没有 Bean 方法互相调用，不需要 CGLIB 代理。
 */
@Configuration(proxyBeanMethods = false)
@Slf4j
public class EmbeddingModelConfig {

    /**
     * 注册委托型 EmbeddingModel，作为容器内 EmbeddingModel 的主候选。
     *
     * <p>委托实现只做转发，实际模型的创建、按供应商缓存与销毁都由 registry 负责；
     * 若默认供应商未配置可用的嵌入模型，调用时会抛出 BusinessException（PROVIDER_CONFIG_READ_FAILED）。
     *
     * <p>{@link Primary} 不可省略：spring-ai 的 Ollama / OpenAI 嵌入自动配置只要没被
     * {@code spring.autoconfigure.exclude} 或 {@code spring.ai.model.embedding} 关掉，就会各自注册一个
     * EmbeddingModel，其 {@code @ConditionalOnMissingBean} 按自身类型判断，拦不住本匿名 bean；
     * 不做主候选时任何 EmbeddingModel 注入点都会歧义。
     *
     * @param registry AI 供应商注册表，用于解析当前默认嵌入模型
     * @return 每次调用都转发到默认嵌入模型的委托实现
     */
    @Bean
    @Primary
    public EmbeddingModel embeddingModel(AiProviderRegistry registry) {
        log.info("EmbeddingModel 已注册为 registry 动态委托");
        return new EmbeddingModel() {

            /**
             * 批量向量化入口，Spring AI 的主调用路径（VectorStore 写入与检索都走这里）。
             */
            @Override
            public @NonNull EmbeddingResponse call(@NonNull EmbeddingRequest request) {
                return registry.getDefaultEmbeddingModel().call(request);
            }

            /**
             * 单个文档向量化，用于需要即时拿到一个向量的场景。
             */
            @Override
            public float @NonNull [] embed(@NonNull Document document) {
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
