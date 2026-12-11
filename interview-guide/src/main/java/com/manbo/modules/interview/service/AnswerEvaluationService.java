package com.manbo.modules.interview.service;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.modules.evaluation.EvaluationReport;
import com.manbo.modules.evaluation.QaRecord;
import com.manbo.modules.evaluation.UnifiedEvaluationService;
import com.manbo.modules.interview.dto.InterviewQuestionDTO;
import com.manbo.modules.interview.dto.InterviewReportDTO;
import com.manbo.modules.interview.dto.InterviewReportDTO.CategoryScore;
import com.manbo.modules.interview.dto.InterviewReportDTO.QuestionEvaluation;
import com.manbo.modules.interview.dto.InterviewReportDTO.ReferenceAnswer;
import com.manbo.modules.interview.model.InterviewSession;
import com.manbo.modules.interview.skill.InterviewSkillService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 文字面试答案评估服务
 * 职责：DTO 适配器，将 InterviewQuestionDTO 转为通用 QaRecord，调用 UnifiedEvaluationService
 */
@Slf4j
@Service
public class AnswerEvaluationService {

    private final UnifiedEvaluationService unifiedEvaluationService;
    private final InterviewPersistenceService persistenceService;
    private final InterviewSkillService skillService;

    public AnswerEvaluationService(UnifiedEvaluationService unifiedEvaluationService,
                                   InterviewPersistenceService persistenceService,
                                   InterviewSkillService skillService) {
        this.unifiedEvaluationService = unifiedEvaluationService;
        this.persistenceService = persistenceService;
        this.skillService = skillService;
    }

    /**
     * 评估完整面试并生成报告
     */
    public InterviewReportDTO evaluateInterview(String provider, String sessionId, String resumeText,
                                                List<InterviewQuestionDTO> questions) {
        log.info("开始评估面试: {}, 共{}题", sessionId, questions.size());

        try {
            // 转为通用问答记录（透传单题参考答案/评分要点/评分规则，供按批精准注入与免重复生成）
            List<QaRecord> qaRecords = questions.stream()
                    .map(q -> new QaRecord(
                            q.questionIndex(), q.question(), q.category(), q.userAnswer(),
                            q.isFollowUp(), q.parentQuestionIndex(),
                            q.referenceAnswer(),
                            q.keyPoints() != null ? q.keyPoints() : List.of(),
                            q.scoringRubric()))
                    .toList();

            boolean hasQuestionReferences = qaRecords.stream().anyMatch(QaRecord::hasOwnReference);
            String effectiveResume = hasQuestionReferences ? "" : resumeText;

            EvaluationReport report;
            if (hasQuestionReferences) {
                // 知识库/带题库参考模式：由 UnifiedEvaluationService 按当前批次内联该批题目的参考基线
                report = unifiedEvaluationService.evaluate(
                        provider, sessionId, qaRecords, effectiveResume, "", null
                );
            } else {
                String skillId = persistenceService.findBySessionId(sessionId)
                        .map(InterviewSession::getSkillId)
                        .orElse(null);
                // 普通面试：按每个批次实际涉及的 category 集合动态加载对应 Skill 参考，不再全量 6000 字符重复塞入
                report = unifiedEvaluationService.evaluate(
                        provider,
                        sessionId,
                        qaRecords,
                        effectiveResume,
                        "",
                        (batch, maxChars) -> {
                            List<String> categories = batch.stream()
                                    .map(QaRecord::category)
                                    .distinct()
                                    .toList();
                            return skillService.buildEvaluationReferenceSectionSafe(skillId, categories, maxChars);
                        }
                );
            }

            // 转为文字面试专用 DTO
            return withQuestionReferences(toInterviewReportDTO(report), questions);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("面试评估失败", e);
            throw new BusinessException(ErrorCode.INTERVIEW_EVALUATION_FAILED,
                    "面试评估失败");
        }
    }

    private InterviewReportDTO toInterviewReportDTO(EvaluationReport report) {
        return new InterviewReportDTO(
                report.sessionId(),
                report.totalQuestions(),
                report.overallScore(),
                report.categoryScores().stream()
                        .map(cs -> new CategoryScore(cs.category(), cs.score(), cs.questionCount()))
                        .toList(),
                report.questionDetails().stream()
                        .map(qe -> new QuestionEvaluation(qe.questionIndex(), qe.question(), qe.category(),
                                qe.userAnswer(), qe.score(), qe.feedback()))
                        .toList(),
                report.overallFeedback(),
                report.strengths(),
                report.improvements(),
                report.referenceAnswers().stream()
                        .map(ra -> new ReferenceAnswer(ra.questionIndex(), ra.question(),
                                ra.referenceAnswer(), ra.keyPoints()))
                        .toList()
        );
    }

    private InterviewReportDTO withQuestionReferences(InterviewReportDTO report,
                                                      List<InterviewQuestionDTO> questions) {
        List<InterviewReportDTO.ReferenceAnswer> references = report.referenceAnswers().stream()
                .map(reference -> {
                    InterviewQuestionDTO question = questions.stream()
                            .filter(item -> item.questionIndex() == reference.questionIndex())
                            .findFirst()
                            .orElse(null);
                    if (question == null || question.referenceAnswer() == null
                            || question.referenceAnswer().isBlank()) {
                        return reference;
                    }
                    return new InterviewReportDTO.ReferenceAnswer(
                            reference.questionIndex(),
                            reference.question(),
                            question.referenceAnswer(),
                            question.keyPoints() != null ? question.keyPoints() : List.of()
                    );
                })
                .toList();
        return new InterviewReportDTO(
                report.sessionId(),
                report.totalQuestions(),
                report.overallScore(),
                report.categoryScores(),
                report.questionDetails(),
                report.overallFeedback(),
                report.strengths(),
                report.improvements(),
                references
        );
    }
}
