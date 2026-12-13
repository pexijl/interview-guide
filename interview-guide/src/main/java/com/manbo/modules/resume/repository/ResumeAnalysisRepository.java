package com.manbo.modules.resume.repository;

import com.manbo.modules.resume.model.Resume;
import com.manbo.modules.resume.model.ResumeAnalysis;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

/**
 * 简历评测Repository
 */
@Repository
public interface ResumeAnalysisRepository extends JpaRepository<ResumeAnalysis, Long> {

    List<ResumeAnalysis> findByResumeOrderByAnalyzedAtDesc(Resume resume);

    ResumeAnalysis findFirstByResumeIdOrderByAnalyzedAtDesc(Long resumeId);

    List<ResumeAnalysis> findByResumeIdOrderByAnalyzedAtDesc(Long resumeId);

    boolean existsByResumeId(Long resumeId);

    /**
     * 批量查询每份简历最新一条评测的分数与时间（不加载 summary/strengthsJson/suggestionsJson 大字段）
     */
    @Query("""
            SELECT a.resume.id AS resumeId,
                   a.overallScore AS overallScore,
                   a.analyzedAt AS analyzedAt
            FROM ResumeAnalysis a
            WHERE a.resume.id IN :resumeIds
              AND a.id = (
                  SELECT MAX(a2.id)
                  FROM ResumeAnalysis a2
                  WHERE a2.resume.id = a.resume.id
              )
            """)
    List<LatestAnalysisProjection> findLatestScoreByResumeIds(@Param("resumeIds") Collection<Long> resumeIds);

    interface LatestAnalysisProjection {
        Long getResumeId();

        Integer getOverallScore();

        LocalDateTime getAnalyzedAt();
    }
}
