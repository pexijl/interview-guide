package com.manbo.modules.evaluation;

import com.manbo.common.exception.ErrorCode;
import com.manbo.infrastructure.ai.gateway.AiChatRequest;
import com.manbo.infrastructure.ai.gateway.AiGatewayService;
import com.manbo.infrastructure.ai.port.AiUserContext;
import com.manbo.infrastructure.ai.runtime.AiUserScope;
import com.manbo.infrastructure.ai.runtime.ChatProfile;
import com.manbo.modules.evaluation.EvaluationReport.CategoryScore;
import com.manbo.modules.evaluation.EvaluationReport.QuestionEvaluation;
import com.manbo.modules.evaluation.EvaluationReport.ReferenceAnswer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.function.BiFunction;
import java.util.stream.Collectors;

/**
 * 统一面试评估服务
 * 文字面试和语音面试共用的评估逻辑：分批评估 + 结构化输出 + 二次汇总 + 降级兜底
 */
@Slf4j
@Service
public class UnifiedEvaluationService {

    private static final String DEGRADED_OVERALL_FEEDBACK = "模型评估失败后的系统降级。";

    private final PromptTemplate systemPromptTemplate;
    private final PromptTemplate userPromptTemplate;
    private final BeanOutputConverter<BatchReportDTO> outputConverter;
    private final BeanOutputConverter<MultiBatchEvalDTO> multiBatchOutputConverter;
    private final BeanOutputConverter<SingleBatchScoreOnlyDTO> singleScoreOnlyConverter;
    private final BeanOutputConverter<MultiBatchScoreOnlyDTO> multiScoreOnlyConverter;
    private final PromptTemplate summarySystemPromptTemplate;
    private final PromptTemplate summaryUserPromptTemplate;
    private final BeanOutputConverter<SummaryDTO> summaryOutputConverter;
    private final AiGatewayService aiGatewayService;
    private final AiUserContext aiUserContext;
    private final int evaluationBatchSize;
    private final int maxConcurrency;
    private final int maxResumeChars;
    private final int maxBatchReferenceChars;
    private final boolean fallbackSplitEnabled;
    private final int fallbackMaxExtraCalls;
    private final int fallbackMinGroups;
    private final Long summaryModelId;
    private final String summaryProviderCode;
    private final ResourceLoader resourceLoader;

    public UnifiedEvaluationService(
            AiGatewayService aiGatewayService,
            ResourceLoader resourceLoader,
            InterviewEvaluationProperties evaluationProperties) throws IOException {
        this(aiGatewayService, resourceLoader, evaluationProperties, null);
    }

    @Autowired
    public UnifiedEvaluationService(
            AiGatewayService aiGatewayService,
            ResourceLoader resourceLoader,
            InterviewEvaluationProperties evaluationProperties,
            @Autowired(required = false) AiUserContext aiUserContext) throws IOException {
        this.aiGatewayService = aiGatewayService;
        this.resourceLoader = resourceLoader;
        this.aiUserContext = aiUserContext;
        this.systemPromptTemplate = new PromptTemplate(loadPrompt(evaluationProperties.getSystemPromptPath()));
        this.userPromptTemplate = new PromptTemplate(loadPrompt(evaluationProperties.getUserPromptPath()));
        this.outputConverter = new BeanOutputConverter<>(BatchReportDTO.class);
        this.multiBatchOutputConverter = new BeanOutputConverter<>(MultiBatchEvalDTO.class);
        this.singleScoreOnlyConverter = new BeanOutputConverter<>(SingleBatchScoreOnlyDTO.class);
        this.multiScoreOnlyConverter = new BeanOutputConverter<>(MultiBatchScoreOnlyDTO.class);
        this.summarySystemPromptTemplate = new PromptTemplate(loadPrompt(evaluationProperties.getSummarySystemPromptPath()));
        this.summaryUserPromptTemplate = new PromptTemplate(loadPrompt(evaluationProperties.getSummaryUserPromptPath()));
        this.summaryOutputConverter = new BeanOutputConverter<>(SummaryDTO.class);
        this.evaluationBatchSize = Math.max(1, evaluationProperties.getBatchSize());
        this.maxConcurrency = Math.max(1, evaluationProperties.getMaxConcurrency());
        this.maxResumeChars = Math.max(300, evaluationProperties.getMaxResumeChars());
        this.maxBatchReferenceChars = Math.max(500, evaluationProperties.getMaxBatchReferenceChars());
        this.fallbackSplitEnabled = evaluationProperties.isFallbackSplitEnabled();
        this.fallbackMaxExtraCalls = Math.max(0, evaluationProperties.getFallbackMaxExtraCalls());
        this.fallbackMinGroups = Math.max(2, evaluationProperties.getFallbackMinGroups());
        this.summaryModelId = evaluationProperties.getSummaryModelId();
        this.summaryProviderCode = evaluationProperties.getSummaryProviderCode();
    }

    /**
     * 评估面试问答（文字和语音通用）
     */
    public EvaluationReport evaluate(String providerCode,
                                     String sessionId,
                                     List<QaRecord> qaRecords,
                                     String resumeText) {
        return evaluate(providerCode, sessionId, qaRecords, resumeText, null, null);
    }

