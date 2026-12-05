package com.manbo.modules.knowledgebase.dto;

import com.manbo.modules.knowledgebase.model.KnowledgeBaseQuestionStatus;
import jakarta.validation.constraints.NotNull;

public record UpdateKnowledgeBaseQuestionStatusRequest(
    @NotNull(message = "题目状态不能为空")
    KnowledgeBaseQuestionStatus status
) {
}
