package com.manbo.modules.knowledgebase.config;

/**
 * 知识库题目生成参数快照。
 */
public record QuestionGenerationConfig(
    String difficulty,
    int questionCount,
    int followUpCount,
    int categoryLimit,
    String aiProvider
) {
}
