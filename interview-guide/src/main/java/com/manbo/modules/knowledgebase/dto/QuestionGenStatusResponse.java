package com.manbo.modules.knowledgebase.dto;

import com.manbo.modules.knowledgebase.model.QuestionGenStatus;
import com.manbo.modules.knowledgebase.config.QuestionGenerationConfig;

import java.time.LocalDateTime;

/**
 * 问题生成任务状态响应。
 */
public record QuestionGenStatusResponse(
    Long knowledgeBaseId,
    QuestionGenStatus questionGenStatus,
    String questionGenTaskId,
    QuestionGenerationConfig questionGenConfig,
    int savedCount,
    int skippedCount,
    String message,
    String error,
    LocalDateTime updatedAt
) {
}
