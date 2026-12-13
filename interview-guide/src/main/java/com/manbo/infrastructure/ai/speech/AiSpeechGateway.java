package com.manbo.infrastructure.ai.speech;

/**
 * 实时语音能力统一业务入口（ASR + TTS）。
 *
 * <p>与文本 LLM 的 {@link com.manbo.infrastructure.ai.gateway.AiGatewayService} 边界分离，
 * 底层共享同一套 {@link com.manbo.infrastructure.ai.runtime.AiConfigResolver} 四级路由、
 * {@link com.manbo.infrastructure.ai.protocol.AiProtocolRegistry} 策略表与异常归一化能力。</p>
 */
public interface AiSpeechGateway {

    /**
     * 启动一条新的实时 ASR 识别会话。
     */
    void startAsr(String sessionId, AiSpeechRouteRequest route, AsrCallbacks callbacks);

    /**
     * 停止旧会话并按最新配置重新建立 ASR 识别会话（用于断线恢复或热切模型）。
     */
    void restartAsr(String sessionId, AiSpeechRouteRequest route, AsrCallbacks callbacks);

    /**
     * 向指定活跃 ASR 会话发送原始音频字节。
     */
    void sendAsrAudio(String sessionId, byte[] pcmData);

    /**
     * 指定 ASR 会话是否已就绪。
     */
    boolean isAsrReady(String sessionId);

    /**
     * 是否存在指定 sessionId 的活跃 ASR 会话。
     */
    boolean hasActiveAsrSession(String sessionId);

    /**
     * 停止并清理指定 ASR 会话（不存在时静默忽略）。
     */
    void stopAsr(String sessionId);

    /**
     * 将文本同步合成为音频字节（空白文本直接返回空数组）。
     */
    byte[] synthesize(AiSpeechRouteRequest route, String text);
}
