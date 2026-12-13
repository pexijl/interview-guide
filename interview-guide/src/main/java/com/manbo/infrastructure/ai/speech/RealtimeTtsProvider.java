package com.manbo.infrastructure.ai.speech;

import com.manbo.infrastructure.ai.protocol.AiProtocolAdapter;
import com.manbo.infrastructure.ai.runtime.ResolvedAiConfig;

/**
 * 实时语音合成（TTS）协议 SPI。
 *
 * <p>继承 {@link AiProtocolAdapter}，实现类标注 {@code @Component} 后自动接入统一协议注册表与探活链路。</p>
 */
public interface RealtimeTtsProvider extends AiProtocolAdapter {

    /**
     * 按本次解析出的不可变配置将文本同步合成为音频字节（如 PCM）。
     *
     * <p>实现类必须保持无状态，连接地址、API Key、模型名、音色/语速/音量与超时均从 {@code config} 读取。</p>
     *
     * @param config 已解析并解密的不可变运行时配置
     * @param text   待合成的非空文本
     * @return 合成后的音频字节数组
     */
    byte[] synthesize(ResolvedAiConfig config, String text);
}
