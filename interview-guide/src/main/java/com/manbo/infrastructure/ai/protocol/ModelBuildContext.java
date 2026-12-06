package com.manbo.infrastructure.ai.protocol;

import com.manbo.infrastructure.ai.model.AiScope;
import io.micrometer.observation.ObservationRegistry;
import org.springframework.web.client.RestClient;
import org.springframework.web.reactive.function.client.WebClient;

/**
 * 协议适配器构建模型与执行探活时的基础设施上下文。
 *
 * <p>由步骤 4 的 {@code AiClientFactory} 提供实现，内部按 {@link AiScope} 隔离两套全局共享连接池：
 * <ul>
 *   <li>{@link AiScope#SYSTEM}：允许回环与内网（本地/局域网 Ollama）；</li>
 *   <li>{@link AiScope#USER}：强制外部地址过滤（防 SSRF / DNS Rebinding）并禁用 3xx 重定向。</li>
 * </ul>
 * 适配器无需也不应自行关闭任何底层连接池。
 */
public interface ModelBuildContext {

    /**
     * 获取按 scope 隔离的 OpenAI SDK 底层 {@link com.openai.core.http.HttpClient}（底层复用共享 OkHttp 连接池）。
     */
    com.openai.core.http.HttpClient openAiHttpClient(AiScope scope, int timeoutMs);

    /**
     * 获取按 scope 隔离的 Anthropic SDK 底层 {@link com.anthropic.core.http.HttpClient}（复用共享 OkHttp 连接池）。
     */
    com.anthropic.core.http.HttpClient anthropicHttpClient(AiScope scope, int timeoutMs);

    /**
     * 获取按 scope 隔离的 {@link RestClient.Builder}（用于 Ollama 同步请求与通用 HTTP 探活）。
     */
    RestClient.Builder restClientBuilder(AiScope scope, int timeoutMs);

    /**
     * 获取按 scope 隔离的 {@link WebClient.Builder}（用于 Ollama 流式请求）。
     */
    WebClient.Builder webClientBuilder(AiScope scope, int timeoutMs);

    /**
     * Micrometer 观测注册表（永不为 null，未配置时返回 {@link ObservationRegistry#NOOP}）。
     */
    ObservationRegistry observationRegistry();
}
