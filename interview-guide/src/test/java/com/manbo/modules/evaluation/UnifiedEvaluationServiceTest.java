package com.manbo.modules.evaluation;

import com.manbo.infrastructure.ai.gateway.AiChatRequest;
import com.manbo.infrastructure.ai.gateway.AiGatewayService;
import com.manbo.modules.evaluation.UnifiedEvaluationService.BatchReportDTO;
import com.manbo.modules.evaluation.UnifiedEvaluationService.QuestionEvalDTO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.core.io.DefaultResourceLoader;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("统一面试评估服务测试")
class UnifiedEvaluationServiceTest {

    private static final String BATCH_SCENE = "INTERVIEW_EVALUATION";
    private static final String SUMMARY_SCENE = "INTERVIEW_SUMMARY";
    private static final String DEGRADED_FEEDBACK = "模型评估失败后的系统降级，该分数不代表真实表现。";
    private static final String MISSING_EVAL_FEEDBACK = "该题未成功生成评估结果，系统按 0 分处理。";
    private static final String MISSING_FEEDBACK = "该题未成功生成评估反馈。";
    private static final String BATCH_RESULT_TYPE =
            "com.manbo.modules.evaluation.UnifiedEvaluationService$BatchResult";
    private static final String SUMMARY_TYPE =
            "com.manbo.modules.evaluation.UnifiedEvaluationService$SummaryDTO";

    @Mock
    private AiGatewayService aiGatewayService;

    /**
     * 批次评估的预设返回值队列，null 表示该次调用失败（模型返回空）。
     */
    private List<Object> batchResponses = new ArrayList<>();
    private int batchCursor;
    /**
     * 二次汇总的预设返回值，null 表示模型返回空。
     */
    private Object summaryResponse;
    /**
     * 二次汇总抛出的异常，非 null 时模拟汇总失败。
     */
    private RuntimeException summaryError;

    private UnifiedEvaluationService service;
    /**
     * 最近一次 recoverBatch 调用使用的预算数组，便于断言预算消耗。
     */
    private int[] lastBudget;

    private static QaRecord qa(int index, String answer) {
        return new QaRecord(index, "问题" + index, "Java", answer);
    }

    // ==================== A. evaluate 主流程 ====================

    private static QaRecord qa(int index, String category, String answer) {
        return new QaRecord(index, "问题" + index, category, answer);
    }

    private static QaRecord followUp(int index, Integer parent, String answer) {
        return new QaRecord(index, "追问" + index, "Java", answer, true, parent);
    }

    private static QuestionEvalDTO eval(int index, int score) {
        return new QuestionEvalDTO(index, score, "反馈" + index, "参考答案" + index, List.of("要点" + index));
    }

    private static BatchReportDTO report(String feedback, List<String> strengths,
                                         List<String> improvements, QuestionEvalDTO... evaluations) {
        return new BatchReportDTO(feedback, strengths, improvements, Arrays.asList(evaluations));
    }

