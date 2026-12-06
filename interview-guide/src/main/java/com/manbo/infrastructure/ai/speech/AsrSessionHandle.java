package com.manbo.infrastructure.ai.speech;

/**
 * 单条实时 ASR 长连接会话句柄，由具体 {@link RealtimeAsrProvider} 创建并交由 {@link DefaultAiSpeechGateway} 托管生命周期。
 */
public interface AsrSessionHandle extends AutoCloseable {

    /**
     * 连接是否已完成握手与会话配置、可接收音频流。
     */
    boolean isReady();

    /**
     * 阻塞等待会话就绪。
     *
     * @param timeoutMs 最大等待毫秒数
     * @return 在超时前就绪返回 {@code true}，否则 {@code false}
     */
    boolean awaitReady(long timeoutMs) throws InterruptedException;

    /**
     * 发送原始音频字节（如 16kHz PCM）。
     */
    void sendAudio(byte[] pcmData);

    /**
     * 优雅结束会话并关闭底层连接（必须幂等，不向外抛出受检异常）。
     */
    @Override
    void close();
}
