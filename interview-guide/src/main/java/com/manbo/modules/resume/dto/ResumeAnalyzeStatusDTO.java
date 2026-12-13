package com.manbo.modules.resume.dto;

import com.manbo.common.model.AsyncTaskStatus;

/**
 * 轻量简历分析进度 DTO（供前端轮询，不加载简历正文与历史分析详情）
 */
public record ResumeAnalyzeStatusDTO(
        Long id,
        AsyncTaskStatus analyzeStatus,
        String analyzeError,
        boolean hasAnalysis
) {
}