    public EvaluationReport evaluate(String providerCode,
                                     String sessionId,
                                     List<QaRecord> qaRecords,
                                     String resumeText,
                                     String referenceContext) {
        return evaluate(providerCode, sessionId, qaRecords, resumeText, referenceContext, null);
    }

    public EvaluationReport evaluate(String providerCode,
                                     String sessionId,
                                     List<QaRecord> qaRecords,
                                     String resumeText,
                                     String fallbackReferenceContext,
                                     BiFunction<List<QaRecord>, Integer, String> batchReferenceProvider) {
        long totalStartMs = System.currentTimeMillis();
        log.info("开始评估面试: sessionId={}, 共{}题", sessionId, qaRecords.size());

        if (qaRecords.isEmpty()) {
            log.info("面试无问答记录，跳过 AI 评估: sessionId={}", sessionId);
            return buildReport(sessionId, qaRecords, List.of(),
                    "本次面试暂无可评估的问答记录。", List.of(), List.of());
        }

        String resumeContext = resumeText != null ? resumeText : "";
        if (resumeContext.length() > maxResumeChars) {
            resumeContext = resumeContext.substring(0, maxResumeChars) + "\n...(简历内容过长，已截断)";
        }
        String fallbackRef = fallbackReferenceContext != null ? fallbackReferenceContext.trim() : "";

        // 1. 跳过“未作答且题目本身已带参考答案”的题目，本地直接 0 分 + 复用参考答案，不耗 LLM Token
        Map<Integer, QuestionEvalDTO> preEvaluatedByIndex = new HashMap<>();
        List<QaRecord> llmRecords = new ArrayList<>();
        for (QaRecord q : qaRecords) {
            boolean unanswered = q.userAnswer() == null || q.userAnswer().isBlank();
            if (unanswered && q.hasOwnReferenceAnswer()) {
                preEvaluatedByIndex.put(q.questionIndex(), new QuestionEvalDTO(
                        q.questionIndex(), 0, "该题未作答。",
                        q.referenceAnswer(),
                        q.keyPoints() != null ? q.keyPoints() : List.of()
                ));
            } else {
                llmRecords.add(q);
            }
        }

        // 2. 分批并行评估（虚拟线程 + 有界信号量 + AiUserScope 显式透传）
        long batchStartMs = System.currentTimeMillis();
        int[] extraBudget = {fallbackMaxExtraCalls};
        List<BatchResult> batchResults = llmRecords.isEmpty()
                ? List.of()
                : evaluateInBatches(providerCode, sessionId, resumeContext, llmRecords,
                fallbackRef, batchReferenceProvider, extraBudget);
        long batchElapsedMs = System.currentTimeMillis() - batchStartMs;
        int extraRecoveryCalls = fallbackMaxExtraCalls - extraBudget[0];

        // 3. 合并批次结果与本地跳过的未答题，严格按原始 qaRecords 顺序对齐
        Map<Integer, QuestionEvalDTO> llmEvalByIndex = new HashMap<>();
        for (QuestionEvalDTO dto : mergeQuestionEvaluations(batchResults)) {
            llmEvalByIndex.put(dto.questionIndex(), dto);
        }
        List<QuestionEvalDTO> mergedEvaluations = new ArrayList<>(qaRecords.size());
        for (QaRecord q : qaRecords) {
            QuestionEvalDTO eval = preEvaluatedByIndex.get(q.questionIndex());
            if (eval == null) {
                eval = llmEvalByIndex.get(q.questionIndex());
            }
            mergedEvaluations.add(eval != null ? eval : new QuestionEvalDTO(
                    q.questionIndex(), 0, "该题未成功生成评估结果，系统按 0 分处理。", "", List.of()));
        }

        String fallbackFeedback = mergeOverallFeedback(batchResults);
        List<String> fallbackStrengths = mergeListItems(batchResults, true);
        List<String> fallbackImprovements = mergeListItems(batchResults, false);

        // 4. 按需二次汇总
        boolean summaryCalled = false;
        long summaryElapsedMs = 0L;
        SummaryDTO summary;
        boolean hasAnswered = qaRecords.stream()
                .anyMatch(q -> q.userAnswer() != null && !q.userAnswer().isBlank());
        if (!hasAnswered) {
            summary = new SummaryDTO(
                    "候选人未作答任何题目，暂无法形成有效技术能力评估。",
                    List.of(),
                    List.of("建议完成面试题目作答后再进行综合评估")
            );
        } else if (shouldRunSummary(batchResults)) {
            summaryCalled = true;
            long summaryStartMs = System.currentTimeMillis();
            summary = summarizeBatchResults(
                    providerCode, sessionId, resumeContext, qaRecords,
                    mergedEvaluations, fallbackFeedback, fallbackStrengths, fallbackImprovements
            );
            summaryElapsedMs = System.currentTimeMillis() - summaryStartMs;
        } else {
            summary = new SummaryDTO(fallbackFeedback, fallbackStrengths, fallbackImprovements);
        }

        long totalElapsedMs = System.currentTimeMillis() - totalStartMs;
        log.info("评估面试完成: sessionId={}, questions={}, skippedUnanswered={}, batches={}, extraRecoveryCalls={}, summaryCalled={}, batchElapsedMs={}, summaryElapsedMs={}, totalElapsedMs={}",
                sessionId, qaRecords.size(), preEvaluatedByIndex.size(), batchResults.size(),
                extraRecoveryCalls, summaryCalled, batchElapsedMs, summaryElapsedMs, totalElapsedMs);

        return buildReport(sessionId, qaRecords, mergedEvaluations,
                summary.overallFeedback(), summary.strengths(), summary.improvements());
    }

