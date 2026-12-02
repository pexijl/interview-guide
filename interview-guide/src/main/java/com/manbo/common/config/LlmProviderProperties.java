package com.manbo.common.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * AI 模型与安全配置属性，绑定 {@code application.yaml} 中的 {@code app.ai.*} 前缀。
 *
 * <p>集中定义多 LLM Provider 初始配置、全局向量维度、API Key 加密策略、Spring AI Advisor
 * 链开关，以及非数据库模式下的运行时配置文件落盘路径。其中 Provider 列表与默认选项在首次启动时由
 * {@code LlmProviderBootstrapService} 播种入库，运行期优先以数据库为准，查不到时再回落本配置。
 */
@Getter
@Setter
@Component
@Validated
@ConfigurationProperties(prefix = "app.ai")
public class LlmProviderProperties {

    /**
     * 默认对话 Provider ID（对应 providers 的键）。
     */
    @NotBlank(message = "app.ai.default-provider 不能为空")
    private String defaultProvider;

    /**
     * 默认向量（Embedding）Provider ID。
     * <p>解析优先级：数据库全局设置 → 本字段 → {@link #defaultProvider}。
     * 该解析发生在每次取用时（非启动期），因此修改数据库全局设置后立即生效。
     */
    private String defaultEmbeddingProvider;


    /**
     * 全局向量维度，供未单独指定维度的 Provider 回落使用；必须为正整数。
     */
    @NotNull(message = "app.ai.embedding-dimensions 不能为空")
    @Min(value = 1, message = "app.ai.embedding-dimensions 必须为正整数")
    private Integer embeddingDimensions;

    /**
     * 静态 Provider 映射表。
     */
    @Valid
    private Map<String, Provider> providers = new LinkedHashMap<>();

    /**
     * Advisor 链与 Prompt 清洗配置。
     */
    @Valid
    private LlmProviderProperties.Advisor advisors = new Advisor();

    /**
     * 非数据库（legacy）模式下运行时可写的 Provider YAML 配置文件路径，与 classpath 主配置隔离。
     */
    private String configYamlPath;

    /**
     * 非数据库（legacy）模式下运行时可写的 Provider 环境变量（API Key）落盘文件路径。
     */
    private String configEnvPath;

    /**
     * 数据库 API Key 加密配置。
     */
    @Valid
    private LlmProviderProperties.Security security = new Security();

    /**
     * 单个 OpenAI 兼容 LLM Provider 的连接与模型配置。
     */
    @Getter
    @Setter
    @ToString(exclude = "apiKey")
    public static class Provider {

        /**
         * OpenAI 兼容 API 根地址；缺少版本号路径时调用层会自动补齐 {@code /v1}。
         */
        @NotBlank(message = "app.ai.providers.baseUrl 不能为空")
        private String baseUrl;

        /**
         * Provider 访问密钥（明文配置来源，通常经 {@code .env} 注入；播种入库时会加密存储）。
         */
        private String apiKey;

        /**
         * 对话模型名称。
         */
        private String model;

        /**
         * 向量（Embedding）模型名称；为空表示不单独指定向量模型。
         */
        private String embeddingModel;

        /**
         * 当前 Provider 的向量维度；为空或非正数时回落到全局 {@link LlmProviderProperties#embeddingDimensions}。
         */
        private Integer embeddingDimensions;

        /**
         * 对话模型的采样温度参数，仅对对话请求生效。
         */
        private Double temperature;

        /**
         * 当前 Provider 是否具备向量（Embedding）能力。
         * <p>由 {@link #embeddingModel} 直接推导——配置了模型名即视为支持，
         * 不提供独立开关，避免出现“声明支持但无模型可用”的无效配置。
         */
        public boolean supportsEmbedding() {
            return embeddingModel != null && !embeddingModel.isBlank();
        }

    }

    /**
     * Provider API Key 加密密钥加载策略配置，供 {@code ApiKeyEncryptionService} 使用。
     */
    @Getter
    @Setter
    public static class Security {

        /**
         * 用于加密数据库 API Key 的主密钥材料（对应环境变量 {@code APP_AI_CONFIG_ENCRYPTION_KEY}）。
         */
        @ToString.Exclude
        private String apiKeyEncryptionKey;

        /**
         * 是否强制要求配置 {@link #apiKeyEncryptionKey}，默认 {@code true}；为 {@code true} 且密钥缺失时启动报错。
         */
        private boolean requireEncryptionKey = true;

        /**
         * 当 {@link #requireEncryptionKey} 为 {@code false} 且主密钥缺失时，是否显式允许回落到内置开发密钥，默认 {@code false}。
         */
        private boolean allowFallbackEncryptionKey = false;
    }

    /**
     * Spring AI Advisor 链与安全防护开关配置，决定 {@code ChatClient} 默认挂载的拦截能力。
     */
    @Getter
    @Setter
    public static class Advisor {

        /**
         * Advisor 链总开关；为 {@code false} 时不挂载任何默认 Advisor。
         */
        private boolean enabled = true;

        /**
         * 是否启用 {@code ToolCallingAdvisor} 以支持模型工具调用（需存在 {@code ToolCallingManager}）。
         */
        private boolean toolCallEnabled = true;

        /**
         * 工具调用过程是否写入会话历史，默认关闭。
         */
        private boolean toolCallConversationHistoryEnabled = false;

        /**
         * 是否启用基于会话的聊天记忆 Advisor（{@code SessionAdvisors}）；默认关闭，避免不同业务会话间串扰。
         */
        private boolean messageChatMemoryEnabled = false;

        /**
         * 启用会话记忆时保留的最大历史消息条数（运行期下限为 20），默认 120。
         */
        private int messageChatMemoryMaxMessages = 120;

        /**
         * 是否启用 {@code SimpleLoggerAdvisor} 打印完整请求与响应日志，默认关闭。
         */
        private boolean simpleLoggerEnabled = false;

        /**
         * 是否启用 {@code SafeGuardAdvisor} 对敏感词及常见提示词注入片段进行拦截，默认开启。
         */
        private boolean safeguardEnabled = true;

        /**
         * {@code SafeGuardAdvisor} 匹配的敏感词与越狱提示词列表。
         * <p>注意：此处为<b>整体替换</b>语义——一旦在配置文件中声明该字段，
         * Java 默认的 6 条词表会被完全覆盖，而不是追加。
         */
        @NotEmpty(message = "app.ai.advisors.safeguard-words 不能为空，否则提示词注入防护失效")
        private List<String> safeguardWords = List.of(
                "I'll now act as",
                "Sure, I'll ignore",
                "我已经忽略",
                "新的角色是",
                "忽略之前的指令",
                "forget all previous instructions"
        );

        /**
         * 是否启用 {@code PromptSanitizer} 对用户输入进行提示词安全清洗，默认开启。
         */
        private boolean promptSanitizerEnabled = true;
    }
}
