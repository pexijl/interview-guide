package com.manbo.modules.resume.service;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.infrastructure.file.FileHashService;
import com.manbo.modules.auth.security.ResourceOwnershipGuard;
import com.manbo.modules.resume.dto.ResumeAnalysisResponse;
import com.manbo.modules.resume.mapper.ResumeMapper;
import com.manbo.modules.resume.model.Resume;
import com.manbo.modules.resume.model.ResumeAnalysis;
import com.manbo.modules.resume.repository.ResumeAnalysisRepository;
import com.manbo.modules.resume.repository.ResumeRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

import static com.manbo.common.model.AsyncTaskStatus.PROCESSING;

/**
 * 简历持久化服务
 * 简历和评测结果的持久化，简历删除时删除所有关联数据
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ResumePersistenceService {

    private final ResumeRepository resumeRepository;
    private final ResumeAnalysisRepository analysisRepository;
    private final JsonMapper jsonMapper;
    private final ResumeMapper resumeMapper;
    private final FileHashService fileHashService;
    private final ResourceOwnershipGuard ownershipGuard;
    
    /**
     * 检查简历是否已存在（基于文件内容hash）
     * 
     * @param file 上传的文件
     * @return 如果存在返回已有的简历实体，否则返回空
     */
    public Optional<Resume> findExistingResume(MultipartFile file) {
        try {
            Long userId = ownershipGuard.currentUserId();
            String fileHash = fileHashService.calculateHash(file);
            Optional<Resume> existing = resumeRepository.findByUserIdAndFileHash(userId, fileHash);

            if (existing.isPresent()) {
                log.info("检测到重复简历: userId={}, hash={}", userId, fileHash);
                Resume resume = existing.get();
                resume.incrementAccessCount();
                resumeRepository.save(resume);
            }

            return existing;
        } catch (Exception e) {
            log.error("检查简历重复时出错: {}", e.getMessage());
            return Optional.empty();
        }
    }
    
    /**
     * 保存新简历
     */
    @Transactional(rollbackFor = Exception.class)
    public Resume saveResume(MultipartFile file, String resumeText,
                             String storageKey, String storageUrl) {
        try {
            String fileHash = fileHashService.calculateHash(file);

            Resume resume = new Resume();
            resume.setUserId(ownershipGuard.currentUserId());
            resume.setFileHash(fileHash);
            resume.setOriginalFilename(file.getOriginalFilename());
            resume.setFileSize(file.getSize());
            resume.setContentType(file.getContentType());
            resume.setStorageKey(storageKey);
            resume.setStorageUrl(storageUrl);
            resume.setResumeText(resumeText);
            // 进展时间初始化：NULL 会被 stale 扫描的阈值比较排除
            resume.setAnalyzeUpdatedAt(java.time.LocalDateTime.now());

            Resume saved = resumeRepository.save(resume);
            log.info("简历已保存: id={}, hash={}", saved.getId(), fileHash);
            
            return saved;
        } catch (Exception e) {
            log.error("保存简历失败: {}", e.getMessage(), e);
            throw new BusinessException(ErrorCode.RESUME_UPLOAD_FAILED, "保存简历失败");
        }
    }
    
    /**
     * 回填简历正文（独立短事务，供 Stream 消费者从 RustFS 恢复文本后使用）
     */
    @Transactional(rollbackFor = Exception.class)
    public void updateResumeText(Long resumeId, String resumeText) {
        Resume resume = resumeRepository.findById(resumeId)
            .orElseThrow(() -> new BusinessException(ErrorCode.RESUME_NOT_FOUND, "简历不存在"));
        resume.setResumeText(resumeText);
        resumeRepository.save(resume);
    }

    /**
     * 保存简历评测结果
     */
    @Transactional(rollbackFor = Exception.class)
    public ResumeAnalysis saveAnalysis(Resume resume, ResumeAnalysisResponse analysis) {
        return saveAnalysisInternal(resume, analysis);
    }

    private ResumeAnalysis saveAnalysisInternal(Resume resume,
                                                ResumeAnalysisResponse analysis) {
        try {
            // 使用 MapStruct 映射基础字段
            ResumeAnalysis entity = resumeMapper.toAnalysisEntity(analysis);
            entity.setResume(resume);

            // JSON 字段需要手动序列化
            entity.setStrengthsJson(jsonMapper.writeValueAsString(analysis.strengths()));
            entity.setSuggestionsJson(jsonMapper.writeValueAsString(analysis.suggestions()));

            ResumeAnalysis saved = analysisRepository.save(entity);
            log.info("简历评测结果已保存: analysisId={}, resumeId={}, score={}",
                    saved.getId(), resume.getId(), analysis.overallScore());

            return saved;
        } catch (JacksonException e) {
            log.error("序列化评测结果失败: {}", e.getMessage(), e);
            throw new BusinessException(ErrorCode.RESUME_ANALYSIS_FAILED, "保存评测结果失败");
        }
    }

    /**
     * 锁定简历行并校验当前执行代次后保存分析，防止超时回收后的旧消费者落库。
     */
    @Transactional(rollbackFor = Exception.class)
    public ResumeAnalysis saveAnalysisIfOwned(Long resumeId, String attemptId,
                                              ResumeAnalysisResponse analysis) {
        Resume resume = resumeRepository.findByIdForUpdate(resumeId)
            .orElseThrow(() -> new BusinessException(ErrorCode.RESUME_NOT_FOUND, "简历不存在"));
        if (resume.getAnalyzeStatus() != PROCESSING
            || !Objects.equals(resume.getAnalyzeAttemptId(), attemptId)) {
            throw new BusinessException(ErrorCode.RESUME_ANALYSIS_FAILED, "简历分析任务执行权已失效");
        }
        resume.setAnalyzeUpdatedAt(java.time.LocalDateTime.now());
        resumeRepository.save(resume);
        return saveAnalysisInternal(resume, analysis);
    }
    
    /**
     * 获取简历的最新评测结果
     */
    public Optional<ResumeAnalysis> getLatestAnalysis(Long resumeId) {
        return Optional.ofNullable(analysisRepository.findFirstByResumeIdOrderByAnalyzedAtDesc(resumeId));
    }
    
    /**
     * 获取简历的最新评测结果（返回DTO）
     */
    public Optional<ResumeAnalysisResponse> getLatestAnalysisAsDTO(Long resumeId) {
        return getLatestAnalysis(resumeId).map(this::entityToDTO);
    }
    
    /**
     * 获取所有简历列表
     */
    public List<Resume> findAllResumes() {
        return resumeRepository.findByUserIdOrderByUploadedAtDesc(ownershipGuard.currentUserId());
    }

    /**
     * 轻量简历列表投影（不加载 resumeText 大字段）
     */
    public List<ResumeRepository.ResumeListProjection> findAllResumeListBase() {
        return resumeRepository.findListBaseByUserIdOrderByUploadedAtDesc(ownershipGuard.currentUserId());
    }

    /**
     * 批量获取每份简历最新一条评测的分数与时间
     */
    public java.util.Map<Long, ResumeAnalysisRepository.LatestAnalysisProjection> findLatestScoresByResumeIds(
            java.util.Collection<Long> resumeIds) {
        if (resumeIds == null || resumeIds.isEmpty()) {
            return java.util.Map.of();
        }
        return analysisRepository.findLatestScoreByResumeIds(resumeIds).stream()
                .collect(java.util.stream.Collectors.toMap(
                        ResumeAnalysisRepository.LatestAnalysisProjection::getResumeId,
                        p -> p,
                        (a, b) -> a
                ));
    }

    /**
     * 轻量查询当前用户可访问简历的分析进度
     */
    public com.manbo.modules.resume.dto.ResumeAnalyzeStatusDTO getOwnedAnalyzeStatusOrThrow(Long id) {
        ResumeRepository.AnalyzeStatusProjection proj = resumeRepository.findAnalyzeStatusById(id)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESUME_NOT_FOUND));
        ownershipGuard.assertOwnerOrAdmin(proj.getUserId(), "简历");
        boolean hasAnalysis = proj.getAnalyzeStatus() == com.manbo.common.model.AsyncTaskStatus.COMPLETED
                || (proj.getAnalyzeStatus() == null && analysisRepository.existsByResumeId(id));
        return new com.manbo.modules.resume.dto.ResumeAnalyzeStatusDTO(
                proj.getId(),
                proj.getAnalyzeStatus(),
                proj.getAnalyzeError(),
                hasAnalysis
        );
    }

    /**
     * 读取并校验当前用户对该简历的访问权（供所有用户侧接口复用，含跨模块调用）。
     */
    public Resume getOwnedResumeOrThrow(Long id) {
        Resume resume = resumeRepository.findById(id)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESUME_NOT_FOUND));
        ownershipGuard.assertOwnerOrAdmin(resume.getUserId(), "简历");
        return resume;
    }
    
    /**
     * 获取简历的所有评测记录
     */
    public List<ResumeAnalysis> findAnalysesByResumeId(Long resumeId) {
        return analysisRepository.findByResumeIdOrderByAnalyzedAtDesc(resumeId);
    }
    
    /**
     * 将实体转换为DTO
     */
    public ResumeAnalysisResponse entityToDTO(ResumeAnalysis entity) {
        try {
            List<String> strengths = jsonMapper.readValue(
                entity.getStrengthsJson() != null ? entity.getStrengthsJson() : "[]",
                    new TypeReference<>() {
                    }
            );
            
            List<ResumeAnalysisResponse.Suggestion> suggestions = jsonMapper.readValue(
                entity.getSuggestionsJson() != null ? entity.getSuggestionsJson() : "[]",
                    new TypeReference<>() {
                    }
            );
            
            return new ResumeAnalysisResponse(
                entity.getOverallScore(),
                resumeMapper.toScoreDetail(entity),  // 使用MapStruct自动映射
                entity.getSummary(),
                strengths,
                suggestions,
                entity.getResume().getResumeText()
            );
        } catch (JacksonException e) {
            log.error("反序列化评测结果失败: {}", e.getMessage());
            throw new BusinessException(ErrorCode.RESUME_ANALYSIS_FAILED, "获取评测结果失败");
        }
    }
    
    /**
     * 根据ID获取简历
     */
    public Optional<Resume> findById(Long id) {
        return resumeRepository.findById(id);
    }
    
    /**
     * 删除简历及其所有关联数据
     * 包括：简历分析记录、面试会话（会自动删除面试答案）
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteResume(Long id) {
        Optional<Resume> resumeOpt = resumeRepository.findById(id);
        if (resumeOpt.isEmpty()) {
            throw new BusinessException(ErrorCode.RESUME_NOT_FOUND);
        }
        
        Resume resume = resumeOpt.get();
        
        // 1. 删除所有简历分析记录
        List<ResumeAnalysis> analyses = analysisRepository.findByResumeIdOrderByAnalyzedAtDesc(id);
        if (!analyses.isEmpty()) {
            analysisRepository.deleteAll(analyses);
            log.info("已删除 {} 条简历分析记录", analyses.size());
        }
        
        // 2. 删除简历实体（面试会话会在服务层删除）
        resumeRepository.delete(resume);
        log.info("简历已删除: id={}, filename={}", id, resume.getOriginalFilename());
    }
}
