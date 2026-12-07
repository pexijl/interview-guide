package com.manbo.modules.resume.service;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.infrastructure.export.PdfExportService;
import com.manbo.infrastructure.file.FileStorageService;
import com.manbo.modules.interview.dto.InterviewHistoryItemDTO;
import com.manbo.modules.interview.mapper.InterviewMapper;
import com.manbo.modules.interview.service.InterviewPersistenceService;
import com.manbo.modules.resume.dto.ResumeAnalysisResponse;
import com.manbo.modules.resume.dto.ResumeDetailDTO;
import com.manbo.modules.resume.dto.ResumeListItemDTO;
import com.manbo.modules.resume.mapper.ResumeMapper;
import com.manbo.modules.resume.model.Resume;
import com.manbo.modules.resume.model.ResumeAnalysis;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 简历历史服务
 * 简历历史和导出简历分析报告
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ResumeHistoryService {

    private final ResumePersistenceService resumePersistenceService;
    private final InterviewPersistenceService interviewPersistenceService;
    private final PdfExportService pdfExportService;
    private final JsonMapper jsonMapper;
    private final ResumeMapper resumeMapper;
    private final InterviewMapper interviewMapper;
    private final FileStorageService fileStorageService;

    /**
     * 获取所有简历列表
     */
    public List<ResumeListItemDTO> getAllResumes() {
        List<Resume> resumes = resumePersistenceService.findAllResumes();

        return resumes.stream().map(resume -> {
            // 获取最新分析结果的分数
            Integer latestScore = null;
            LocalDateTime lastAnalyzedAt = null;
            Optional<ResumeAnalysis> analysisOpt = resumePersistenceService.getLatestAnalysis(resume.getId());
            if (analysisOpt.isPresent()) {
                ResumeAnalysis analysis = analysisOpt.get();
                latestScore = analysis.getOverallScore();
                lastAnalyzedAt = analysis.getAnalyzedAt();
            }

            // 获取面试次数
            int interviewCount = interviewPersistenceService.findByResumeId(resume.getId()).size();

            // 使用 MapStruct 映射
            return new ResumeListItemDTO(
                    resume.getId(),
                    resume.getOriginalFilename(),
                    resume.getFileSize(),
                    resume.getUploadedAt(),
                    resume.getAccessCount(),
                    latestScore,
                    lastAnalyzedAt,
                    interviewCount,
                    resume.getAnalyzeStatus(),
                    resume.getAnalyzeError()
            );
        }).toList();
    }

    /**
     * 获取简历详情（包含分析历史）
     */
    public ResumeDetailDTO getResumeDetail(Long id) {
        Resume resume = resumePersistenceService.getOwnedResumeOrThrow(id);

        // 获取所有分析记录，使用 MapStruct 批量转换
        List<ResumeAnalysis> analyses = resumePersistenceService.findAnalysesByResumeId(id);
        List<ResumeDetailDTO.AnalysisHistoryDTO> analysisHistory = resumeMapper.toAnalysisHistoryDTOList(
                analyses,
                this::extractStrengths,
                this::extractSuggestions
        );

        // 使用 InterviewMapper 转换面试历史
        List<InterviewHistoryItemDTO> interviewHistory = interviewMapper.toInterviewHistoryList(
                interviewPersistenceService.findByResumeId(id)
        );

        return new ResumeDetailDTO(
                resume.getId(),
                resume.getOriginalFilename(),
                resume.getFileSize(),
                resume.getContentType(),
                resume.getStorageUrl(),
                resume.getUploadedAt(),
                resume.getAccessCount(),
                resume.getResumeText(),
                resume.getAnalyzeStatus(),
                resume.getAnalyzeError(),
                analysisHistory,
                interviewHistory
        );
    }

    /**
     * 从 JSON 提取 strengths
     */
    private List<String> extractStrengths(ResumeAnalysis entity) {
        try {
            if (entity.getStrengthsJson() != null) {
                return jsonMapper.readValue(
                        entity.getStrengthsJson(),
                        new TypeReference<>() {
                        }
                );
            }
        } catch (JacksonException e) {
            log.error("解析 strengths JSON 失败", e);
        }
        return List.of();
    }

    /**
     * 从 JSON 提取 suggestions
     */
    private List<Object> extractSuggestions(ResumeAnalysis entity) {
        try {
            if (entity.getSuggestionsJson() != null) {
                return jsonMapper.readValue(
                        entity.getSuggestionsJson(),
                        new TypeReference<>() {
                        }
                );
            }
        } catch (JacksonException e) {
            log.error("解析 suggestions JSON 失败", e);
        }
        return List.of();
    }

    /**
     * 导出简历分析报告为PDF
     */
    public ExportResult exportAnalysisPdf(Long resumeId) {
        Resume resume = resumePersistenceService.getOwnedResumeOrThrow(resumeId);

        Optional<ResumeAnalysisResponse> analysisOpt = resumePersistenceService.getLatestAnalysisAsDTO(resumeId);
        if (analysisOpt.isEmpty()) {
            throw new BusinessException(ErrorCode.RESUME_ANALYSIS_NOT_FOUND);
        }

        try {
            byte[] pdfBytes = pdfExportService.exportResumeAnalysis(resume, analysisOpt.get());
            String filename = "简历分析报告_" + resume.getOriginalFilename() + ".pdf";

            return new ExportResult(pdfBytes, filename);
        } catch (Exception e) {
            log.error("导出PDF失败: resumeId={}", resumeId, e);
            throw new BusinessException(ErrorCode.EXPORT_PDF_FAILED, "导出PDF失败: " + e.getMessage());
        }
    }

    /**
     * 下载简历原文件（校验当前用户归属）
     */
    public ResumeFileDownload downloadResumeFile(Long resumeId) {
        Resume resume = resumePersistenceService.getOwnedResumeOrThrow(resumeId);
        String storageKey = resume.getStorageKey();
        if (storageKey == null || storageKey.isBlank()) {
            throw new BusinessException(ErrorCode.STORAGE_DOWNLOAD_FAILED, "文件存储信息不存在");
        }

        log.info("下载简历文件: id={}, filename={}", resumeId, resume.getOriginalFilename());
        byte[] content = fileStorageService.downloadFile(storageKey);
        String filename = (resume.getOriginalFilename() != null && !resume.getOriginalFilename().isBlank())
                ? resume.getOriginalFilename()
                : ("resume-" + resumeId);
        String contentType = (resume.getContentType() != null && !resume.getContentType().isBlank())
                ? resume.getContentType()
                : "application/octet-stream";

        return new ResumeFileDownload(content, filename, contentType);
    }

    /**
     * PDF导出结果
     */
    public record ExportResult(byte[] pdfBytes, String filename) {
    }

    /**
     * 简历原文件下载结果
     */
    public record ResumeFileDownload(byte[] content, String filename, String contentType) {
    }
}
