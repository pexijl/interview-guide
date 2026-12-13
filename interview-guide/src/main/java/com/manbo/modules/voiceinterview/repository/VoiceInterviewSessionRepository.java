package com.manbo.modules.voiceinterview.repository;

import com.manbo.modules.voiceinterview.model.VoiceInterviewSession;
import com.manbo.modules.voiceinterview.model.VoiceInterviewSessionStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 语音面试会话Repository
 */
@Repository
public interface VoiceInterviewSessionRepository extends JpaRepository<VoiceInterviewSession, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM VoiceInterviewSession s WHERE s.id = :sessionId")
    Optional<VoiceInterviewSession> findByIdForUpdate(@Param("sessionId") Long sessionId);

    /**
     * 根据用户ID查找所有会话，按开始时间倒序
     */
    List<VoiceInterviewSession> findByUserIdOrderByStartTimeDesc(String userId);

    /**
     * 查找指定状态且结束时间早于给定时间的会话
     * Note: Queries the AsyncTaskStatus field, not InterviewPhase
     */
    Optional<VoiceInterviewSession> findByStatusAndEndTimeBefore(
            com.manbo.common.model.AsyncTaskStatus status,
            LocalDateTime time
    );

    /**
     * Find all sessions for a user, ordered by update time
     */
    List<VoiceInterviewSession> findByUserIdOrderByUpdatedAtDesc(String userId);

    /**
     * Find sessions by user and status, ordered by update time
     */
    List<VoiceInterviewSession> findByUserIdAndStatusOrderByUpdatedAtDesc(
            String userId,
            VoiceInterviewSessionStatus status
    );

    List<VoiceInterviewSession> findByStatusAndStartTimeBefore(
            VoiceInterviewSessionStatus status,
            LocalDateTime time
    );

    List<VoiceInterviewSession> findByEvaluateStatusAndUpdatedAtBefore(
            com.manbo.common.model.AsyncTaskStatus evaluateStatus,
            LocalDateTime time
    );

    @Modifying
    @Transactional
    @Query("""
            UPDATE VoiceInterviewSession s
            SET s.evaluateStatus = com.manbo.common.model.AsyncTaskStatus.PROCESSING,
                s.evaluateError = null,
                s.updatedAt = CURRENT_TIMESTAMP
            WHERE s.id = :sessionId
              AND (s.evaluateStatus IS NULL
                   OR s.evaluateStatus = com.manbo.common.model.AsyncTaskStatus.PENDING
                   OR s.evaluateStatus = com.manbo.common.model.AsyncTaskStatus.FAILED)
            """)
    int claimForEvaluation(@Param("sessionId") Long sessionId);
}
