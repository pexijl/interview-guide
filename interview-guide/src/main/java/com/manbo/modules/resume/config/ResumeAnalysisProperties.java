package com.manbo.modules.resume.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "app.resume.analysis")
public class ResumeAnalysisProperties {

    private String systemPromptPath = "classpath:prompts/resume-analysis-system.st";
    private String userPromptPath = "classpath:prompts/resume-analysis-user.st";
    /**
     * 传给 LLM 的简历原文最大字符数（超过截断，避免极端超长文档拖慢或超窗）。
     */
    private int maxResumeChars = 8000;
}
