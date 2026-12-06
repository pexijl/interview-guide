package com.manbo.infrastructure.ai.model;

/**
 * AI 接入协议（Wire Protocol）。
 */
public enum AiProtocol {

    /**
     * OpenAI 兼容的 Chat Completions 协议。
     *
     * <p>端点：{@code POST /v1/chat/completions}。请求体为 {@code messages} 数组，
     * 无状态请求-响应。第三方 OpenAI 兼容厂商的对话能力通常都走此协议。</p>
     *
     * <p>适用能力：{@link AiModelType#CHAT}。</p>
     */
    OPENAI_CHAT_COMPLETIONS,

    /**
     * OpenAI Responses 协议。
     *
     * <p>端点：{@code POST /v1/responses}。与 Chat Completions 是<b>两套不同的 wire 协议</b>：
     * 支持有状态交互（{@code previous_response_id} / {@code store}）、内置工具
     * （web search、file search、code interpreter）、单次请求内多工具/智能体循环。
     * 客户端 SDK 也不同，故单独列出。</p>
     *
     * <p>适用能力：{@link AiModelType#CHAT}。</p>
     */
    OPENAI_RESPONSES,

    /**
     * OpenAI 兼容的 Embeddings 协议。
     *
     * <p>端点：{@code POST /v1/embeddings}。请求体为 {@code input} + {@code model}，
     * 响应为向量数组。虽与 {@link #OPENAI_CHAT_COMPLETIONS} 同属 OpenAI 兼容风格，
     * 但端点与数据结构不同，故单独列出。</p>
     *
     * <p>适用能力：{@link AiModelType#EMBEDDING}。</p>
     */
    OPENAI_EMBEDDINGS,

    /**
     * Anthropic Messages 原生协议。
     *
     * <p>端点：{@code POST /v1/messages}（Base URL 因厂商而异）。请求/响应结构
     * <b>非</b> OpenAI 兼容：系统提示词走顶层 {@code system} 字段而非 system role，
     * 内容块（text / image / tool_use / tool_result）结构独立。</p>
     *
     * <p>鉴权与版本头：默认 {@code x-api-key: <API Key>}（部分 SDK 兼容 Bearer）；
     * {@code anthropic-version} 为<b>必需请求头</b>，当前稳定版本 {@code 2026-10-21}，
     * 官方 SDK 自动注入，裸 HTTP 调用需手动设置。</p>
     *
     * <p>适用能力：{@link AiModelType#CHAT}。</p>
     */
    ANTHROPIC_MESSAGES,

    /**
     * Ollama 原生 Chat 协议。
     *
     * <p>端点：{@code POST /api/chat}（原生，<b>非</b> OpenAI 兼容）。请求/响应结构
     * 与 OpenAI 不同，例如 {@code messages} 结构、{@code stream} 默认行为、
     * {@code options} 参数（temperature、num_predict 等）均为 Ollama 自有格式。
     * 另有 {@code /api/generate} 用于单轮补全，本值主要覆盖多轮对话场景。</p>
     *
     * <p><b>与 {@link #OPENAI_CHAT_COMPLETIONS} 的区别</b>：Ollama 同时提供
     * {@code /v1/chat/completions} 兼容层。若走兼容层，应使用
     * {@link #OPENAI_CHAT_COMPLETIONS}；本值<b>仅</b>表示走 Ollama 原生 {@code /api/chat}，
     * 用于需要 Ollama 特有参数（如 {@code keep_alive}、{@code options.num_ctx}）的场景。</p>
     *
     * <p>适用能力：{@link AiModelType#CHAT}。
     */
    OLLAMA_CHAT,

    /**
     * Ollama 原生 Embeddings 协议。
     *
     * <p>端点：{@code POST /api/embed}（新版，支持批量 input）。旧版
     * {@code /api/embeddings} 已不推荐，新接入统一使用 {@code /api/embed}。
     * 请求/响应结构为 Ollama 自有格式，<b>非</b> OpenAI 兼容。</p>
     *
     * <p><b>与 {@link #OPENAI_EMBEDDINGS} 的区别</b>：Ollama 同时提供
     * {@code /v1/embeddings} 兼容层。走兼容层用 {@link #OPENAI_EMBEDDINGS}；
     * 本值仅表示走原生 {@code /api/embed}。</p>
     *
     * <p>适用能力：{@link AiModelType#EMBEDDING}。
     */
    OLLAMA_EMBED,

    /**
     * 阿里云百炼 DashScope 实时语音识别（WebSocket）协议。
     *
     * <p>端点：{@code wss://.../api-ws/v1/realtime}（{@code base_url} 填到 {@code /api-ws/v1}，
     * 默认 {@code endpoint_path = /realtime}）。采用长连接上行 PCM 音频流 + 服务端 VAD 自动断句。</p>
     *
     * <p>适用能力：{@link AiModelType#ASR}。</p>
     */
    ALIYUN_ASR_REALTIME,

    /**
     * 阿里云百炼 DashScope 实时语音合成（WebSocket）协议。
     *
     * <p>端点：{@code wss://.../api-ws/v1/realtime}（{@code base_url} 填到 {@code /api-ws/v1}，
     * 默认 {@code endpoint_path = /realtime}）。采用 {@code session.update + input_text_buffer.commit}
     * 协议下发 PCM 音频帧。</p>
     *
     * <p>适用能力：{@link AiModelType#TTS}。</p>
     */
    ALIYUN_TTS_REALTIME
}
