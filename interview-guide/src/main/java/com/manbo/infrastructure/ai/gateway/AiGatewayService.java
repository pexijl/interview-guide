package com.manbo.infrastructure.ai.gateway;

import com.manbo.common.exception.ErrorCode;
import com.manbo.infrastructure.ai.runtime.AiRouteRequest;
import com.manbo.infrastructure.ai.runtime.ChatProfile;
import org.slf4j.Logger;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.converter.BeanOutputConverter;
import reactor.core.publisher.Flux;

/**
 * 统一 AI 业务调用门面（薄门面 + 强横切：路由鉴权、防注入、异常归一化、Micrometer 指标）。
 */
public interface AiGatewayService {

    /**
     * 1. 同步对话（问答、问题改写、摘要压缩）。
     */
    String chat(AiChatRequest request);

    /**
     * 2. 流式对话（RAG 流式输出、语音面试逐句播报）。
     */
    Flux<String> stream(AiChatRequest request);

    /**
     * 3. 结构化输出（简洁重载：自动构造 BeanOutputConverter）。
     */
    <T> T structured(AiChatRequest request, Class<T> responseType);

    /**
     * 3b. 结构化输出（完整重载：支持调用方自定义转换器与业务错误码）。
     */
    <T> T structured(
            AiChatRequest request,
            BeanOutputConverter<T> outputConverter,
            ErrorCode errorCode,
            String errorPrefix,
            Logger callerLog
    );

    /**
     * 4. 逃生舱：高级场景直接获取鉴权路由后的 ChatClient。
     */
    ChatClient resolveChatClient(AiRouteRequest route, ChatProfile profile);
}
