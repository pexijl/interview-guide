package com.manbo.modules.interview.dto;

import com.manbo.common.model.AsyncTaskStatus;
import com.manbo.common.model.SessionStatus;
import com.manbo.modules.interview.model.InterviewSession;

import java.time.LocalDateTime;

/**
 * 面试会话列表项 DTO（轻量，不含题目/答案等大字段）
 */
public record SessionListItemDTO(
        String sessionId,
        String skillId,
        String difficulty,
        Long resumeId,
        int totalQuestions,
        SessionStatus status,
        AsyncTaskStatus evaluateStatus,
        String evaluateError,
        Integer overallScore,
        String sourceType,
        Long knowledgeBaseId,
        String interviewCategory,
        LocalDateTime createdAt,
        LocalDateTime completedAt
) {
    public SessionListItemDTO(
            String sessionId,
            String skillId,
            String difficulty,
            Long resumeId,
            Integer totalQuestions,
            SessionStatus status,
            AsyncTaskStatus evaluateStatus,
            String evaluateError,
            Integer overallScore,
            String sourceType,
            Long knowledgeBaseId,
            String interviewCategory,
            LocalDateTime createdAt,
            LocalDateTime completedAt
    ) {
        this(
                sessionId, skillId, difficulty, resumeId,
                totalQuestions != null ? totalQuestions : 0,
                status, evaluateStatus, evaluateError, overallScore,
                sourceType, knowledgeBaseId, interviewCategory, createdAt, completedAt
        );
    }

    public static SessionListItemDTO from(InterviewSession e) {
        return new SessionListItemDTO(
                e.getSessionId(),
                e.getSkillId(),
                e.getDifficulty(),
                e.getResumeId(),
                e.getTotalQuestions() != null ? e.getTotalQuestions() : 0,
                e.getStatus(),
                e.getEvaluateStatus(),
                e.getEvaluateError(),
                e.getOverallScore(),
                e.getSourceType(),
                e.getKnowledgeBaseId(),
                e.getInterviewCategory(),
                e.getCreatedAt(),
                e.getCompletedAt()
        );
    }
}
