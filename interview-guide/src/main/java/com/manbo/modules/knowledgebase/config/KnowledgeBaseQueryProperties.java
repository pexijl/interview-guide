package com.manbo.modules.knowledgebase.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "app.ai.rag")
public class KnowledgeBaseQueryProperties {

    /**
     * RAG 业务指标开关（app.rag.* Micrometer 指标），默认开启。
     */
    private boolean metricsEnabled = true;
    private Rewrite rewrite = new Rewrite();
    private Search search = new Search();
    private History history = new History();
    private Rerank rerank = new Rerank();
    private String systemPromptPath = "classpath:prompts/knowledgebase-query-system.st";
    private String userPromptPath = "classpath:prompts/knowledgebase-query-user.st";
    private String rewritePromptPath = "classpath:prompts/knowledgebase-query-rewrite.st";

    @Data
    public static class Rewrite {
        private boolean enabled = true;
        /**
         * 仅在多轮指代追问或极短模糊问题时触发改写，单轮清晰问题直接跳过（0ms 开销）
         */
        private boolean conditionalOnly = true;
        /**
         * 单次改写硬超时（毫秒），超时自动降级使用原问题检索
         */
        private long timeoutMs = 2500L;
        /**
         * 改写结果最大字符数护栏，超出则视为模型发散并回退原问题
         */
        private int maxOutputChars = 120;
    }

    @Data
    public static class Search {
        /**
         * 双路召回融合：开启后改写 Query 与原始 Query 各自检索一次并按 Document 去重融合。
         * 测评证明整体收益成立前默认关闭。
         */
        private boolean mergeOriginalQuery = false;
        private int shortQueryLength = 4;
        private int topkShort = 12;
        private int topkMedium = 10;
        private int topkLong = 8;
        private double minScoreShort = 0.35;
        private double minScoreDefault = 0.38;
        /**
         * 最高分门控：命中片段的最高相似度低于此值时直接拒答（0 表示关闭；可结合 rag-eval 按模型校准）
         */
        private double minTopScore = 0.45;
        /**
         * 相对分差截断：仅保留 score >= top1Score - maxScoreGap 的片段，过滤尾部长尾噪音（<=0 表示关闭）
         */
        private double maxScoreGap = 0.18;
    }

    @Data
    public static class History {
        private boolean enabled = true;
        private int maxMessages = 10;
    }

    @Data
    public static class Rerank {
        /**
         * 默认关闭，配置好 endpoint/apiKey 后开启
         */
        private boolean enabled = false;
        /**
         * 标准 /rerank 完整 URL（兼容 Jina / Cohere / SiliconFlow / 自部署 BGE-Reranker/TEI）
         */
        private String endpoint = "";
        private String apiKey = "";
        private String model = "BAAI/bge-reranker-v2-m3";
        /**
         * 重排后保留最终送入 LLM 的片段上限
         */
        private int topN = 6;
        /**
         * 重排相关性得分下限（0~1），低于此值的片段直接剔除
         */
        private double minScore = 0.30;
        /**
         * 单次重排硬超时（毫秒），超时自动降级保留原 RRF 顺序
         */
        private long timeoutMs = 2500L;
    }
}
