package com.manbo.modules.aiprovider.model;

/**
 * AI 提供商厂商类型。
 */
public enum AiVendorType {

    /**
     * OpenAI 官方。
     *
     * <p>统一 Base URL 为 {@code https://api.openai.com/v1}，鉴权统一使用
     * {@code Authorization: Bearer <API Key>}，但根据具体 Wire 协议不同，实际请求端点分为两类：</p>
     * <ul>
     *   <li><b>Chat Completions API</b>：请求端点为
     *       {@code https://api.openai.com/v1/chat/completions}。
     *       这是长期存在、被广泛兼容的经典对话接口，采用 {@code messages} 数组
     *       （system / user / assistant / tool 角色），无状态请求-响应模式，
     *       第三方“OpenAI 兼容”服务大多复刻的就是这一 Wire 格式。</li>
     *   <li><b>Responses API</b>：请求端点为
     *       {@code https://api.openai.com/v1/responses}。
     *       这是 OpenAI 在 Chat Completions 基础上推出的新一代基础 API，
     *       支持有状态交互、内置工具（web search、file search、code interpreter 等）、
     *       单次请求内多工具/智能体循环，并可通过 {@code previous_response_id} 或
     *       {@code store: true} 跨轮次保留上下文与推理状态。OpenAI 官方将其定位为
     *       新项目优先使用的主接口，Chat Completions 则继续作为兼容性兜底。</li>
     * </ul>
     */
    OPENAI,

    /**
     * Anthropic（Claude 系列）。
     *
     * <p>协议：Anthropic Messages 原生协议
     *
     * <p><b>接入信息</b>：</p>
     * <ul>
     *   <li>Base URL：{@code https://api.anthropic.com}；
     *       实际请求端点（Messages API）：{@code https://api.anthropic.com/v1/messages}。
     *       所有文本、图像、工具调用、思考（thinking）等内容均通过这一个端点收发。</li>
     *   <li>鉴权：默认 {@code x-api-key: <API Key>}；部分 SDK 新版本与第三方兼容实现
     *       也接受 {@code Authorization: Bearer <API Key>}。</li>
     *   <li>版本头：{@code anthropic-version} 为<b>必需请求头</b>，
     *       当前稳定版本为 {@code 2026-10-21}（旧版本 {@code 2023-06-01} 正在迁移中）。
     *       使用官方 SDK 时由 SDK 自动注入；直接调用 HTTP 时必须手动设置。</li>
     * </ul>
     *
     * <p><b>协议特点</b>：Messages API 为无状态、多轮对话设计，单次请求由 {@code model}、
     * {@code max_tokens}、{@code messages}（role: user / assistant）驱动；系统提示词通过
     * 顶层 {@code system} 字段传入，而非 system role。原生支持流式输出（SSE）、
     * 工具调用（tool_use / tool_result）、视觉（JPEG/PNG/GIF/WebP 图像输入）与 PDF 文档输入。
     * 部分高级能力需通过 {@code anthropic-beta} 头按需启用。</p>
     */
    ANTHROPIC,

    /**
     * 阿里云百炼（Model Studio / MaaS）业务空间专属域名。
     *
     * <p><b>域名变更说明</b>：原共享域名 {@code dashscope.aliyuncs.com} 已进入维护状态，
     * 新业务统一迁移到业务空间专属域名
     * {@code https://{workspaceId}.{region}.maas.aliyuncs.com}，
     * 其中 {@code workspaceId} 形如 {@code llm-xxx}，{@code region} 如 {@code cn-beijing}。
     * 专属域名具备更高并发与网络隔离能力。</p>
     *
     * <p><b>本厂商支持三种接入协议</b>，路径后缀不同，可按业务需要选用：</p>
     * <ul>
     *   <li><b>OpenAI 兼容协议</b>：{@code https://{workspaceId}.{region}.maas.aliyuncs.com/compatible-mode/v1}
     *       <br>可直接复用 OpenAI SDK / Spring AI，鉴权 {@code Authorization: Bearer <API Key>}。</li>
     *   <li><b>DashScope 原生协议</b>：{@code https://{workspaceId}.{region}.maas.aliyuncs.com/api/v1}
     *       <br>走 DashScope SDK，使用百炼 API Key 鉴权。</li>
     *   <li><b>Anthropic 兼容协议</b>：{@code https://{workspaceId}.{region}.maas.aliyuncs.com/apps/anthropic}
     *       <br>可复用 Anthropic SDK，鉴权 {@code x-api-key: <API Key>}（亦兼容 Bearer）。</li>
     * </ul>
     *
     * <p><b>协议维度说明</b>：本枚举只表达"厂商"，不表达"协议"。同一 {@code ALIYUN_BAILIAN}
     * 配置需额外通过配置项（如 {@code protocol} 字段）指明走上述哪一种协议，
     * Endpoint 由 {@code vendor + protocol + workspaceId + region} 共同决定。
     * 若系统暂只支持 OpenAI 兼容一种，则 {@code protocol} 可缺省为 OpenAI 兼容。</p>
     *
     * <p>配置要求：{@code workspaceId} 与 {@code region} 为必填，缺一不可拼出 Endpoint。</p>
     */
    ALIYUN_BAILIAN,

    /**
     * DeepSeek 官方。
     *
     * <p>DeepSeek 同时兼容多种主流 API 协议，可按需选用：</p>
     * <ul>
     *   <li><b>OpenAI 兼容协议</b>：Base URL 为 {@code https://api.deepseek.com}，
     *       可直接复用 OpenAI SDK / Spring AI。注意官方 Base URL 本身不带 {@code /v1}，
     *       SDK 通常会在其后自行拼接 {@code /chat/completions} 等路径[reference:0]。</li>
     *   <li><b>Responses API</b>：DeepSeek 同样支持 OpenAI 的 Responses 协议格式，
     *       底层端点与 OpenAI 兼容模式一致，可复用相同的 Base URL 与鉴权方式[reference:1]。</li>
     *   <li><b>Anthropic Messages 协议</b>：Base URL 为 {@code https://api.deepseek.com/anthropic}，
     *       可使用 Anthropic SDK 访问，SDK 会自动追加 {@code /v1/messages} 等路径；
     *       鉴权支持 {@code x-api-key} 或 {@code Authorization: Bearer} 两种方式[reference:2][reference:3]。</li>
     * </ul>
     *
     * <p>鉴权：统一使用 DeepSeek API Key，OpenAI 兼容模式走
     * {@code Authorization: Bearer <API Key>}，Anthropic 模式兼容 {@code x-api-key} 头。</p>
     */
    DEEPSEEK,

    /**
     * Ollama 本地/自托管推理服务。
     *
     * <p>协议：OpenAI 兼容协议（Ollama 提供的 {@code /v1} 兼容层）；
     * Endpoint：用户部署地址，默认 {@code http://localhost:11434/v1}；
     * 鉴权：通常<b>无</b>（本地部署），若开启反向代理鉴权则按 OpenAI 兼容方式传 Token。</p>
     */
    // TODO: 理论上仅供服务端, 不会提供给用户
    OLLAMA,

    /**
     * 自定义 OpenAI 兼容接入点。
     *
     * <p>用于接入<b>不属于以上任何已知厂商</b>、但提供 OpenAI 兼容协议的第三方服务
     * （如自建网关、聚合平台、其他云厂商的兼容接口等）。
     * Endpoint 完全由用户填写；鉴权按 OpenAI 兼容方式传 Bearer Token（允许为空）。</p>
     */
    CUSTOM
}
