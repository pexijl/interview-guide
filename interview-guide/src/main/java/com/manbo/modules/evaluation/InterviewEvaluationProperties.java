package com.manbo.modules.evaluation;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "app.interview.evaluation")
public class InterviewEvaluationProperties {

    private int batchSize = 4;
    /**
     * 单次评估内部多批次并行度上限（虚拟线程 + 信号量限流，避免触发上游 429）。
     */
    private int maxConcurrency = 3;
    /**
     * 评估 Prompt 中简历最大保留字符数。
     */
    private int maxResumeChars = 1500;
    /**
     * 单个批次中参考上下文最大保留字符数。
     */
    private int maxBatchReferenceChars = 3000;
    /**
     * 批次失败后按问答组二分重试的总开关；关闭即恢复整批降级行为。
     */
    private boolean fallbackSplitEnabled = true;
    /**
     * 一次评估共享的额外模型调用预算（只计批次重试，不计首轮与二次汇总）。
     */
    private int fallbackMaxExtraCalls = 6;
    /**
     * 可二分拆分的最小组数；小于该值按不可拆处理（整段再试一次）。
     */
    private int fallbackMinGroups = 2;
    private String systemPromptPath = "classpath:prompts/interview-evaluation-system.st";
    private String userPromptPath = "classpath:prompts/interview-evaluation-user.st";
    private String summarySystemPromptPath = "classpath:prompts/interview-evaluation-summary-system.st";
    private String summaryUserPromptPath = "classpath:prompts/interview-evaluation-summary-user.st";

    /**
     * 二次汇总阶段专用模型 ID（可选；配置后优先走该模型，例如低价快模型）。
     */
    private Long summaryModelId;
    /**
     * 二次汇总阶段专用供应商编码（可选；未配 summaryModelId 时生效）。
     */
    private String summaryProviderCode;
}
