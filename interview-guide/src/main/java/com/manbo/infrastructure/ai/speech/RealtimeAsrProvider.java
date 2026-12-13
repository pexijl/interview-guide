package com.manbo.infrastructure.ai.speech;

import com.manbo.infrastructure.ai.protocol.AiProtocolAdapter;
import com.manbo.infrastructure.ai.runtime.ResolvedAiConfig;

/**
 * 实时语音识别（ASR）协议 SPI。
 *
 * <p>继承 {@link AiProtocolAdapter}，实现类标注 {@code @Component} 后即可自动注册进
 * {@link com.manbo.infrastructure.ai.protocol.AiProtocolRegistry}，统一接入协议元数据、入库校验与连通性探活。</p>
 */
public interface RealtimeAsrProvider extends AiProtocolAdapter {

    /**
     * 按本次解析出的不可变配置打开一条新的实时 ASR 会话连接。
     *
     * <p>实现类必须保持无状态：连接 URL、API Key、模型名与 VAD 参数均从 {@code config} 读取，
     * 会话表与并发重连锁由 {@link DefaultAiSpeechGateway} 统一管理。</p>
     *
     * @param sessionId 业务会话 ID（用于日志关联）
     * @param config    已解析并解密的不可变运行时配置
     * @param callbacks 语音事件回调（关闭时务必触发 {@link AsrCallbacks#emitClosed()}）
     * @return 新建的会话句柄
     */
    AsrSessionHandle openSession(String sessionId, ResolvedAiConfig config, AsrCallbacks callbacks);
}
