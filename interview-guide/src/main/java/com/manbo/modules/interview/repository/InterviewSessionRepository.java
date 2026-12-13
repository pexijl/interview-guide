package com.manbo.modules.interview.repository;

import com.manbo.common.model.AsyncTaskStatus;
import com.manbo.common.model.SessionStatus;
import com.manbo.modules.interview.dto.SessionListItemDTO;
import com.manbo.modules.interview.model.InterviewSession;
import com.manbo.modules.resume.model.Resume;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * 面试会话Repository
 */
@Repository
public interface InterviewSessionRepository extends JpaRepository<InterviewSession, Long> {

    /**
     * 根据会话ID查找
     */
    Optional<InterviewSession> findBySessionId(String sessionId);

    Optional<InterviewSession> findByRequestId(String requestId);

    /**
     * 根据会话ID查找（同时加载关联的简历）
     */
    @Query("SELECT s FROM InterviewSession s LEFT JOIN FETCH s.resume WHERE s.sessionId = :sessionId")
    Optional<InterviewSession> findBySessionIdWithResume(@Param("sessionId") String sessionId);

    /**
     * 根据简历查找所有面试记录
     */
    List<InterviewSession> findByResumeOrderByCreatedAtDesc(Resume resume);

    /**
     * 根据简历ID查找所有面试记录
     */
    List<InterviewSession> findByResumeIdOrderByCreatedAtDesc(Long resumeId);

    /**
     * 根据简历ID查找最近的面试记录（用于历史题去重）
     */
    List<InterviewSession> findTop10ByResumeIdOrderByCreatedAtDesc(Long resumeId);

    /**
     * 查找简历的未完成面试（CREATED或IN_PROGRESS状态）
     */
    Optional<InterviewSession> findFirstByResumeIdAndStatusInOrderByCreatedAtDesc(
            Long resumeId,
            List<SessionStatus> statuses
    );

    /**
     * 根据简历ID和状态查找会话
     */
    Optional<InterviewSession> findByResumeIdAndStatusIn(
            Long resumeId,
            List<SessionStatus> statuses
    );

    /**
     * 查找所有面试会话（按创建时间倒序）
     */
    List<InterviewSession> findAllByOrderByCreatedAtDesc();

    /**
     * 根据 skillId 查找最近的面试记录（用于通用模式历史题去重）
     */
    List<InterviewSession> findTop10BySkillIdOrderByCreatedAtDesc(String skillId);

    /**
     * 根据 resumeId + skillId 查找最近的面试记录（精确匹配）
     */
    List<InterviewSession> findTop10ByResumeIdAndSkillIdOrderByCreatedAtDesc(Long resumeId, String skillId);

    Optional<InterviewSession> findByUserIdAndRequestId(Long userId, String requestId);

    List<InterviewSession> findByUserIdOrderByCreatedAtDesc(Long userId);

    Optional<InterviewSession> findFirstByUserIdAndResumeIdAndStatusInOrderByCreatedAtDesc(
            Long userId,
            Long resumeId,
            List<SessionStatus> statuses
    );

    List<InterviewSession> findTop10ByUserIdAndSkillIdOrderByCreatedAtDesc(Long userId, String skillId);

    List<InterviewSession> findTop10ByUserIdAndResumeIdAndSkillIdOrderByCreatedAtDesc(
            Long userId, Long resumeId, String skillId);

    @Modifying
    @Transactional
    @Query("""
            UPDATE InterviewSession s
            SET s.evaluateStatus = com.manbo.common.model.AsyncTaskStatus.PROCESSING,
                s.evaluateError = null
            WHERE s.sessionId = :sessionId
              AND (s.evaluateStatus IS NULL
                   OR s.evaluateStatus = com.manbo.common.model.AsyncTaskStatus.PENDING
                   OR s.evaluateStatus = com.manbo.common.model.AsyncTaskStatus.FAILED)
            """)
    int claimForEvaluation(@Param("sessionId") String sessionId);

    /**
     * 轻量列表查询（仅投影标量列，避免加载 5 个 TEXT 大字段）
     */
    @Query("""
            SELECT new com.manbo.modules.interview.dto.SessionListItemDTO(
                s.sessionId, s.skillId, s.difficulty, s.resumeId,
                s.totalQuestions, s.status, s.evaluateStatus, s.evaluateError,
                s.overallScore, s.sourceType, s.knowledgeBaseId, s.interviewCategory,
                s.createdAt, s.completedAt
            )
            FROM InterviewSession s
            WHERE s.userId = :userId
            ORDER BY s.createdAt DESC
            """)
    List<SessionListItemDTO> findListItemsByUserIdOrderByCreatedAtDesc(@Param("userId") Long userId);

    /**
     * 轻量评估状态投影（供轮询接口，避免加载大字段与 answers）
     */
    @Query("""
            SELECT s.sessionId AS sessionId,
                   s.userId AS userId,
                   s.status AS status,
                   s.evaluateStatus AS evaluateStatus,
                   s.evaluateError AS evaluateError,
                   s.overallScore AS overallScore
            FROM InterviewSession s
            WHERE s.sessionId = :sessionId
            """)
    Optional<EvaluateStatusProjection> findEvaluateStatusBySessionId(@Param("sessionId") String sessionId);

    interface EvaluateStatusProjection {
        String getSessionId();

        Long getUserId();

        SessionStatus getStatus();

        AsyncTaskStatus getEvaluateStatus();

        String getEvaluateError();

        Integer getOverallScore();
    }

    /**
     * 批量统计每份简历的面试次数（列表页一次性聚合，避免逐份拉取大字段）
     */
    @Query("""
            SELECT s.resumeId, COUNT(s)
            FROM InterviewSession s
            WHERE s.resumeId IN :resumeIds
            GROUP BY s.resumeId
            """)
    List<Object[]> countByResumeIds(@Param("resumeIds") Collection<Long> resumeIds);
}
