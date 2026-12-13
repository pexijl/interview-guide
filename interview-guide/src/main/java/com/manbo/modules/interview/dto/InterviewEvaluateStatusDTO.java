package com.manbo.modules.interview.dto;

import com.manbo.common.model.AsyncTaskStatus;
import com.manbo.common.model.SessionStatus;

/**
 * 轻量面试评估进度 DTO（用于前端轮询，不加载题目/答案/报告大字段）
 */
public record InterviewEvaluateStatusDTO(
        String sessionId,
        SessionStatus status,
        AsyncTaskStatus evaluateStatus,
        String evaluateError,
        Integer overallScore
) {
}