    private boolean shouldRunSummary(List<BatchResult> batchResults) {
        if (batchResults.isEmpty()) {
            return false;
        }
        if (batchResults.size() == 1) {
            BatchReportDTO only = batchResults.getFirst().report();
            if (only == null || DEGRADED_OVERALL_FEEDBACK.equals(only.overallFeedback())) {
                return false;
            }
            // 仅当单批走 recoverBatch 二分合并（overallFeedback 为空）时补一次汇总
            return only.overallFeedback() == null || only.overallFeedback().isBlank();
        }
        return true;
    }

    private String loadPrompt(String path) throws IOException {
        Resource resource = resourceLoader.getResource(path);
        return resource.getContentAsString(StandardCharsets.UTF_8);
    }

    private Long resolveEffectiveUserId() {
        Long scoped = AiUserScope.currentUserId();
        if (scoped != null) {
            return scoped;
        }
        return aiUserContext != null ? aiUserContext.currentUserId() : null;
    }

    private List<BatchResult> evaluateInBatches(String providerCode, String sessionId,
                                                String resumeContext, List<QaRecord> qaRecords,
                                                String fallbackReferenceContext,
                                                BiFunction<List<QaRecord>, Integer, String> batchReferenceProvider,
                                                int[] extraBudget) {
        List<List<QaGroup>> batches = packBatches(buildGroups(qaRecords));
        if (batches.isEmpty()) {
            return List.of();
        }
        boolean singleBatch = batches.size() == 1;
        Long effectiveUserId = resolveEffectiveUserId();

        // 1. 首轮分批：单批直接当前线程执行；多批使用虚拟线程 + Semaphore 有界并行
        BatchReportDTO[] initialReports = new BatchReportDTO[batches.size()];
        List<List<QaRecord>> flattenedBatches = batches.stream()
                .map(groups -> groups.stream().flatMap(g -> g.records().stream()).toList())
                .toList();

        if (singleBatch || maxConcurrency <= 1) {
            for (int i = 0; i < flattenedBatches.size(); i++) {
                List<QaRecord> flattened = flattenedBatches.get(i);
                String batchRef = resolveBatchReference(flattened, fallbackReferenceContext, batchReferenceProvider);
                initialReports[i] = evaluateBatch(providerCode, sessionId, resumeContext,
                        batchRef, flattened, singleBatch, effectiveUserId);
            }
        } else {
            Semaphore limiter = new Semaphore(maxConcurrency);
            try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
                List<Future<BatchReportDTO>> futures = new ArrayList<>(flattenedBatches.size());
                for (List<QaRecord> flattened : flattenedBatches) {
                    String batchRef = resolveBatchReference(flattened, fallbackReferenceContext, batchReferenceProvider);
                    futures.add(executor.submit(() -> {
                        limiter.acquire();
                        try {
                            // 关键：ScopedValue 不会自动跨线程池传播，必须显式绑定 userId
                            return AiUserScope.callWithUserId(effectiveUserId, () ->
                                    evaluateBatch(providerCode, sessionId, resumeContext,
                                            batchRef, flattened, false, effectiveUserId));
                        } finally {
                            limiter.release();
                        }
                    }));
                }
                for (int i = 0; i < futures.size(); i++) {
                    try {
                        initialReports[i] = futures.get(i).get();
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        log.error("并行批次评估被中断: sessionId={}, batchIndex={}", sessionId, i, ie);
                        initialReports[i] = null;
                    } catch (Exception e) {
                        log.error("并行批次评估任务异常: sessionId={}, batchIndex={}", sessionId, i, e);
                        initialReports[i] = null;
                    }
                }
            }
        }

