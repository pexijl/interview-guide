package com.manbo.infrastructure.ai.protocol;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.infrastructure.ai.model.ProviderTestResult;
import com.manbo.infrastructure.ai.port.AiModelSnapshot;
import com.manbo.infrastructure.ai.port.AiProviderSnapshot;
import com.manbo.infrastructure.ai.runtime.ResolvedAiConfig;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.embedding.EmbeddingModel;

/**
 * 具体端点协议策略接口（Strategy Pattern）。
 *
 * <p>每个具体端点协议（如 {@code OPENAI_CHAT_COMPLETIONS}、{@code OLLAMA_CHAT}）作为一个独立
 * {@code @Component} 实现本接口，由 {@link AiProtocolRegistry} 自动收集并按 {@link #protocol()} O(1) 分发。
 */
public interface AiProtocolAdapter {

    /**
     * 策略唯一 Key，与 {@code ai_provider_configs.supported_protocols} / {@code ai_models.api_protocol} 一致。
     */
    String protocol();

    /**
     * 协议自描述元数据。
     */
    ProtocolDescriptor descriptor();

    /**
     * 协议专属的供应商配置校验（默认无额外约束，各适配器按需覆盖）。
     */
    default void validateProvider(AiProviderSnapshot provider) {
    }

    /**
     * 协议专属的模型配置校验（默认无额外约束，各适配器按需覆盖）。
     */
    default void validateModel(AiProviderSnapshot  provider, AiModelSnapshot model) {
    }

    /**
     * 构建轻量无状态 {@link ChatModel}（不支持对话的协议保持默认抛错）。
     */
    default ChatModel createChatModel(ResolvedAiConfig config, ModelBuildContext ctx) {
        throw new BusinessException(ErrorCode.AI_PROTOCOL_MISMATCH,
                "协议 '" + protocol() + "' 不支持 CHAT 对话能力");
    }

    /**
     * 构建轻量无状态 {@link EmbeddingModel}（不支持向量的协议保持默认抛错）。
     */
    default EmbeddingModel createEmbeddingModel(ResolvedAiConfig config, ModelBuildContext ctx) {
        throw new BusinessException(ErrorCode.AI_PROTOCOL_MISMATCH,
                "协议 '" + protocol() + "' 不支持 EMBEDDING 向量能力");
    }

    /**
     * 协议专属连通性探活（必须复用 {@code ctx} 中按 scope 隔离的共享连接池）。
     */
    ProviderTestResult testConnectivity(ResolvedAiConfig config, ModelBuildContext ctx);
}
