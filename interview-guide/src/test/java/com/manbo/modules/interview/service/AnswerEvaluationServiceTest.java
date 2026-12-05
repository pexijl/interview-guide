package com.manbo.modules.interview.service;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.modules.evaluation.EvaluationReport;
import com.manbo.modules.evaluation.QaRecord;
import com.manbo.modules.evaluation.UnifiedEvaluationService;
import com.manbo.modules.interview.dto.InterviewQuestionDTO;
import com.manbo.modules.interview.dto.InterviewReportDTO;
import com.manbo.modules.interview.model.InterviewSession;
import com.manbo.modules.interview.skill.InterviewSkillService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@DisplayName("文字面试答案评估服务")
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AnswerEvaluationServiceTest {

    @Mock
    private UnifiedEvaluationService unifiedEvaluationService;
    @Mock
    private InterviewPersistenceService persistenceService;
    @Mock
    private InterviewSkillService skillService;

    private AnswerEvaluationService service;

    private static InterviewSession session(String skillId) {
        InterviewSession session = new InterviewSession();
        session.setSessionId("s1");
        session.setSkillId(skillId);
        return session;
    }

    // ==================== P0 成功路径 ====================

    private static EvaluationReport report(String sessionId,
                                           List<EvaluationReport.CategoryScore> categoryScores,
                                           List<EvaluationReport.QuestionEvaluation> questionDetails,
                                           String overallFeedback, List<String> strengths,
                                           List<String> improvements,
                                           List<EvaluationReport.ReferenceAnswer> referenceAnswers) {
        return new EvaluationReport(sessionId, questionDetails.size(), 80, categoryScores,
                questionDetails, overallFeedback, strengths, improvements, referenceAnswers);
    }

    private static InterviewQuestionDTO question(int index, String answer) {
        return new InterviewQuestionDTO(index, "问题" + index, "TYPE", "Java", null, answer,
                null, null, false, null, null, null, null, null);
    }

    private static InterviewQuestionDTO followUpQuestion(int index, Integer parentIndex, String answer) {
        return new InterviewQuestionDTO(index, "追问" + index, "TYPE", "Java", null, answer,
                null, null, true, parentIndex, null, null, null, null);
    }

    // ==================== 参考上下文构建 ====================

    private static InterviewQuestionDTO questionWithReference(int index, String answer,
                                                              String referenceAnswer,
                                                              List<String> keyPoints,
                                                              String scoringRubric) {
        return new InterviewQuestionDTO(index, "问题" + index, "TYPE", "Java", null, answer,
                null, null, false, null, referenceAnswer, keyPoints, scoringRubric, null);
    }

    @BeforeEach
    void setUp() {
        service = new AnswerEvaluationService(unifiedEvaluationService, persistenceService, skillService);
        when(unifiedEvaluationService.evaluate(any(), any(), anyList(), any(), any()))
                .thenReturn(report("s1", List.of(), List.of(), "评语", List.of(), List.of(), List.of()));
    }

    @Test
    @DisplayName("UT-01 正常多题含参考信息：evaluate 调用 1 次、QaRecord 映射正确、不触发回退")
    void ut01_qaRecordMappingWithoutFallback() {
        List<InterviewQuestionDTO> questions = List.of(
                questionWithReference(0, "回答0", "参考答案0", List.of("要点0"), "规则0"),
                followUpQuestion(1, 0, "追问回答"));

        service.evaluateInterview("openai", "s1", "简历", questions);

        ArgumentCaptor<List<QaRecord>> qaCaptor = ArgumentCaptor.forClass(List.class);
        verify(unifiedEvaluationService).evaluate(eq("openai"), eq("s1"), qaCaptor.capture(),
                eq("简历"), any());
        assertThat(qaCaptor.getValue())
                .extracting(QaRecord::questionIndex, QaRecord::question, QaRecord::category,
                        QaRecord::userAnswer, QaRecord::followUp, QaRecord::parentQuestionIndex)
                .containsExactly(
                        tuple(0, "问题0", "Java", "回答0", false, null),
                        tuple(1, "追问1", "Java", "追问回答", true, 0));
        verify(persistenceService, never()).findBySessionId(any());
        verify(skillService, never()).buildEvaluationReferenceSectionSafe(any());
    }

    @Test
    @DisplayName("UT-02 报告 DTO 全字段映射；空集合不抛异常")
    void ut02_reportDtoFullMapping() {
        EvaluationReport full = report("s1",
                List.of(new EvaluationReport.CategoryScore("Java", 80, 2)),
                List.of(new EvaluationReport.QuestionEvaluation(0, "问题0", "Java", "回答0", 90, "反馈0")),
                "总评", List.of("优势1"), List.of("改进1"),
                List.of(new EvaluationReport.ReferenceAnswer(0, "问题0", "报告参考答案", List.of("报告要点"))));
        EvaluationReport empty = report("s2", List.of(), List.of(), "", List.of(), List.of(), List.of());
        when(unifiedEvaluationService.evaluate(any(), any(), anyList(), any(), any()))
                .thenReturn(full, empty);

        InterviewReportDTO mapped = service.evaluateInterview("openai", "s1", "简历",
                List.of(question(0, "回答0")));
        InterviewReportDTO emptyResult = service.evaluateInterview("openai", "s2", "简历",
                List.of(question(0, "回答0")));

        assertThat(mapped.sessionId()).isEqualTo("s1");
        assertThat(mapped.totalQuestions()).isEqualTo(1);
        assertThat(mapped.overallScore()).isEqualTo(80);
        assertThat(mapped.categoryScores())
                .extracting(InterviewReportDTO.CategoryScore::category,
                        InterviewReportDTO.CategoryScore::score,
                        InterviewReportDTO.CategoryScore::questionCount)
                .containsExactly(tuple("Java", 80, 2));
        assertThat(mapped.questionDetails())
                .extracting(InterviewReportDTO.QuestionEvaluation::questionIndex,
                        InterviewReportDTO.QuestionEvaluation::question,
                        InterviewReportDTO.QuestionEvaluation::category,
                        InterviewReportDTO.QuestionEvaluation::userAnswer,
                        InterviewReportDTO.QuestionEvaluation::score,
                        InterviewReportDTO.QuestionEvaluation::feedback)
                .containsExactly(tuple(0, "问题0", "Java", "回答0", 90, "反馈0"));
        assertThat(mapped.overallFeedback()).isEqualTo("总评");
        assertThat(mapped.strengths()).containsExactly("优势1");
        assertThat(mapped.improvements()).containsExactly("改进1");
        assertThat(mapped.referenceAnswers())
                .extracting(InterviewReportDTO.ReferenceAnswer::questionIndex,
                        InterviewReportDTO.ReferenceAnswer::question,
                        InterviewReportDTO.ReferenceAnswer::referenceAnswer,
                        InterviewReportDTO.ReferenceAnswer::keyPoints)
                .containsExactly(tuple(0, "问题0", "报告参考答案", List.of("报告要点")));

        assertThat(emptyResult.sessionId()).isEqualTo("s2");
        assertThat(emptyResult.categoryScores()).isEmpty();
        assertThat(emptyResult.questionDetails()).isEmpty();
        assertThat(emptyResult.referenceAnswers()).isEmpty();
        assertThat(emptyResult.strengths()).isEmpty();
        assertThat(emptyResult.improvements()).isEmpty();
    }

    @Test
    @DisplayName("UT-03 provider/sessionId/resumeText 原样透传（含 null）")
    void ut03_argumentsPassedThroughIncludingNull() {
        service.evaluateInterview("openai", "s1", "简历",
                List.of(questionWithReference(0, "回答0", "参考答案0", null, null)));
        service.evaluateInterview(null, null, null,
                List.of(questionWithReference(0, "回答0", "参考答案0", null, null)));

        verify(unifiedEvaluationService).evaluate(eq("openai"), eq("s1"), anyList(), eq("简历"), any());
        verify(unifiedEvaluationService).evaluate(eq(null), eq(null), anyList(), eq(null), any());
    }

    @Test
    @DisplayName("UT-04 参考上下文格式：题号 index+1、仅三类标签、空白跳过、无参考题跳过")
    void ut04_referenceContextFormat() {
        List<InterviewQuestionDTO> questions = List.of(
                questionWithReference(0, "回答0", "参考答案内容", List.of("要点1", "要点2"), "  规则A  "),
                questionWithReference(1, "回答1", "   ", null, "规则B"),
                question(2, "回答2"));

        service.evaluateInterview("openai", "s1", "简历", questions);

        assertThat(capturedContext()).isEqualTo("""
                问题1: 问题0
                参考答案: 参考答案内容
                评分要点: 要点1；要点2
                评分规则: 规则A
                
                问题2: 问题1
                评分规则: 规则B
                
                """);
    }

    // ==================== 参考答案覆盖 ====================

    @Test
    @DisplayName("UT-05 部分题有参考：不触发回退，context 只含有参考题")
    void ut05_partialReferencesNoFallback() {
        List<InterviewQuestionDTO> questions = List.of(
                questionWithReference(0, "回答0", "参考答案0", null, null),
                question(1, "回答1"));

        service.evaluateInterview("openai", "s1", "简历", questions);

        String context = capturedContext();
        assertThat(context).contains("问题1: 问题0").contains("参考答案: 参考答案0");
        assertThat(context).doesNotContain("问题2");
        verify(persistenceService, never()).findBySessionId(any());
        verify(skillService, never()).buildEvaluationReferenceSectionSafe(any());
    }

    @Test
    @DisplayName("UT-06 context 空白时回退到技能参考基线")
    void ut06_fallbackToSkillReferenceSection() {
        when(persistenceService.findBySessionId("s1")).thenReturn(Optional.of(session("mysql")));
        when(skillService.buildEvaluationReferenceSectionSafe("mysql")).thenReturn("技能参考基线");

        service.evaluateInterview("openai", "s1", "简历", List.of(question(0, "回答0")));

        verify(persistenceService).findBySessionId("s1");
        verify(skillService).buildEvaluationReferenceSectionSafe("mysql");
        assertThat(capturedContext()).isEqualTo("技能参考基线");
    }

    @Test
    @DisplayName("UT-07 session 不存在 / skillId 为 null：skillService 收到 null，evaluate 正常调用")
    void ut07_missingSessionOrNullSkillId() {
        when(persistenceService.findBySessionId("missing")).thenReturn(Optional.empty());
        when(persistenceService.findBySessionId("no-skill")).thenReturn(Optional.of(session(null)));
        when(skillService.buildEvaluationReferenceSectionSafe(null)).thenReturn("");

        service.evaluateInterview("openai", "missing", "简历", List.of(question(0, "回答0")));
        service.evaluateInterview("openai", "no-skill", "简历", List.of(question(0, "回答0")));

        verify(skillService, times(2)).buildEvaluationReferenceSectionSafe(null);
        verify(unifiedEvaluationService, times(2))
                .evaluate(eq("openai"), any(), anyList(), eq("简历"), eq(""));
    }

    @Test
    @DisplayName("UT-08 空题目列表：qaRecords 为空、触发回退、返回空报告 DTO")
    void ut08_emptyQuestionList() {
        when(persistenceService.findBySessionId("s1")).thenReturn(Optional.empty());
        when(skillService.buildEvaluationReferenceSectionSafe(null)).thenReturn("");

        InterviewReportDTO result = service.evaluateInterview("openai", "s1", "简历", List.of());

        ArgumentCaptor<List<QaRecord>> qaCaptor = ArgumentCaptor.forClass(List.class);
        verify(unifiedEvaluationService).evaluate(eq("openai"), eq("s1"), qaCaptor.capture(),
                eq("简历"), eq(""));
        assertThat(qaCaptor.getValue()).isEmpty();
        verify(persistenceService).findBySessionId("s1");
        assertThat(result.totalQuestions()).isZero();
        assertThat(result.questionDetails()).isEmpty();
        assertThat(result.categoryScores()).isEmpty();
        assertThat(result.referenceAnswers()).isEmpty();
    }

    // ==================== 异常路径 ====================

    @Test
    @DisplayName("UT-09 技能上下文 null/空白：原样传给 evaluate，不在本地抛 NPE")
    void ut09_nullOrBlankSkillContextPassedThrough() {
        when(persistenceService.findBySessionId("s1")).thenReturn(Optional.empty());
        when(skillService.buildEvaluationReferenceSectionSafe(null)).thenReturn(null, "   ");

        service.evaluateInterview("openai", "s1", "简历", List.of(question(0, "回答0")));
        service.evaluateInterview("openai", "s1", "简历", List.of(question(0, "回答0")));

        verify(unifiedEvaluationService).evaluate(eq("openai"), eq("s1"), anyList(), eq("简历"), eq(null));
        verify(unifiedEvaluationService).evaluate(eq("openai"), eq("s1"), anyList(), eq("简历"), eq("   "));
    }

    @Test
    @DisplayName("UT-10 匹配且非空：使用题目 referenceAnswer/keyPoints，question 保留 report 原值")
    void ut10_overrideMatchedReference() {
        stubReportReferences(List.of(
                new EvaluationReport.ReferenceAnswer(0, "报告题目", "报告参考答案", List.of("报告要点"))));

        InterviewReportDTO result = service.evaluateInterview("openai", "s1", "简历",
                List.of(questionWithReference(0, "回答0", "题目参考答案", List.of("题目要点"), null)));

        assertThat(result.referenceAnswers()).hasSize(1);
        InterviewReportDTO.ReferenceAnswer reference = result.referenceAnswers().getFirst();
        assertThat(reference.question()).isEqualTo("报告题目");
        assertThat(reference.referenceAnswer()).isEqualTo("题目参考答案");
        assertThat(reference.keyPoints()).containsExactly("题目要点");
    }

    @Test
    @DisplayName("UT-11 匹配但空白：保留 report 原 ReferenceAnswer，不覆盖 keyPoints")
    void ut11_blankReferenceKeepsReportValue() {
        stubReportReferences(List.of(
                new EvaluationReport.ReferenceAnswer(0, "报告题目", "报告参考答案", List.of("报告要点"))));

        InterviewReportDTO result = service.evaluateInterview("openai", "s1", "简历",
                List.of(questionWithReference(0, "回答0", "   ", List.of("题目要点"), null)));

        InterviewReportDTO.ReferenceAnswer reference = result.referenceAnswers().getFirst();
        assertThat(reference.referenceAnswer()).isEqualTo("报告参考答案");
        assertThat(reference.keyPoints()).containsExactly("报告要点");
    }

    @Test
    @DisplayName("UT-12 无匹配保留原 reference；重复 index 取第一个")
    void ut12_unmatchedAndDuplicateIndex() {
        stubReportReferences(List.of(
                new EvaluationReport.ReferenceAnswer(7, "报告题目7", "报告参考答案7", List.of()),
                new EvaluationReport.ReferenceAnswer(0, "报告题目0", "报告参考答案0", List.of())));

        InterviewReportDTO result = service.evaluateInterview("openai", "s1", "简历", List.of(
                questionWithReference(0, "回答0", "第一个参考答案", null, null),
                questionWithReference(0, "回答0", "第二个参考答案", null, null)));

        assertThat(result.referenceAnswers().get(0).referenceAnswer()).isEqualTo("报告参考答案7");
        assertThat(result.referenceAnswers().get(1).referenceAnswer()).isEqualTo("第一个参考答案");
    }

    // ==================== keyPoints 边界 ====================

    @Test
    @DisplayName("UT-13 keyPoints 为 null 转 List.of()；非空使用题目 keyPoints")
    void ut13_keyPointsNullOrPresent() {
        stubReportReferences(List.of(
                new EvaluationReport.ReferenceAnswer(0, "报告题目0", "报告参考答案0", List.of("报告要点0")),
                new EvaluationReport.ReferenceAnswer(1, "报告题目1", "报告参考答案1", List.of("报告要点1"))));

        InterviewReportDTO result = service.evaluateInterview("openai", "s1", "简历", List.of(
                questionWithReference(0, "回答0", "题目参考答案0", null, null),
                questionWithReference(1, "回答1", "题目参考答案1", List.of("题目要点1"), null)));

        assertThat(result.referenceAnswers().get(0).keyPoints()).isEmpty();
        assertThat(result.referenceAnswers().get(1).keyPoints()).containsExactly("题目要点1");
    }

    // ==================== 辅助方法 ====================

    @Test
    @DisplayName("UT-14 下游抛 BusinessException：原样透传，不包装")
    void ut14_businessExceptionPropagates() {
        BusinessException original = new BusinessException(ErrorCode.INTERVIEW_SESSION_NOT_FOUND, "会话不存在");
        when(unifiedEvaluationService.evaluate(any(), any(), anyList(), any(), any())).thenThrow(original);

        assertThatThrownBy(() -> service.evaluateInterview("openai", "s1", "简历",
                List.of(question(0, "回答0"))))
                .isSameAs(original);
    }

    @Test
    @DisplayName("UT-15 下游/持久化/技能抛 RuntimeException：包装为 INTERVIEW_EVALUATION_FAILED")
    void ut15_runtimeExceptionWrapped() {
        when(unifiedEvaluationService.evaluate(any(), any(), anyList(), any(), any()))
                .thenThrow(new IllegalStateException("downstream boom"));
        when(persistenceService.findBySessionId("db-boom")).thenThrow(new IllegalStateException("db boom"));
        when(persistenceService.findBySessionId("skill-boom")).thenReturn(Optional.empty());
        when(skillService.buildEvaluationReferenceSectionSafe(null))
                .thenThrow(new IllegalStateException("skill boom"));

        assertEvaluationFailed(() -> service.evaluateInterview("openai", "s1", "简历",
                List.of(questionWithReference(0, "回答0", "参考答案0", null, null))));
        assertEvaluationFailed(() -> service.evaluateInterview("openai", "db-boom", "简历",
                List.of(question(0, "回答0"))));
        assertEvaluationFailed(() -> service.evaluateInterview("openai", "skill-boom", "简历",
                List.of(question(0, "回答0"))));
    }

    @Test
    @DisplayName("UT-16 questions 含 null 元素 / evaluate 返回 null：NPE 被捕获并包装")
    void ut16_npeWrappedAsBusinessException() {
        assertEvaluationFailed(() -> service.evaluateInterview("openai", "s1", "简历",
                Arrays.asList(question(0, "回答0"), null)));

        when(unifiedEvaluationService.evaluate(any(), any(), anyList(), any(), any())).thenReturn(null);
        assertEvaluationFailed(() -> service.evaluateInterview("openai", "s1", "简历",
                List.of(question(0, "回答0"))));
    }

    @Test
    @DisplayName("UT-17 questions 为 null：日志在 try 外，直接 NPE，不包装（P0 风险）")
    void ut17_nullQuestionsThrowsNpeDirectly() {
        assertThatThrownBy(() -> service.evaluateInterview("openai", "s1", "简历", null))
                .isInstanceOf(NullPointerException.class);
        verify(unifiedEvaluationService, never()).evaluate(any(), any(), anyList(), any(), any());
    }

    @Test
    @DisplayName("UT-18 keyPoints 空列表不视为参考；含空白元素会输出空要点行")
    void ut18_keyPointsEmptyListAndBlankElement() {
        List<InterviewQuestionDTO> questions = List.of(
                questionWithReference(0, "回答0", null, List.of(), null),
                questionWithReference(1, "回答1", null, List.of("要点", "  "), null));

        service.evaluateInterview("openai", "s1", "简历", questions);

        String context = capturedContext();
        // index=0 的 keyPoints 为空列表，不算参考信息，整题被跳过（不输出「问题1: 」题头）
        assertThat(context).doesNotContain("问题1: ");
        assertThat(context).isEqualTo("问题2: 问题1\n评分要点: 要点；  \n\n");
    }

    private void assertEvaluationFailed(org.assertj.core.api.ThrowableAssert.ThrowingCallable callable) {
        assertThatThrownBy(callable)
                .isInstanceOf(BusinessException.class)
                .satisfies(thrown -> {
                    BusinessException business = (BusinessException) thrown;
                    assertThat(business.getCode())
                            .isEqualTo(ErrorCode.INTERVIEW_EVALUATION_FAILED.getCode());
                    assertThat(business.getMessage()).isEqualTo("面试评估失败");
                });
    }

    private String capturedContext() {
        ArgumentCaptor<String> contextCaptor = ArgumentCaptor.forClass(String.class);
        verify(unifiedEvaluationService).evaluate(any(), any(), anyList(), any(),
                contextCaptor.capture());
        return contextCaptor.getValue();
    }

    private void stubReportReferences(List<EvaluationReport.ReferenceAnswer> references) {
        when(unifiedEvaluationService.evaluate(any(), any(), anyList(), any(), any()))
                .thenReturn(report("s1", List.of(), List.of(), "评语", List.of(), List.of(), references));
    }
}
