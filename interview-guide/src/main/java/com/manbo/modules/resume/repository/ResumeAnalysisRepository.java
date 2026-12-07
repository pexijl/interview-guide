package com.manbo.modules.resume.repository;

import com.manbo.modules.resume.model.ResumeAnalysis;
import com.manbo.modules.resume.model.Resume;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 简历评测Repository
 */
@Repository
public interface ResumeAnalysisRepository extends JpaRepository<ResumeAnalysis, Long> {
    
    /**
     * 根据简历查找所有评测记录
     */
    List<ResumeAnalysis> findByResumeOrderByAnalyzedAtDesc(Resume resume);
    
    /**
     * 根据简历ID查找最新评测记录
     */
    ResumeAnalysis findFirstByResumeIdOrderByAnalyzedAtDesc(Long resumeId);
    
    /**
     * 根据简历ID查找所有评测记录
     */
    List<ResumeAnalysis> findByResumeIdOrderByAnalyzedAtDesc(Long resumeId);
}
