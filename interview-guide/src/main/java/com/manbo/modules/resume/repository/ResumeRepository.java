package com.manbo.modules.resume.repository;

import com.manbo.common.model.AsyncTaskStatus;
import com.manbo.modules.resume.model.Resume;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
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
 * 简历Repository
 */
@Repository
public interface ResumeRepository extends JpaRepository<Resume, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM Resume r WHERE r.id = :id")
    Optional<Resume> findByIdForUpdate(@Param("id") Long id);

    /**
     * 根据文件哈希查找简历（用于去重）
     */
    Optional<Resume> findByFileHash(String fileHash);

    /**
     * 按当前用户 + 文件哈希查重
     */
    Optional<Resume> findByUserIdAndFileHash(Long userId, String fileHash);

    /**
     * 查询指定用户的全部简历（按上传时间倒序）
     */
    List<Resume> findByUserIdOrderByUploadedAtDesc(Long userId);

    /**
     * 检查文件哈希是否存在
     */
    boolean existsByFileHash(String fileHash);

    // ========== P1-07 条件状态更新（终态不被覆盖，多实例安全） ==========

    /**
     * PENDING → PROCESSING 条件领取，返回是否领取成功
     */
    @Transactional
    @Modifying
    @Query("UPDATE Resume r SET r.analyzeStatus = 'PROCESSING', "
            + "r.analyzeAttemptId = :attemptId, r.analyzeUpdatedAt = :now "
            + "WHERE r.id = :id AND r.analyzeStatus = 'PENDING'")
    int tryMarkAnalyzeProcessing(@Param("id") Long id, @Param("attemptId") String attemptId,
                                 @Param("now") LocalDateTime now);

    /**
     * 心跳：仍为 PROCESSING 才推进进展时间
     */
    @Transactional
    @Modifying
    @Query("UPDATE Resume r SET r.analyzeUpdatedAt = :now "
            + "WHERE r.id = :id AND r.analyzeStatus = 'PROCESSING' "
            + "AND r.analyzeAttemptId = :attemptId")
    int heartbeatAnalyzeProcessing(@Param("id") Long id, @Param("attemptId") String attemptId,
                                   @Param("now") LocalDateTime now);

    /**
     * PROCESSING → COMPLETED（非 PROCESSING 时 no-op）
     */
    @Transactional
    @Modifying
    @Query("UPDATE Resume r SET r.analyzeStatus = 'COMPLETED', r.analyzeError = null, "
            + "r.analyzeAttemptId = null, r.analyzeUpdatedAt = :now "
            + "WHERE r.id = :id AND r.analyzeStatus = 'PROCESSING' "
            + "AND r.analyzeAttemptId = :attemptId")
    int completeAnalyzeIfProcessing(@Param("id") Long id, @Param("attemptId") String attemptId,
                                    @Param("now") LocalDateTime now);

    /**
     * 当前执行代次 PROCESSING → FAILED。
     */
    @Transactional
    @Modifying
    @Query("UPDATE Resume r SET r.analyzeStatus = 'FAILED', r.analyzeError = :error, "
            + "r.analyzeAttemptId = null, r.analyzeUpdatedAt = :now "
            + "WHERE r.id = :id AND r.analyzeStatus = 'PROCESSING' "
            + "AND r.analyzeAttemptId = :attemptId")
    int failAnalyzeIfProcessing(@Param("id") Long id, @Param("attemptId") String attemptId,
                                @Param("error") String error, @Param("now") LocalDateTime now);

    /**
     * 尚未领取的 PENDING → FAILED，用于生产者或恢复补投失败。
     */
    @Transactional
    @Modifying
    @Query("UPDATE Resume r SET r.analyzeStatus = 'FAILED', r.analyzeError = :error, "
            + "r.analyzeAttemptId = null, r.analyzeUpdatedAt = :now "
            + "WHERE r.id = :id AND r.analyzeStatus = 'PENDING'")
    int failAnalyzeIfPending(@Param("id") Long id, @Param("error") String error,
                             @Param("now") LocalDateTime now);

    /**
     * PROCESSING → PENDING（重试重置）
     */
    @Transactional
    @Modifying
    @Query("UPDATE Resume r SET r.analyzeStatus = 'PENDING', r.analyzeAttemptId = null, "
            + "r.analyzeUpdatedAt = :now WHERE r.id = :id AND r.analyzeStatus = 'PROCESSING' "
            + "AND r.analyzeAttemptId = :attemptId")
    int resetAnalyzeToPending(@Param("id") Long id, @Param("attemptId") String attemptId,
                              @Param("now") LocalDateTime now);

    /**
     * 恢复补投前原子推进时间（PENDING 且早于阈值）
     */
    @Transactional
    @Modifying
    @Query("UPDATE Resume r SET r.analyzeUpdatedAt = :now WHERE r.id = :id AND r.analyzeStatus = 'PENDING' AND r.analyzeUpdatedAt < :threshold")
    int touchQueuedAnalyzeForRecovery(@Param("id") Long id, @Param("threshold") LocalDateTime threshold, @Param("now") LocalDateTime now);

    /**
     * PROCESSING 无进展超阈值 → PENDING
     */
    @Transactional
    @Modifying
    @Query("UPDATE Resume r SET r.analyzeStatus = 'PENDING', r.analyzeAttemptId = null, "
            + "r.analyzeUpdatedAt = :now WHERE r.id = :id AND r.analyzeStatus = 'PROCESSING' "
            + "AND r.analyzeUpdatedAt < :threshold")
    int resetStaleAnalyzeProcessing(@Param("id") Long id, @Param("threshold") LocalDateTime threshold, @Param("now") LocalDateTime now);

    /**
     * 恢复计数 +1
     */
    @Transactional
    @Modifying
    @Query("UPDATE Resume r SET r.analyzeRecoveryCount = r.analyzeRecoveryCount + 1 WHERE r.id = :id")
    int incrementAnalyzeRecoveryCount(@Param("id") Long id);

    /**
     * 手动重试清零恢复计数
     */
    @Transactional
    @Modifying
    @Query("UPDATE Resume r SET r.analyzeRecoveryCount = 0 WHERE r.id = :id")
    int resetAnalyzeRecoveryCount(@Param("id") Long id);

    /**
     * 卡住任务扫描（带每轮上限）
     */
    @Query("SELECT r FROM Resume r WHERE r.analyzeStatus = :status AND r.analyzeUpdatedAt < :threshold ORDER BY r.analyzeUpdatedAt ASC")
    List<Resume> findStaleByAnalyzeStatus(@Param("status") com.manbo.common.model.AsyncTaskStatus status,
                                          @Param("threshold") LocalDateTime threshold,
                                          Pageable pageable);

    /**
     * 轻量简历列表投影（不加载 resumeText 等大字段）
     */
    @Query("""
            SELECT r.id AS id,
                   r.originalFilename AS originalFilename,
                   r.fileSize AS fileSize,
                   r.uploadedAt AS uploadedAt,
                   r.accessCount AS accessCount,
                   r.analyzeStatus AS analyzeStatus,
                   r.analyzeError AS analyzeError
            FROM Resume r
            WHERE r.userId = :userId
            ORDER BY r.uploadedAt DESC
            """)
    List<ResumeListProjection> findListBaseByUserIdOrderByUploadedAtDesc(@Param("userId") Long userId);

    /**
     * 轻量分析状态投影（供前端轮询，不加载 resumeText 及历史列表）
     */
    @Query("""
            SELECT r.id AS id,
                   r.userId AS userId,
                   r.analyzeStatus AS analyzeStatus,
                   r.analyzeError AS analyzeError
            FROM Resume r
            WHERE r.id = :id
            """)
    Optional<AnalyzeStatusProjection> findAnalyzeStatusById(@Param("id") Long id);

    interface ResumeListProjection {
        Long getId();

        String getOriginalFilename();

        Long getFileSize();

        LocalDateTime getUploadedAt();

        Integer getAccessCount();

        AsyncTaskStatus getAnalyzeStatus();

        String getAnalyzeError();
    }

    interface AnalyzeStatusProjection {
        Long getId();

        Long getUserId();

        AsyncTaskStatus getAnalyzeStatus();

        String getAnalyzeError();
    }
}