        // 2. 对偶发失败的批次执行二分恢复（串行消费 extraBudget，保持预算确定性）
        List<BatchResult> results = new ArrayList<>(batches.size());
        for (int i = 0; i < batches.size(); i++) {
            List<QaRecord> flattened = flattenedBatches.get(i);
            BatchReportDTO report = initialReports[i];
            if (report == null && fallbackSplitEnabled) {
                String batchRef = resolveBatchReference(flattened, fallbackReferenceContext, batchReferenceProvider);
                report = recoverBatch(providerCode, sessionId, resumeContext, batchRef,
                        batches.get(i), extraBudget, 0);
            }
            results.add(new BatchResult(
                    flattened.stream().map(QaRecord::questionIndex).toList(), report));
        }
        return results;
    }

    private String resolveBatchReference(List<QaRecord> batch,
                                         String fallbackReferenceContext,
                                         BiFunction<List<QaRecord>, Integer, String> batchReferenceProvider) {
        // 优先使用当前批次题目的自带参考（知识库模式：精准且不重复发送全卷参考）
        String ownRef = buildBatchOwnReferenceContext(batch);
        String resolved;
        if (!ownRef.isBlank()) {
            resolved = ownRef;
        } else if (batchReferenceProvider != null) {
            String dynamicRef = batchReferenceProvider.apply(batch, maxBatchReferenceChars);
            resolved = dynamicRef != null ? dynamicRef.trim() : "";
        } else {
            resolved = fallbackReferenceContext != null ? fallbackReferenceContext : "";
        }
        if (resolved.length() > maxBatchReferenceChars) {
            resolved = resolved.substring(0, maxBatchReferenceChars) + "\n...(参考基线过长，已截断)";
        }
        return resolved;
    }

    private String buildBatchOwnReferenceContext(List<QaRecord> batch) {
        StringBuilder sb = new StringBuilder();
        for (QaRecord q : batch) {
            if (!q.hasOwnReference()) {
                continue;
            }
            sb.append("问题 questionIndex=").append(q.questionIndex()).append(": ")
                    .append(q.question()).append('\n');
            if (q.referenceAnswer() != null && !q.referenceAnswer().isBlank()) {
                sb.append("参考答案: ").append(q.referenceAnswer().trim()).append('\n');
            }
            if (q.keyPoints() != null && !q.keyPoints().isEmpty()) {
                sb.append("评分要点: ").append(String.join("；", q.keyPoints())).append('\n');
            }
            if (q.scoringRubric() != null && !q.scoringRubric().isBlank()) {
                sb.append("评分规则: ").append(q.scoringRubric().trim()).append('\n');
            }
            sb.append('\n');
        }
        return sb.toString().trim();
    }

    /**
     * 批次失败后的按组二分恢复。不会对已失败的组集合重复调用：
     * 可拆（组数 >= fallbackMinGroups）时立即二分，左右各自先 evaluate（耗预算）再对失败侧递归；
     * 不可拆时耗 1 次预算整段加试一次，仍失败则整段降级。追问组是不可拆分单元，永不逐题拆开。
     */
    private BatchReportDTO recoverBatch(String providerCode, String sessionId, String resumeContext,
                                        String referenceContext, List<QaGroup> groups,
                                        int[] extraBudget, int depth) {
        List<Integer> indexes = groups.stream()
                .flatMap(g -> g.records().stream()).map(QaRecord::questionIndex).toList();
        if (extraBudget[0] <= 0) {
            log.warn("评估批次恢复预算耗尽，降级: sessionId={}, groups={}, size={}, depth={}, failedIndexes={}",
                    sessionId, groups.size(), indexes.size(), depth, indexes);
            return degradedReport(indexes);
        }
        if (groups.size() >= fallbackMinGroups) {
            int mid = groups.size() / 2;
            List<List<QaGroup>> halves = List.of(groups.subList(0, mid), groups.subList(mid, groups.size()));
            // 先评价兄弟半批（健康侧先拿到预算），再对失败侧递归下钻
            BatchReportDTO[] halfReports = new BatchReportDTO[halves.size()];
            boolean[] halfFailed = new boolean[halves.size()];
            for (int i = 0; i < halves.size(); i++) {
                List<QaRecord> flattened = halves.get(i).stream()
                        .flatMap(g -> g.records().stream()).toList();
                if (extraBudget[0] <= 0) {
                    halfReports[i] = degradedReport(
                            flattened.stream().map(QaRecord::questionIndex).toList());
                    continue;
                }
                extraBudget[0] = extraBudget[0] - 1;
                halfReports[i] = evaluateBatch(providerCode, sessionId, resumeContext,
                        referenceContext, flattened);
                halfFailed[i] = halfReports[i] == null;
            }
            List<QuestionEvalDTO> merged = new ArrayList<>();
            for (int i = 0; i < halves.size(); i++) {
                List<QaRecord> flattened = halves.get(i).stream()
                        .flatMap(g -> g.records().stream()).toList();
                if (halfFailed[i]) {
                    halfReports[i] = recoverBatch(providerCode, sessionId, resumeContext, referenceContext,
                            halves.get(i), extraBudget, depth + 1);
                }
                merged.addAll(halfReports[i].questionEvaluations() != null
                        ? halfReports[i].questionEvaluations() : degradedReport(
                        flattened.stream().map(QaRecord::questionIndex).toList()).questionEvaluations());
            }
            return new BatchReportDTO("", List.of(), List.of(), merged);
        }
        // 不可再拆：整段加试一次（耗预算），仍失败则该段降级
        List<QaRecord> flattened = groups.stream().flatMap(g -> g.records().stream()).toList();
        extraBudget[0] = extraBudget[0] - 1;
        BatchReportDTO retried = evaluateBatch(providerCode, sessionId, resumeContext,
                referenceContext, flattened);
        if (retried == null) {
            log.warn("评估批次恢复最终失败，降级: sessionId={}, groups={}, size={}, depth={}, failedIndexes={}",
                    sessionId, groups.size(), indexes.size(), depth, indexes);
            return degradedReport(indexes);
        }
        return retried;
    }

    /**
     * 显式降级结果：0 分 + 「模型评估失败后的系统降级」反馈。
     * 与 merge 阶段缺索引的默认兜底句区分，不伪装成真实评分。
     */
    private BatchReportDTO degradedReport(List<Integer> indexes) {
        List<QuestionEvalDTO> evaluations = indexes.stream()
                .map(index -> new QuestionEvalDTO(index, 0,
                        "模型评估失败后的系统降级，该分数不代表真实表现。", "", List.of()))
                .toList();
        return new BatchReportDTO(DEGRADED_OVERALL_FEEDBACK, List.of(), List.of(), evaluations);
    }

    /**
     * 按输入顺序建立问答组：主问题为组 Key，合法追问挂到父问题所在组；
     * 父问题不存在、父索引指向未来题目等异常关系降级为独立组并告警
     */
    private List<QaGroup> buildGroups(List<QaRecord> qaRecords) {
        Set<Integer> knownIndexes = qaRecords.stream()
                .map(QaRecord::questionIndex).collect(Collectors.toSet());
        Map<Integer, QaGroup> groupByIndex = new HashMap<>();
        List<QaGroup> orderedGroups = new ArrayList<>();
        for (QaRecord q : qaRecords) {
            QaGroup target = null;
            if (q.followUp() && q.parentQuestionIndex() != null) {
                int parent = q.parentQuestionIndex();
                if (knownIndexes.contains(parent) && parent < q.questionIndex()) {
                    target = groupByIndex.get(parent);
                } else {
                    log.warn("追问父索引异常，降级为独立组: questionIndex={}, parentQuestionIndex={}",
                            q.questionIndex(), parent);
                }
            }
            if (target == null) {
                target = new QaGroup(new ArrayList<>());
                orderedGroups.add(target);
            }
            target.records().add(q);
            groupByIndex.put(q.questionIndex(), target);
        }
        return orderedGroups;
    }

    /**
     * 以组为不可拆分单元装批（保留组边界供失败恢复二分）；
     * 加入下一组会超过批次大小时先提交当前批次；
     * 单个组超过批次大小时允许其独占一个超限批次，优先保证上下文完整
     */
    private List<List<QaGroup>> packBatches(List<QaGroup> groups) {
        List<List<QaGroup>> batches = new ArrayList<>();
        List<QaGroup> current = new ArrayList<>();
        int currentSize = 0;
        for (QaGroup group : groups) {
            if (currentSize > 0 && currentSize + group.records().size() > evaluationBatchSize) {
                batches.add(current);
                current = new ArrayList<>();
                currentSize = 0;
            }
            current.add(group);
            currentSize += group.records().size();
        }
        if (!current.isEmpty()) {
            batches.add(current);
        }
        return batches;
    }

    private BatchReportDTO evaluateBatch(String providerCode, String sessionId,
                                         String resumeContext, String referenceContext,
                                         List<QaRecord> batch) {
        return evaluateBatch(providerCode, sessionId, resumeContext, referenceContext,
                batch, false, resolveEffectiveUserId());
    }

    private BatchReportDTO evaluateBatch(String providerCode, String sessionId,
                                         String resumeContext, String referenceContext,
                                         List<QaRecord> batch, boolean includeBatchSummary,
                                         Long effectiveUserId) {
        long startMs = System.currentTimeMillis();
        String qaRecords = buildQARecords(batch);
        String systemPrompt = systemPromptTemplate.render();

        Map<String, Object> variables = new HashMap<>();
        variables.put("resumeText", (resumeContext != null && !resumeContext.isBlank()) ? resumeContext : "无");
        variables.put("qaRecords", qaRecords);
        variables.put("referenceContext",
                (referenceContext != null && !referenceContext.isBlank()) ? referenceContext : "无");
        String userPrompt = userPromptTemplate.render(variables);

        boolean scoreOnly = !batch.isEmpty() && batch.stream().allMatch(QaRecord::hasOwnReferenceAnswer);
        BeanOutputConverter<?> activeConverter = selectConverter(includeBatchSummary, scoreOnly);
        String systemPromptWithFormat = systemPrompt + "\n\n" + activeConverter.getFormat();

        AiChatRequest request = AiChatRequest.builder()
                .userId(effectiveUserId)
                .scene("INTERVIEW_EVALUATION")
                .providerCode(providerCode)
                .chatProfile(ChatProfile.PLAIN)
                .systemPrompt(systemPromptWithFormat)
                .userPrompt(userPrompt)
                .logContext("批次评估")
                .build();
        try {
            BatchReportDTO result = invokeAndNormalizeBatch(request, batch, includeBatchSummary, scoreOnly);
            log.info("批次评估成功: sessionId={}, batchSize={}, scoreOnly={}, includeSummary={}, systemChars={}, userChars={}, elapsedMs={}",
                    sessionId, batch.size(), scoreOnly, includeBatchSummary,
                    systemPromptWithFormat.length(), userPrompt.length(),
                    System.currentTimeMillis() - startMs);
            return result;
        } catch (Exception e) {
            log.error("批次评估失败: sessionId={}, batchSize={}, scoreOnly={}, includeSummary={}, systemChars={}, userChars={}, elapsedMs={}",
                    sessionId, batch.size(), scoreOnly, includeBatchSummary,
                    systemPromptWithFormat.length(), userPrompt.length(),
                    System.currentTimeMillis() - startMs, e);
            return null;
        }
    }

    private BeanOutputConverter<?> selectConverter(boolean includeBatchSummary, boolean scoreOnly) {
        if (scoreOnly) {
            return includeBatchSummary ? singleScoreOnlyConverter : multiScoreOnlyConverter;
        }
        return includeBatchSummary ? outputConverter : multiBatchOutputConverter;
    }

    private BatchReportDTO invokeAndNormalizeBatch(AiChatRequest request, List<QaRecord> batch,
                                                   boolean includeBatchSummary, boolean scoreOnly) {
        if (scoreOnly && includeBatchSummary) {
            SingleBatchScoreOnlyDTO dto = aiGatewayService.structured(
                    request, singleScoreOnlyConverter,
                    ErrorCode.INTERVIEW_EVALUATION_FAILED, "批次评估失败：", log);
            return dto == null ? null : new BatchReportDTO(
                    dto.overallFeedback(), dto.strengths(), dto.improvements(),
                    attachOwnReferences(dto.questionEvaluations(), batch));
        }
        if (scoreOnly) {
            MultiBatchScoreOnlyDTO dto = aiGatewayService.structured(
                    request, multiScoreOnlyConverter,
                    ErrorCode.INTERVIEW_EVALUATION_FAILED, "批次评估失败：", log);
            return dto == null ? null : new BatchReportDTO(
                    "", List.of(), List.of(),
                    attachOwnReferences(dto.questionEvaluations(), batch));
        }
        if (includeBatchSummary) {
            return aiGatewayService.structured(
                    request, outputConverter,
                    ErrorCode.INTERVIEW_EVALUATION_FAILED, "批次评估失败：", log);
        }
        MultiBatchEvalDTO dto = aiGatewayService.structured(
                request, multiBatchOutputConverter,
                ErrorCode.INTERVIEW_EVALUATION_FAILED, "批次评估失败：", log);
        return dto == null ? null : new BatchReportDTO(
                "", List.of(), List.of(), dto.questionEvaluations());
    }

    private List<QuestionEvalDTO> attachOwnReferences(List<ScoredQuestionEvalDTO> scoredList, List<QaRecord> batch) {
        if (scoredList == null || scoredList.isEmpty()) {
            return List.of();
        }
        Map<Integer, QaRecord> byIndex = batch.stream()
                .collect(Collectors.toMap(QaRecord::questionIndex, q -> q, (a, b) -> a));
        return scoredList.stream()
                .filter(Objects::nonNull)
                .map(s -> {
                    QaRecord q = byIndex.get(s.questionIndex());
                    String refAnswer = q != null && q.referenceAnswer() != null ? q.referenceAnswer() : "";
                    List<String> keyPoints = q != null && q.keyPoints() != null ? q.keyPoints() : List.of();
                    return new QuestionEvalDTO(s.questionIndex(), s.score(), s.feedback(), refAnswer, keyPoints);
                })
                .toList();
    }

    private String buildQARecords(List<QaRecord> batch) {
        StringBuilder sb = new StringBuilder();
        for (QaRecord q : batch) {
            String relation = q.followUp() && q.parentQuestionIndex() != null
                    ? String.format("（追问，针对 questionIndex=%d）", q.parentQuestionIndex())
                    : "";
            sb.append(String.format("问题 questionIndex=%d [%s]%s: %s\n",
                    q.questionIndex(), q.category(), relation, q.question()));
            sb.append(String.format("回答: %s\n\n",
                    q.userAnswer() != null ? q.userAnswer() : "(未回答)"));
        }
        return sb.toString();
    }

    /**
     * 按模型返回的 questionIndex 显式映射回原始题目：
     * - 索引全部合法：按索引写回对应位置
     * - 返回数量与输入一致且索引完全不可用（无任何合法索引，或整批呈现一致的 1-based 偏移）：
     * 对整批按位置对齐
     * - 其余情况：合法索引按索引写回，非法或缺失的索引只降级该位置为 0 分，
     * 不做半索引半位置的混用（避免同一份评估被重复消费或错位）
     */
    private List<QuestionEvalDTO> mergeQuestionEvaluations(List<BatchResult> batchResults) {
        List<QuestionEvalDTO> merged = new ArrayList<>();
        for (BatchResult result : batchResults) {
            List<Integer> expectedIndexes = result.questionIndexes();
            List<QuestionEvalDTO> current =
                    result.report() != null && result.report().questionEvaluations() != null
                            ? result.report().questionEvaluations()
                            : List.of();

            Map<Integer, QuestionEvalDTO> byIndex = new HashMap<>();
            Set<Integer> returnedIndexes = new LinkedHashSet<>();
            for (QuestionEvalDTO dto : current) {
                if (dto == null) {
                    continue;
                }
                returnedIndexes.add(dto.questionIndex());
                if (expectedIndexes.contains(dto.questionIndex())) {
                    byIndex.putIfAbsent(dto.questionIndex(), dto);
                }
            }
            boolean countsMatch = current.size() == expectedIndexes.size();
            boolean allMapped = byIndex.size() == expectedIndexes.size();
            boolean oneBasedShift = !allMapped && countsMatch
                    && isConsistentOneBasedShift(returnedIndexes, expectedIndexes);
            boolean noUsableIndex = byIndex.isEmpty() && countsMatch;
            boolean positionalFallback = oneBasedShift || noUsableIndex;

            for (int i = 0; i < expectedIndexes.size(); i++) {
                int originalIndex = expectedIndexes.get(i);
                QuestionEvalDTO dto = positionalFallback
                        ? current.get(i)
                        : byIndex.get(originalIndex);
                if (dto != null && dto.questionIndex() != originalIndex) {
                    dto = new QuestionEvalDTO(originalIndex, dto.score(), dto.feedback(),
                            dto.referenceAnswer(), dto.keyPoints());
                }
                merged.add(dto != null ? dto : new QuestionEvalDTO(
                        originalIndex, 0, "该题未成功生成评估结果，系统按 0 分处理。", "", List.of()));
            }
        }
        return merged;
    }

    /**
     * 判断返回的索引是否为整批一致的 1-based 重编号（每个原始索引 +1，且数量一致）
     */
    private boolean isConsistentOneBasedShift(Set<Integer> returnedIndexes,
                                              List<Integer> expectedIndexes) {
        Set<Integer> shifted = expectedIndexes.stream()
                .map(i -> i + 1).collect(Collectors.toSet());
        return returnedIndexes.equals(shifted);
    }

    private String mergeOverallFeedback(List<BatchResult> batchResults) {
        String feedback = batchResults.stream()
                .map(BatchResult::report)
                .filter(r -> r != null && r.overallFeedback() != null && !r.overallFeedback().isBlank())
                .map(BatchReportDTO::overallFeedback)
                .collect(Collectors.joining("\n\n"));
        return feedback.isBlank() ? "本次面试已完成分批评估，但未生成有效综合评语。" : feedback;
    }

    private List<String> mergeListItems(List<BatchResult> batchResults, boolean strengthsMode) {
        Set<String> merged = new LinkedHashSet<>();
        for (BatchResult result : batchResults) {
            BatchReportDTO report = result.report();
            if (report == null) continue;
            List<String> items = strengthsMode ? report.strengths() : report.improvements();
            if (items == null) continue;
            items.stream()
                    .filter(item -> item != null && !item.isBlank())
                    .map(String::trim)
                    .forEach(merged::add);
        }
        return merged.stream().limit(8).toList();
    }

    private SummaryDTO summarizeBatchResults(
            String providerCode, String sessionId, String resumeContext,
            List<QaRecord> qaRecords, List<QuestionEvalDTO> evaluations,
            String fallbackFeedback, List<String> fallbackStrengths, List<String> fallbackImprovements) {
        try {
            String summarySystem = summarySystemPromptTemplate.render();
            Map<String, Object> vars = new HashMap<>();
            vars.put("resumeText", resumeContext);
            vars.put("categorySummary", buildCategorySummary(qaRecords, evaluations));
            vars.put("questionHighlights", buildQuestionHighlights(qaRecords, evaluations));
            vars.put("fallbackOverallFeedback", fallbackFeedback);
            vars.put("fallbackStrengths", String.join("\n", fallbackStrengths));
            vars.put("fallbackImprovements", String.join("\n", fallbackImprovements));
            String summaryUser = summaryUserPromptTemplate.render(vars);

            String systemWithFormat = summarySystem + "\n\n" + summaryOutputConverter.getFormat();

            String effectiveSummaryProvider = (summaryProviderCode != null && !summaryProviderCode.isBlank())
                    ? summaryProviderCode
                    : providerCode;

            SummaryDTO dto = aiGatewayService.structured(
                    AiChatRequest.builder()
                            .userId(resolveEffectiveUserId())
                            .scene("INTERVIEW_SUMMARY")
                            .modelId(summaryModelId)
                            .providerCode(effectiveSummaryProvider)
                            .chatProfile(ChatProfile.PLAIN)
                            .systemPrompt(systemWithFormat)
                            .userPrompt(summaryUser)
                            .logContext("二次汇总评估")
                            .build(),
                    summaryOutputConverter,
                    ErrorCode.INTERVIEW_EVALUATION_FAILED, "总结评估失败：", log
            );

            String feedback = dto != null && dto.overallFeedback() != null && !dto.overallFeedback().isBlank()
                    ? dto.overallFeedback() : fallbackFeedback;
            List<String> strengths = sanitizeItems(dto != null ? dto.strengths() : null, fallbackStrengths);
            List<String> improvements = sanitizeItems(dto != null ? dto.improvements() : null, fallbackImprovements);
            return new SummaryDTO(feedback, strengths, improvements);
        } catch (Exception e) {
            log.warn("二次汇总评估失败，降级到批次聚合结果: sessionId={}", sessionId, e);
            return new SummaryDTO(fallbackFeedback, fallbackStrengths, fallbackImprovements);
        }
    }

    private List<String> sanitizeItems(List<String> primary, List<String> fallback) {
        List<String> source = (primary != null && !primary.isEmpty()) ? primary : fallback;
        if (source == null || source.isEmpty()) return List.of();
        return source.stream()
                .filter(item -> item != null && !item.isBlank())
                .map(String::trim).distinct().limit(8).toList();
    }

    private EvaluationReport buildReport(String sessionId, List<QaRecord> qaRecords,
                                         List<QuestionEvalDTO> evaluations,
                                         String overallFeedback,
                                         List<String> strengths, List<String> improvements) {
        List<QuestionEvaluation> questionDetails = new ArrayList<>();
        List<ReferenceAnswer> referenceAnswers = new ArrayList<>();
        Map<String, List<Integer>> categoryScoresMap = new HashMap<>();

        long answeredCount = qaRecords.stream()
                .filter(q -> q.userAnswer() != null && !q.userAnswer().isBlank())
                .count();

        int evalSize = evaluations != null ? evaluations.size() : 0;

        for (int i = 0; i < qaRecords.size(); i++) {
            QaRecord q = qaRecords.get(i);
            QuestionEvalDTO eval = i < evalSize ? evaluations.get(i) : null;

            boolean hasAnswer = q.userAnswer() != null && !q.userAnswer().isBlank();
            int score = hasAnswer && eval != null ? eval.score() : 0;
            String feedback = eval != null && eval.feedback() != null
                    ? eval.feedback() : "该题未成功生成评估反馈。";
            String refAnswer = eval != null && eval.referenceAnswer() != null
                    ? eval.referenceAnswer() : "";
            List<String> keyPoints = eval != null && eval.keyPoints() != null
                    ? eval.keyPoints() : List.of();

            questionDetails.add(new QuestionEvaluation(
                    q.questionIndex(), q.question(), q.category(), q.userAnswer(), score, feedback
            ));
            referenceAnswers.add(new ReferenceAnswer(
                    q.questionIndex(), q.question(), refAnswer, keyPoints
            ));
            categoryScoresMap.computeIfAbsent(q.category(), k -> new ArrayList<>()).add(score);
        }

        List<CategoryScore> categoryScores = categoryScoresMap.entrySet().stream()
                .map(e -> new CategoryScore(
                        e.getKey(),
                        (int) e.getValue().stream().mapToInt(Integer::intValue).average().orElse(0),
                        e.getValue().size()
                ))
                .collect(Collectors.toList());

        int overallScore = answeredCount == 0 ? 0
                : (int) questionDetails.stream().mapToInt(QuestionEvaluation::score).average().orElse(0);

        return new EvaluationReport(
                sessionId, qaRecords.size(), overallScore, categoryScores, questionDetails,
                overallFeedback,
                strengths != null ? strengths : List.of(),
                improvements != null ? improvements : List.of(),
                referenceAnswers
        );
    }

    private String buildCategorySummary(List<QaRecord> qaRecords, List<QuestionEvalDTO> evaluations) {
        Map<String, List<Integer>> categoryScores = new HashMap<>();
        for (int i = 0; i < qaRecords.size(); i++) {
            QaRecord q = qaRecords.get(i);
            QuestionEvalDTO eval = i < evaluations.size() ? evaluations.get(i) : null;
            int score = 0;
            if (eval != null && q.userAnswer() != null && !q.userAnswer().isBlank()) {
                score = eval.score();
            }
            categoryScores.computeIfAbsent(q.category(), k -> new ArrayList<>()).add(score);
        }
        return categoryScores.entrySet().stream()
                .map(entry -> {
                    int avg = (int) entry.getValue().stream().mapToInt(Integer::intValue).average().orElse(0);
                    return String.format("- %s: 平均分 %d, 题数 %d", entry.getKey(), avg, entry.getValue().size());
                })
                .sorted()
                .collect(Collectors.joining("\n"));
    }

    private String buildQuestionHighlights(List<QaRecord> qaRecords, List<QuestionEvalDTO> evaluations) {
        List<String> highlights = new ArrayList<>();
        for (int i = 0; i < qaRecords.size(); i++) {
            QaRecord q = qaRecords.get(i);
            QuestionEvalDTO eval = i < evaluations.size() ? evaluations.get(i) : null;
            int score = eval != null ? eval.score() : 0;
            String feedback = eval != null && eval.feedback() != null ? eval.feedback() : "";
            String shortQ = q.question().length() > 50 ? q.question().substring(0, 50) + "..." : q.question();
            String shortF = feedback.length() > 80 ? feedback.substring(0, 80) + "..." : feedback;
            highlights.add(String.format("- Q%d | %s | 分数:%d | 反馈:%s", q.questionIndex() + 1, shortQ, score, shortF));
        }
        return highlights.stream().limit(20).collect(Collectors.joining("\n"));
    }

    // 单批完整评估结果（移除未使用的 overallScore）
    public record BatchReportDTO(
            String overallFeedback,
            List<String> strengths,
            List<String> improvements,
            List<QuestionEvalDTO> questionEvaluations
    ) {
    }

    // 多批普通评估结果（批次阶段不生成会被二次汇总覆盖的总结字段）
    public record MultiBatchEvalDTO(
            List<QuestionEvalDTO> questionEvaluations
    ) {
    }

    // 已有参考答案场景：仅打分与反馈（知识库面试不再浪费 50%~65% 输出 Token 重复写参考答案）
    public record ScoredQuestionEvalDTO(
            int questionIndex,
            int score,
            String feedback
    ) {
    }

    public record SingleBatchScoreOnlyDTO(
            String overallFeedback,
            List<String> strengths,
            List<String> improvements,
            List<ScoredQuestionEvalDTO> questionEvaluations
    ) {
    }

    public record MultiBatchScoreOnlyDTO(
            List<ScoredQuestionEvalDTO> questionEvaluations
    ) {
    }

    public record QuestionEvalDTO(
            int questionIndex,
            int score,
            String feedback,
            String referenceAnswer,
            List<String> keyPoints
    ) {
    }

    private record BatchResult(
            List<Integer> questionIndexes,
            BatchReportDTO report
    ) {
    }

    /**
     * 问答组：主问题与其追问构成的不可拆分单元
     */
    private record QaGroup(List<QaRecord> records) {
    }

    record SummaryDTO(
            String overallFeedback,
            List<String> strengths,
            List<String> improvements
    ) {
    }
}
