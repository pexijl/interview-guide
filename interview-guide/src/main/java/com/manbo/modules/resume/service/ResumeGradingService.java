package com.manbo.modules.resume.service;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.infrastructure.ai.gateway.AiChatRequest;
import com.manbo.infrastructure.ai.gateway.AiGatewayService;
import com.manbo.infrastructure.ai.runtime.ChatProfile;
import com.manbo.modules.resume.config.ResumeAnalysisProperties;
import com.manbo.modules.resume.dto.ResumeAnalysisResponse;
import com.manbo.modules.resume.dto.ResumeAnalysisResponse.ScoreDetail;
import com.manbo.modules.resume.dto.ResumeAnalysisResponse.Suggestion;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 简历评分服务
 */
@Slf4j
@Service
public class ResumeGradingService {

    private final AiGatewayService aiGatewayService;
    private final PromptTemplate systemPromptTemplate;
    private final PromptTemplate userPromptTemplate;
    private final BeanOutputConverter<ResumeAnalysisResponseDTO> outputConverter;
    private final int maxResumeChars;

    public ResumeGradingService(
            AiGatewayService aiGatewayService,
            ResumeAnalysisProperties properties,
            ResourceLoader resourceLoader) throws IOException {
        this.aiGatewayService = aiGatewayService;
        this.systemPromptTemplate = new PromptTemplate(
                resourceLoader.getResource(properties.getSystemPromptPath())
                        .getContentAsString(StandardCharsets.UTF_8)
        );
        this.userPromptTemplate = new PromptTemplate(
                resourceLoader.getResource(properties.getUserPromptPath())
                        .getContentAsString(StandardCharsets.UTF_8)
        );
        this.outputConverter = new BeanOutputConverter<>(ResumeAnalysisResponseDTO.class);
        this.maxResumeChars = Math.max(1000, properties.getMaxResumeChars());
    }

    /**
     * 分析简历并返回评分和建议
     *
     * @param resumeText 简历文本内容
     * @return 分析结果
     */
    public ResumeAnalysisResponse analyzeResume(String resumeText) {
        if (resumeText == null || resumeText.isBlank()) {
            throw new BusinessException(ErrorCode.RESUME_PARSE_FAILED, "简历文本内容为空，无法分析");
        }
        long startMs = System.currentTimeMillis();
        String effectiveText = resumeText.length() > maxResumeChars
                ? resumeText.substring(0, maxResumeChars) + "\n...(简历内容过长，已截断)"
                : resumeText;
        log.info("开始分析简历，原始长度: {} 字符，送审长度: {} 字符", resumeText.length(), effectiveText.length());

        try {
            String systemPrompt = systemPromptTemplate.render();

            Map<String, Object> variables = new HashMap<>();
            variables.put("resumeText", effectiveText);
            String userPrompt = userPromptTemplate.render(variables);

            String systemPromptWithFormat = systemPrompt + "\n\n" + outputConverter.getFormat();

            ResumeAnalysisResponseDTO dto = aiGatewayService.structured(
                    AiChatRequest.builder()
                            .scene("RESUME_ANALYSIS")
                            .chatProfile(ChatProfile.PLAIN)
                            .systemPrompt(systemPromptWithFormat)
                            .userPrompt(userPrompt)
                            .logContext("简历分析")
                            .build(),
                    outputConverter,
                    ErrorCode.RESUME_ANALYSIS_FAILED, "简历分析失败：", log
            );

            ResumeAnalysisResponse result = convertToResponse(dto, resumeText);
            log.info("简历分析完成: overallScore={}, systemChars={}, userChars={}, elapsedMs={}",
                    result.overallScore(), systemPromptWithFormat.length(), userPrompt.length(),
                    System.currentTimeMillis() - startMs);

            return result;
        } catch (BusinessException e) {
            log.error("简历分析业务异常: elapsedMs={}", System.currentTimeMillis() - startMs, e);
            throw e;
        } catch (Exception e) {
            log.error("简历分析失败: elapsedMs={}", System.currentTimeMillis() - startMs, e);
            throw new BusinessException(ErrorCode.RESUME_ANALYSIS_FAILED, "简历分析失败，请稍后重试", e);
        }
    }

    /**
     * 转换DTO为业务对象
     */
    private ResumeAnalysisResponse convertToResponse(ResumeAnalysisResponseDTO dto, String originalText) {
        if (dto == null || dto.scoreDetail() == null) {
            throw new BusinessException(ErrorCode.RESUME_ANALYSIS_FAILED, "简历分析结果结构不完整");
        }
        ScoreDetail scoreDetail = new ScoreDetail(
                dto.scoreDetail().contentScore(),
                dto.scoreDetail().structureScore(),
                dto.scoreDetail().skillMatchScore(),
                dto.scoreDetail().expressionScore(),
                dto.scoreDetail().projectScore()
        );

        List<String> strengths = dto.strengths() != null ? dto.strengths() : List.of();
        List<Suggestion> suggestions = dto.suggestions() != null
                ? dto.suggestions().stream()
                .filter(java.util.Objects::nonNull)
                .map(s -> new Suggestion(s.category(), s.priority(), s.issue(), s.recommendation()))
                .toList()
                : List.of();

        return new ResumeAnalysisResponse(
                dto.overallScore(),
                scoreDetail,
                dto.summary() != null ? dto.summary() : "",
                strengths,
                suggestions,
                originalText
        );
    }

    // 中间DTO用于接收AI响应
    private record ResumeAnalysisResponseDTO(
            int overallScore,
            ScoreDetailDTO scoreDetail,
            String summary,
            List<String> strengths,
            List<SuggestionDTO> suggestions
    ) {
    }

    private record ScoreDetailDTO(
            int contentScore,
            int structureScore,
            int skillMatchScore,
            int expressionScore,
            int projectScore
    ) {
    }

    private record SuggestionDTO(
            String category,
            String priority,
            String issue,
            String recommendation
    ) {
    }
}