    @BeforeEach
    void setUp() {
        doAnswer(invocation -> {
            AiChatRequest request = invocation.getArgument(0);
            if (SUMMARY_SCENE.equals(request.scene())) {
                if (summaryError != null) {
                    throw summaryError;
                }
                return summaryResponse;
            }
            Object raw;
            synchronized (this) {
                if (batchCursor >= batchResponses.size()) {
                    throw new AssertionError("未预期的批次评估调用，第 " + (batchCursor + 1) + " 次");
                }
                raw = batchResponses.get(batchCursor++);
            }
            if (raw instanceof BatchReportDTO br) {
                Object converter = invocation.getArgument(1);
                org.springframework.ai.converter.BeanOutputConverter<?> boc =
                        (org.springframework.ai.converter.BeanOutputConverter<?>) converter;
                // 多批场景下把 mock 的 BatchReportDTO 自动适配为 MultiBatchEvalDTO
                if (!boc.getJsonSchema().contains("overallFeedback")) {
                    return new UnifiedEvaluationService.MultiBatchEvalDTO(br.questionEvaluations());
                }
            }
            return raw;
        }).when(aiGatewayService).structured(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("A1 单批、全部有回答、AI 正常：题目数、分数与总分正确")
    void a1_singleBatchAllAnswered() throws Exception {
        service = newService(8, 2, 6);
        batchResponses = List.of(report("批次评语", List.of("批次优势"), List.of("批次改进"),
                eval(0, 80), eval(1, 60)));
        summaryResponse = summary("汇总评语", List.of("汇总优势"), List.of("汇总改进"));

        EvaluationReport result = service.evaluate("openai", "s1",
                List.of(qa(0, "回答0"), qa(1, "回答1")), "简历");

        assertThat(result.totalQuestions()).isEqualTo(2);
        assertThat(result.questionDetails()).extracting(EvaluationReport.QuestionEvaluation::score)
                .containsExactly(80, 60);
        assertThat(result.overallScore()).isEqualTo(70);
        assertThat(batchCallCount()).isEqualTo(1);
    }

    // ==================== B. buildGroups 分组逻辑 ====================

    @Test
    @DisplayName("A2 多批、AI 全部正常：按 questionIndex 合并且顺序与输入一致")
    void a2_multiBatchMergedByIndex() throws Exception {
        service = newService(2, 2, 6);
        // 第一批返回顺序与输入相反，验证按索引而非位置写回
        batchResponses = List.of(
                report("批次1", List.of(), List.of(), eval(1, 70), eval(0, 90)),
                report("批次2", List.of(), List.of(), eval(2, 50)));
        summaryResponse = summary("汇总评语", List.of(), List.of());

        EvaluationReport result = service.evaluate("openai", "s1",
                List.of(qa(0, "回答0"), qa(1, "回答1"), qa(2, "回答2")), "简历");

        assertThat(result.questionDetails()).extracting(EvaluationReport.QuestionEvaluation::questionIndex)
                .containsExactly(0, 1, 2);
        assertThat(result.questionDetails()).extracting(EvaluationReport.QuestionEvaluation::score)
                .containsExactly(90, 70, 50);
        assertThat(result.overallScore()).isEqualTo(70);
        assertThat(batchCallCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("A3 空 qaRecords：不抛异常、overallScore=0 且不触发任何 AI 调用")
    void a3_emptyRecords() throws Exception {
        service = newService(8, 2, 6);

        EvaluationReport result = service.evaluate("openai", "s1", List.of(), "简历");

        assertThat(result.totalQuestions()).isZero();
        assertThat(result.overallScore()).isZero();
        assertThat(result.questionDetails()).isEmpty();
        assertThat(result.categoryScores()).isEmpty();
        assertThat(result.overallFeedback()).isEqualTo("本次面试暂无可评估的问答记录。");
        assertThat(batchCallCount()).isZero();
        verify(aiGatewayService, never()).structured(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("A4 全部未回答：overallScore=0、每题 score=0 且跳过二次汇总")
    void a4_allUnanswered() throws Exception {
        service = newService(8, 2, 6);
        batchResponses = List.of(report("批次评语", List.of(), List.of(), eval(0, 80), eval(1, 60)));

        EvaluationReport result = service.evaluate("openai", "s1",
                List.of(qa(0, null), qa(1, "   ")), "简历");

        assertThat(result.overallScore()).isZero();
        assertThat(result.questionDetails()).extracting(EvaluationReport.QuestionEvaluation::score)
                .containsExactly(0, 0);
        assertThat(result.categoryScores()).extracting(EvaluationReport.CategoryScore::score)
                .containsOnly(0);
        verify(aiGatewayService, times(1)).structured(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("A5 多批二次汇总成功：最终反馈/优点/改进来自 SummaryDTO")
    void a5_summaryOverridesBatchFallback() throws Exception {
        service = newService(1, 2, 6);
        batchResponses = List.of(
                report("批次评语1", List.of("批次优势1"), List.of("批次改进1"), eval(0, 80)),
                report("批次评语2", List.of("批次优势2"), List.of("批次改进2"), eval(1, 70))
        );
        summaryResponse = summary("汇总评语", List.of("汇总优势1", "汇总优势2"), List.of("汇总改进"));

        EvaluationReport result = service.evaluate("openai", "s1",
                List.of(qa(0, "回答0"), qa(1, "回答1")), "简历");

        assertThat(result.overallFeedback()).isEqualTo("汇总评语");
        assertThat(result.strengths()).containsExactly("汇总优势1", "汇总优势2");
        assertThat(result.improvements()).containsExactly("汇总改进");
    }

    @Test
    @DisplayName("A5b 单批正常完成：跳过二次汇总并直接复用批次结论（且使用 ChatProfile.PLAIN）")
    void a5b_singleBatchSkipsSummary() throws Exception {
        service = newService(8, 2, 6);
        batchResponses = List.of(report("批次评语", List.of("批次优势"), List.of("批次改进"), eval(0, 80)));

        EvaluationReport result = service.evaluate("openai", "s1", List.of(qa(0, "回答0")), "简历");

        assertThat(result.overallFeedback()).isEqualTo("批次评语");
        assertThat(result.strengths()).containsExactly("批次优势");
        assertThat(result.improvements()).containsExactly("批次改进");

        ArgumentCaptor<AiChatRequest> captor = ArgumentCaptor.forClass(AiChatRequest.class);
        verify(aiGatewayService, times(1)).structured(captor.capture(), any(), any(), any(), any());
        assertThat(captor.getValue().scene()).isEqualTo(BATCH_SCENE);
        assertThat(captor.getValue().chatProfile())
                .isEqualTo(com.manbo.infrastructure.ai.runtime.ChatProfile.PLAIN);
    }

    @Test
    @DisplayName("A6 多批二次汇总抛异常：三项降级为批次聚合结果")
    void a6_summaryFailureFallsBackToBatchAggregation() throws Exception {
        service = newService(1, 2, 6);
        batchResponses = List.of(
                report("批次评语1", List.of("批次优势1"), List.of("批次改进1"), eval(0, 80)),
                report("批次评语2", List.of("批次优势2"), List.of("批次改进2"), eval(1, 70))
        );
        summaryError = new RuntimeException("summary boom");

        EvaluationReport result = service.evaluate("openai", "s1",
                List.of(qa(0, "回答0"), qa(1, "回答1")), "简历");

        assertThat(result.overallFeedback()).isEqualTo("本次面试已完成分批评估，但未生成有效综合评语。");
        assertThat(result.strengths()).isEmpty();
        assertThat(result.improvements()).isEmpty();
    }

    @Test
    @DisplayName("B1 普通题 + 合法追问：追问挂到父组，组数 = 主问题数")
    void b1_followUpAttachedToParentGroup() throws Exception {
        service = newService(8, 2, 6);

        List<List<QaRecord>> groups = groupsOf(List.of(qa(0, "回答0"), followUp(1, 0, "追问1")));

        assertThat(groups).hasSize(1);
        assertThat(groups.getFirst()).extracting(QaRecord::questionIndex).containsExactly(0, 1);
    }

    // ==================== D. recoverBatch 失败恢复 ====================

    @Test
    @DisplayName("B2 父索引不存在 / 指向未来：降级为独立组")
    void b2_invalidParentDegradesToIndependentGroup() throws Exception {
        service = newService(8, 2, 6);

        List<List<QaRecord>> unknownParent =
                groupsOf(List.of(qa(0, "回答0"), followUp(1, 9, "追问1")));
        List<List<QaRecord>> futureParent =
                groupsOf(List.of(followUp(0, 1, "追问0"), qa(1, "回答1")));

        assertThat(unknownParent).hasSize(2);
        assertThat(unknownParent.get(1)).extracting(QaRecord::questionIndex).containsExactly(1);
        assertThat(futureParent).hasSize(2);
        assertThat(futureParent.getFirst()).extracting(QaRecord::questionIndex).containsExactly(0);
    }

    @Test
    @DisplayName("B3 followUp=true 但 parent=null：独立组")
    void b3_followUpWithoutParentBecomesIndependentGroup() throws Exception {
        service = newService(8, 2, 6);

        List<List<QaRecord>> groups =
                groupsOf(List.of(qa(0, "回答0"), followUp(1, null, "追问1")));

        assertThat(groups).hasSize(2);
        assertThat(groups.get(0)).extracting(QaRecord::questionIndex).containsExactly(0);
        assertThat(groups.get(1)).extracting(QaRecord::questionIndex).containsExactly(1);
    }

    @Test
    @DisplayName("B4 多个追问指向同一父题：同组且组内顺序 = 输入顺序")
    void b4_multipleFollowUpsShareParentGroup() throws Exception {
        service = newService(8, 2, 6);

        List<List<QaRecord>> groups = groupsOf(List.of(
                qa(0, "回答0"), followUp(1, 0, "追问1"), followUp(2, 0, "追问2")));

        assertThat(groups).hasSize(1);
        assertThat(groups.getFirst()).extracting(QaRecord::questionIndex).containsExactly(0, 1, 2);
    }

    @Test
    @DisplayName("C1 累加恰好 = batchSize 不切，超 1 则切批")
    void c1_packBatchesRespectsBatchSizeBoundary() throws Exception {
        service = newService(2, 2, 6);

        List<List<Integer>> batches = batchIndexesOf(List.of(qa(0, "回答0"), qa(1, "回答1"), qa(2, "回答2")));

        assertThat(batches).containsExactly(List.of(0, 1), List.of(2));
    }

    // ==================== E. mergeQuestionEvaluations 索引映射 ====================

    @Test
    @DisplayName("C2 单组 > batchSize：独占一个超限批次")
    void c2_oversizedGroupOwnsSingleBatch() throws Exception {
        service = newService(2, 2, 6);

        List<List<Integer>> batches = batchIndexesOf(List.of(
                qa(0, "回答0"), followUp(1, 0, "追问1"), followUp(2, 0, "追问2")));

        assertThat(batches).containsExactly(List.of(0, 1, 2));
    }

    @Test
    @DisplayName("D1 预算 <= 0：直接降级且不调用 AI")
    void d1_noBudgetDegradesWithoutAiCall() throws Exception {
        service = newService(8, 2, 6);

        BatchReportDTO recovered = recover(List.of(qa(0, "回答0"), qa(1, "回答1")), 0, 0);

        assertThat(recovered.questionEvaluations()).extracting(QuestionEvalDTO::score).containsOnly(0);
        assertThat(recovered.questionEvaluations()).extracting(QuestionEvalDTO::feedback)
                .containsOnly(DEGRADED_FEEDBACK);
        verify(aiGatewayService, never()).structured(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("D2 可二分、一侧失败、预算充足：失败侧递归、健康侧保留")
    void d2_splitAndRecurseFailedHalf() throws Exception {
        service = newService(8, 2, 6);
        // half0 成功；half1 失败后递归为不可拆，加试一次成功
        batchResponses = Arrays.asList(
                report("ok", List.of(), List.of(), eval(0, 80)),
                null,
                report("retry-ok", List.of(), List.of(), eval(1, 60)));

        BatchReportDTO recovered = recover(List.of(qa(0, "回答0"), qa(1, "回答1")), 6, 0);

        assertThat(recovered.questionEvaluations()).extracting(QuestionEvalDTO::questionIndex)
                .containsExactly(0, 1);
        assertThat(recovered.questionEvaluations()).extracting(QuestionEvalDTO::score)
                .containsExactly(80, 60);
        assertThat(batchCallCount()).isEqualTo(3);
        assertThat(lastBudget[0]).isEqualTo(3);
    }

    // ==================== F. buildReport 汇总 ====================

    @Test
    @DisplayName("D3 可二分、第一个 half 耗尽预算：第二个 half 直接降级")
    void d3_secondHalfDegradedWhenBudgetExhausted() throws Exception {
        service = newService(8, 2, 6);
        batchResponses = List.of(report("ok", List.of(), List.of(), eval(0, 80)));

        BatchReportDTO recovered = recover(List.of(qa(0, "回答0"), qa(1, "回答1")), 1, 0);

        assertThat(recovered.questionEvaluations()).extracting(QuestionEvalDTO::questionIndex)
                .containsExactly(0, 1);
        assertThat(recovered.questionEvaluations()).extracting(QuestionEvalDTO::score)
                .containsExactly(80, 0);
        assertThat(recovered.questionEvaluations().get(1).feedback()).isEqualTo(DEGRADED_FEEDBACK);
        assertThat(batchCallCount()).isEqualTo(1);
        assertThat(lastBudget[0]).isZero();
    }

    @Test
    @DisplayName("D4 不可拆（组数 < min）、加试仍失败：整段降级为 0 分")
    void d4_unsplittableRetryFailsDegradesWholeSegment() throws Exception {
        service = newService(8, 2, 6);
        batchResponses = Collections.singletonList(null);

        BatchReportDTO recovered = recover(List.of(qa(0, "回答0")), 3, 0);

        assertThat(recovered.questionEvaluations()).extracting(QuestionEvalDTO::questionIndex)
                .containsExactly(0);
        assertThat(recovered.questionEvaluations()).extracting(QuestionEvalDTO::score).containsOnly(0);
        assertThat(recovered.questionEvaluations()).extracting(QuestionEvalDTO::feedback)
                .containsOnly(DEGRADED_FEEDBACK);
        assertThat(batchCallCount()).isEqualTo(1);
        assertThat(lastBudget[0]).isEqualTo(2);
    }

    // ==================== G. 工具方法 ====================

    @Test
    @DisplayName("E1 索引全部合法：按索引写回")
    void e1_allIndexesValidMappedByIndex() throws Exception {
        service = newService(8, 2, 6);

        List<QuestionEvalDTO> merged = merge(batchResult(List.of(0, 1, 2),
                report("fb", List.of(), List.of(), eval(2, 50), eval(0, 90), eval(1, 70))));

        assertThat(merged).extracting(QuestionEvalDTO::questionIndex).containsExactly(0, 1, 2);
        assertThat(merged).extracting(QuestionEvalDTO::score).containsExactly(90, 70, 50);
    }

    // ==================== 辅助方法 ====================

    @Test
    @DisplayName("E2 整批 1-based 偏移 / 无合法索引且数量一致：按位置对齐")
    void e2_positionalFallbackForShiftedOrUnusableIndexes() throws Exception {
        service = newService(8, 2, 6);

        List<QuestionEvalDTO> merged = merge(
                // 1-based 偏移：返回 1,2 而期望 0,1
                batchResult(List.of(0, 1), report("fb", List.of(), List.of(), eval(1, 80), eval(2, 60))),
                // 无任何合法索引，但数量一致
                batchResult(List.of(0, 1), report("fb", List.of(), List.of(), eval(7, 55), eval(8, 45))));

        assertThat(merged).extracting(QuestionEvalDTO::questionIndex).containsExactly(0, 1, 0, 1);
        assertThat(merged).extracting(QuestionEvalDTO::score).containsExactly(80, 60, 55, 45);
    }

    @Test
    @DisplayName("E3 部分合法、数量不一致：合法按索引、缺失降级 0 分，不混用位置对齐")
    void e3_partialIndexesNoPositionalMixing() throws Exception {
        service = newService(8, 2, 6);

        List<QuestionEvalDTO> merged = merge(batchResult(List.of(0, 1, 2),
                report("fb", List.of(), List.of(), eval(1, 70))));

        assertThat(merged).extracting(QuestionEvalDTO::questionIndex).containsExactly(0, 1, 2);
        assertThat(merged).extracting(QuestionEvalDTO::score).containsExactly(0, 70, 0);
        assertThat(merged.get(0).feedback()).isEqualTo(MISSING_EVAL_FEEDBACK);
        assertThat(merged.get(2).feedback()).isEqualTo(MISSING_EVAL_FEEDBACK);
    }

    @Test
    @DisplayName("F1 全部有回答、评估完整：分类平均分与总分正确")
    void f1_categoryAndOverallScores() throws Exception {
        service = newService(8, 2, 6);

        EvaluationReport result = buildReport("s1",
                List.of(qa(0, "Java", "回答0"), qa(1, "Java", "回答1"), qa(2, "Spring", "回答2")),
                List.of(eval(0, 80), eval(1, 60), eval(2, 100)),
                "评语", List.of("优势"), List.of("改进"));

        assertThat(result.overallScore()).isEqualTo(80);
        assertThat(result.categoryScores())
                .extracting(EvaluationReport.CategoryScore::category,
                        EvaluationReport.CategoryScore::score,
                        EvaluationReport.CategoryScore::questionCount)
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple("Java", 70, 2),
                        org.assertj.core.groups.Tuple.tuple("Spring", 100, 1));
    }

    @Test
    @DisplayName("F2 evaluations 少于题目数：缺失位置 score=0 + 默认反馈")
    void f2_missingEvaluationsGetZeroAndDefaultFeedback() throws Exception {
        service = newService(8, 2, 6);

        EvaluationReport result = buildReport("s1",
                List.of(qa(0, "回答0"), qa(1, "回答1"), qa(2, "回答2")),
                List.of(eval(0, 80)),
                "评语", List.of(), List.of());

        assertThat(result.questionDetails()).extracting(EvaluationReport.QuestionEvaluation::score)
                .containsExactly(80, 0, 0);
        assertThat(result.questionDetails().get(1).feedback()).isEqualTo(MISSING_FEEDBACK);
        assertThat(result.questionDetails().get(2).feedback()).isEqualTo(MISSING_FEEDBACK);
        assertThat(result.referenceAnswers().get(1).referenceAnswer()).isEmpty();
        assertThat(result.referenceAnswers().get(1).keyPoints()).isEmpty();
    }

    @Test
    @DisplayName("G1 sanitizeItems + mergeListItems：去重、trim、过滤 blank、limit(8)、primary 空用 fallback")
    void g1_sanitizeAndMergeListItems() throws Exception {
        service = newService(8, 2, 6);

        assertThat(sanitize(Arrays.asList(" a ", "a", "", "   ", null, "b"), List.of("fb")))
                .containsExactly("a", "b");
        assertThat(sanitize(List.of(), List.of("fb1", " fb1 ", "fb2")))
                .containsExactly("fb1", "fb2");
        assertThat(sanitize(List.of("1", "2", "3", "4", "5", "6", "7", "8", "9", "10"), List.of()))
                .hasSize(8);

        List<String> mergedStrengths = mergeListItems(new Object[]{
                batchResult(List.of(0), report("fb", List.of("s1", " s1 ", "s2"), List.of("i1"), eval(0, 80))),
                batchResult(List.of(1), report("fb", List.of("s2", "s3", " "), List.of("i1", "i2"), eval(1, 60)))
        }, true);
        List<String> mergedImprovements = mergeListItems(new Object[]{
                batchResult(List.of(0), report("fb", List.of(), List.of("i1"), eval(0, 80))),
                batchResult(List.of(1), report("fb", List.of(), List.of("i1", "i2"), eval(1, 60)))
        }, false);

        assertThat(mergedStrengths).containsExactly("s1", "s2", "s3");
        assertThat(mergedImprovements).containsExactly("i1", "i2");
    }

    private UnifiedEvaluationService newService(int batchSize, int minGroups, int maxExtraCalls)
            throws IOException {
        InterviewEvaluationProperties properties = new InterviewEvaluationProperties();
        properties.setBatchSize(batchSize);
        // 保持既有用例的批次响应顺序确定性（并行执行下 mock 返回顺序不可控）
        properties.setMaxConcurrency(1);
        properties.setFallbackSplitEnabled(true);
        properties.setFallbackMinGroups(minGroups);
        properties.setFallbackMaxExtraCalls(maxExtraCalls);
        return new UnifiedEvaluationService(aiGatewayService, new DefaultResourceLoader(), properties);
    }

    private int batchCallCount() {
        return batchCursor;
    }

    private Object invoke(String name, Class<?>[] paramTypes, Object... args) throws Exception {
        Method method = UnifiedEvaluationService.class.getDeclaredMethod(name, paramTypes);
        method.setAccessible(true);
        return method.invoke(service, args);
    }

    @SuppressWarnings("unchecked")
    private List<QaRecord> recordsOf(Object group) throws Exception {
        Method accessor = group.getClass().getDeclaredMethod("records");
        accessor.setAccessible(true);
        return (List<QaRecord>) accessor.invoke(group);
    }

    private List<?> rawGroups(List<QaRecord> records) throws Exception {
        return (List<?>) invoke("buildGroups", new Class<?>[]{List.class}, records);
    }

    private List<List<QaRecord>> groupsOf(List<QaRecord> records) throws Exception {
        List<List<QaRecord>> groups = new ArrayList<>();
        for (Object group : rawGroups(records)) {
            groups.add(recordsOf(group));
        }
        return groups;
    }

    private List<List<Integer>> batchIndexesOf(List<QaRecord> records) throws Exception {
        List<?> batches = (List<?>) invoke("packBatches", new Class<?>[]{List.class}, rawGroups(records));
        List<List<Integer>> result = new ArrayList<>();
        for (Object batch : batches) {
            List<Integer> indexes = new ArrayList<>();
            for (Object group : (List<?>) batch) {
                recordsOf(group).forEach(record -> indexes.add(record.questionIndex()));
            }
            result.add(indexes);
        }
        return result;
    }

    private BatchReportDTO recover(List<QaRecord> records, int budget, int depth) throws Exception {
        lastBudget = new int[]{budget};
        return (BatchReportDTO) invoke("recoverBatch",
                new Class<?>[]{String.class, String.class, String.class, String.class,
                        List.class, int[].class, int.class},
                "openai", "s1", "", "", rawGroups(records), lastBudget, depth);
    }

    private Object batchResult(List<Integer> indexes, BatchReportDTO report) throws Exception {
        Class<?> type = Class.forName(BATCH_RESULT_TYPE);
        Constructor<?> constructor = type.getDeclaredConstructor(List.class, BatchReportDTO.class);
        constructor.setAccessible(true);
        return constructor.newInstance(indexes, report);
    }

    private Object summary(String feedback, List<String> strengths, List<String> improvements)
            throws Exception {
        Class<?> type = Class.forName(SUMMARY_TYPE);
        Constructor<?> constructor = type.getDeclaredConstructor(String.class, List.class, List.class);
        constructor.setAccessible(true);
        return constructor.newInstance(feedback, strengths, improvements);
    }

    @SuppressWarnings("unchecked")
    private List<QuestionEvalDTO> merge(Object... batchResults) throws Exception {
        return (List<QuestionEvalDTO>) invoke("mergeQuestionEvaluations",
                new Class<?>[]{List.class}, Arrays.asList(batchResults));
    }

    private EvaluationReport buildReport(String sessionId, List<QaRecord> records,
                                         List<QuestionEvalDTO> evaluations, String feedback,
                                         List<String> strengths, List<String> improvements) throws Exception {
        return (EvaluationReport) invoke("buildReport",
                new Class<?>[]{String.class, List.class, List.class, String.class, List.class, List.class},
                sessionId, records, evaluations, feedback, strengths, improvements);
    }

    @SuppressWarnings("unchecked")
    private List<String> sanitize(List<String> primary, List<String> fallback) throws Exception {
        return (List<String>) invoke("sanitizeItems", new Class<?>[]{List.class, List.class},
                primary, fallback);
    }

    @SuppressWarnings("unchecked")
    private List<String> mergeListItems(Object[] batchResults, boolean strengthsMode) throws Exception {
        return (List<String>) invoke("mergeListItems", new Class<?>[]{List.class, boolean.class},
                Arrays.asList(batchResults), strengthsMode);
    }
}
