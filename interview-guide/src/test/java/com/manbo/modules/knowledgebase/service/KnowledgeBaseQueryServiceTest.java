package com.manbo.modules.knowledgebase.service;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.infrastructure.ai.gateway.AiChatRequest;
import com.manbo.infrastructure.ai.gateway.AiGatewayService;
import com.manbo.modules.knowledgebase.config.KnowledgeBaseQueryProperties;
import com.manbo.modules.knowledgebase.dto.QueryRequest;
import com.manbo.modules.knowledgebase.dto.QueryResponse;
import com.manbo.modules.knowledgebase.metrics.RagMetrics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.document.Document;
import org.springframework.core.io.DefaultResourceLoader;
import reactor.core.publisher.Flux;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@DisplayName("知识库 RAG 查询服务")
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class KnowledgeBaseQueryServiceTest {

    private static final String NO_RESULT_RESPONSE =
            "抱歉，在选定的知识库中未检索到相关信息。请换一个更具体的关键词或补充上下文后再试。";
    private static final String REWRITE_CONTEXT = "kb_query_rewrite";

    @Mock
    private AiGatewayService aiGatewayService;
    @Mock
    private RagMetrics ragMetrics;
    @Mock
    private KnowledgeBaseVectorService vectorService;
    @Mock
    private KnowledgeBaseListService listService;
    @Mock
    private KnowledgeBaseCountService countService;

    private KnowledgeBaseQueryService service;

    private static Document doc(String id, String text, Double score) {
        Document.Builder builder = Document.builder()
                .id(id)
                .text(text)
                .metadata(Map.of("source_name", "手册"));
        if (score != null) {
            builder.score(score);
        }
        return builder.build();
    }

    // ==================== 同步问答 - 参数校验与主链路 ====================

    @BeforeEach
    void setUp() throws IOException {
        service = newService(true, false);
        when(listService.getKnowledgeBaseNames(anyList())).thenReturn(List.of());
    }

    @Test
    @DisplayName("TC-01 query 为空或 kbIds 为空：拒答话术 + invalid_request 指标，不触发改写与检索")
    void tc01_blankQueryOrEmptyKbIdsRejected() {
        String nullQuery = service.answerQuestion(List.of(1L), null);
        String emptyKbIds = service.answerQuestion(List.of(), "什么是RAG");

        assertThat(nullQuery).isEqualTo(NO_RESULT_RESPONSE);
        assertThat(emptyKbIds).isEqualTo(NO_RESULT_RESPONSE);
        verify(ragMetrics, times(2)).recordRequest("sync", "reject");
        verify(ragMetrics, times(2)).recordRefusal("invalid_request");
        verify(countService, never()).updateQuestionCounts(anyList());
        verify(vectorService, never()).similaritySearch(anyString(), anyList(), anyInt(), anyDouble());
        verify(aiGatewayService, never()).chat(any());
    }

    @Test
    @DisplayName("TC-02 正常命中：返回带引用尾注的回答，success 指标只记一次")
    void tc02_normalHitAppendsSourcesFooter() {
        stubChat("什么是RAG", "RAG 是检索增强生成。");
        when(vectorService.similaritySearch(anyString(), anyList(), anyInt(), anyDouble()))
                .thenReturn(List.of(doc("d1", "片段一", 0.9)));
        when(listService.getKnowledgeBaseNames(List.of(1L))).thenReturn(List.of("Java 手册"));

        QueryResponse response = service.queryKnowledgeBase(new QueryRequest(List.of(1L), "什么是RAG"));

        assertThat(response.answer()).startsWith("RAG 是检索增强生成。");
        assertThat(response.answer()).contains("参考片段（本次检索提供）").contains("[S1]");
        assertThat(response.knowledgeBaseId()).isEqualTo(1L);
        assertThat(response.knowledgeBaseName()).isEqualTo("Java 手册");
        verify(ragMetrics, times(1)).recordRequest("sync", "success");
        verify(ragMetrics, never()).recordRequest("sync", "error");
    }

    @Test
    @DisplayName("TC-03 检索无命中：返回拒答话术，记 reject/no_hit，不计系统错误")
    void tc03_noHitReturnsRefusal() {
        stubChat("改写后的问题", "不应被调用");
        when(vectorService.similaritySearch(anyString(), anyList(), anyInt(), anyDouble()))
                .thenReturn(List.of());

        String answer = service.answerQuestion(List.of(1L), "什么是RAG");

        assertThat(answer).isEqualTo(NO_RESULT_RESPONSE);
        verify(ragMetrics).recordRequest("sync", "reject");
        verify(ragMetrics).recordRefusal("no_hit");
        verify(ragMetrics, never()).recordRequest("sync", "error");
    }

    @Test
    @DisplayName("TC-04 上游异常：统一转换为 KNOWLEDGE_BASE_QUERY_FAILED，error 只打点一次")
    void tc04_upstreamExceptionConverted() {
        stubChat("改写后的问题", "不应被调用");
        when(vectorService.similaritySearch(anyString(), anyList(), anyInt(), anyDouble()))
                .thenThrow(new RuntimeException("vector down"));

        assertThatThrownBy(() -> service.answerQuestion(List.of(1L), "什么是RAG"))
                .isInstanceOf(BusinessException.class)
                .satisfies(thrown -> assertThat(((BusinessException) thrown).getCode())
                        .isEqualTo(ErrorCode.KNOWLEDGE_BASE_QUERY_FAILED.getCode()));

        verify(ragMetrics, times(1)).recordRequest("sync", "error");
    }

    @Test
    @DisplayName("TC-05 响应封装：成功态三字段有值且名称按「、」拼接；失败态抛业务异常")
    void tc05_responseFieldsForSuccessAndFailure() {
        stubChat("什么是RAG", "答案内容");
        when(vectorService.similaritySearch(anyString(), anyList(), anyInt(), anyDouble()))
                .thenReturn(List.of(doc("d1", "片段一", 0.9)));
        when(listService.getKnowledgeBaseNames(List.of(1L, 2L)))
                .thenReturn(List.of("Java 手册", "Spring 手册"));

        QueryResponse success = service.queryKnowledgeBase(new QueryRequest(List.of(1L, 2L), "什么是RAG"));

        assertThat(success.answer()).isNotBlank();
        assertThat(success.knowledgeBaseId()).isEqualTo(1L);
        assertThat(success.knowledgeBaseName()).isEqualTo("Java 手册、Spring 手册");

        when(vectorService.similaritySearch(anyString(), anyList(), anyInt(), anyDouble()))
                .thenThrow(new RuntimeException("boom"));
        assertThatThrownBy(() -> service.queryKnowledgeBase(new QueryRequest(List.of(1L), "什么是RAG")))
                .isInstanceOf(BusinessException.class);
    }

    // ==================== 流式问答 ====================

    @Test
    @DisplayName("TC-06 kbIds 为空列表时 queryKnowledgeBase 抛 NoSuchElementException（缺陷记录）")
    void tc06_emptyKbIdsThrowsNoSuchElement() {
        assertThatThrownBy(() -> service.queryKnowledgeBase(new QueryRequest(List.of(), "什么是RAG")))
                .isInstanceOf(NoSuchElementException.class);
    }

    @Test
    @DisplayName("TC-07 流式正常：按序推送多块 chunk，末尾追加引用尾注，success 只记一次")
    void tc07_streamChunksThenFooter() {
        stubChat("什么是RAG", "不应被调用");
        when(vectorService.similaritySearch(anyString(), anyList(), anyInt(), anyDouble()))
                .thenReturn(List.of(doc("d1", "片段一", 0.9)));
        String head = "检索增强生成把向量检索与生成模型结合，先检索相关片段再生成答案。".repeat(4);
        when(aiGatewayService.stream(any())).thenReturn(Flux.just(head, "第二块内容。", "第三块内容。"));

        List<String> chunks = service.answerQuestionStream(List.of(1L), "什么是RAG").collectList().block();

        assertThat(chunks).hasSize(4);
        assertThat(chunks.get(0)).isEqualTo(head);
        assertThat(chunks.get(1)).isEqualTo("第二块内容。");
        assertThat(chunks.get(2)).isEqualTo("第三块内容。");
        assertThat(chunks.get(3)).contains("参考片段（本次检索提供）").contains("[S1]");
        verify(ragMetrics, times(1)).recordRequest("stream", "success");
    }

    @Test
    @DisplayName("TC-08 流式上游错误：抛出业务异常，error 只打点一次")
    void tc08_streamErrorPropagatesAsBusinessException() {
        stubChat("什么是RAG", "不应被调用");
        when(vectorService.similaritySearch(anyString(), anyList(), anyInt(), anyDouble()))
                .thenReturn(List.of(doc("d1", "片段一", 0.9)));
        when(aiGatewayService.stream(any())).thenReturn(Flux.error(new RuntimeException("stream down")));

        assertThatThrownBy(() -> service.answerQuestionStream(List.of(1L), "什么是RAG").collectList().block())
                .isInstanceOf(BusinessException.class);

        verify(ragMetrics, times(1)).recordRequest("stream", "error");
    }

    @Test
    @DisplayName("TC-09 命中 [NO_RESULT] 协议标记：拦截并替换为固定话术，不透传原始标记")
    void tc09_noResultMarkerIntercepted() {
        stubChat("什么是RAG", "不应被调用");
        when(vectorService.similaritySearch(anyString(), anyList(), anyInt(), anyDouble()))
                .thenReturn(List.of(doc("d1", "片段一", 0.9)));
        when(aiGatewayService.stream(any()))
                .thenReturn(Flux.just("[NO_RESULT]"));

        List<String> chunks = service.answerQuestionStream(List.of(1L), "什么是RAG").collectList().block();

        assertThat(chunks).containsExactly(NO_RESULT_RESPONSE);
        assertThat(String.join("", chunks)).doesNotContain("[NO_RESULT]");
        verify(ragMetrics).recordRequest("stream", "reject");
        verify(ragMetrics).recordRefusal("no_hit");
    }

    // ==================== Query 改写 ====================

    @Test
    @DisplayName("TC-10 拒答词出现在探测窗口外：全部放行，不误伤正常回答")
    void tc10_refusalAfterProbeWindowPassesThrough() {
        stubChat("什么是RAG", "不应被调用");
        when(vectorService.similaritySearch(anyString(), anyList(), anyInt(), anyDouble()))
                .thenReturn(List.of(doc("d1", "片段一", 0.9)));
        String head = "正常回答内容。".repeat(30);
        String tail = "补充说明：未检索到相关信息时应当拒答。";
        when(aiGatewayService.stream(any())).thenReturn(Flux.just(head, tail));

        List<String> chunks = service.answerQuestionStream(List.of(1L), "什么是RAG").collectList().block();

        assertThat(chunks).hasSize(3);
        assertThat(chunks.get(0)).isEqualTo(head);
        assertThat(chunks.get(1)).isEqualTo(tail);
        assertThat(chunks).noneMatch(chunk -> chunk.equals(NO_RESULT_RESPONSE));
        verify(ragMetrics).recordRequest("stream", "success");
    }

    @Test
    @DisplayName("TC-11 改写关闭：跳过改写，使用原 query 检索并记 disabled")
    void tc11_rewriteDisabledUsesOriginalQuery() throws IOException {
        service = newService(false, false);
        when(aiGatewayService.chat(any())).thenReturn("答案");
        when(vectorService.similaritySearch(anyString(), anyList(), anyInt(), anyDouble()))
                .thenReturn(List.of(doc("d1", "片段一", 0.9)));

        service.answerQuestion(List.of(1L), "什么是RAG");

        verify(ragMetrics).recordRewriteFallback("disabled");
        verify(vectorService).similaritySearch(eq("什么是RAG"), anyList(), anyInt(), anyDouble());
        verify(aiGatewayService, times(1)).chat(any());
    }

    @Test
    @DisplayName("TC-12 改写结果为空：回退原 query 继续检索")
    void tc12_blankRewriteFallsBackToOriginalQuery() {
        stubChat("   ", "答案");
        when(vectorService.similaritySearch(anyString(), anyList(), anyInt(), anyDouble()))
                .thenReturn(List.of(doc("d1", "片段一", 0.9)));

        String answer = service.answerQuestion(List.of(1L), "什么是RAG");

        assertThat(answer).startsWith("答案");
        verify(vectorService).similaritySearch(eq("什么是RAG"), anyList(), anyInt(), anyDouble());
        verify(ragMetrics).recordRewriteFallback("blank");
    }

    @Test
    @DisplayName("TC-13 改写与原 query 一致：记 unchanged 且只走单路检索")
    void tc13_unchangedRewriteUsesSingleRetrieval() {
        stubChat("什么是RAG", "答案");
        when(vectorService.similaritySearch(anyString(), anyList(), anyInt(), anyDouble()))
                .thenReturn(List.of(doc("d1", "片段一", 0.9)));

        service.answerQuestion(List.of(1L), "什么是RAG");

        verify(ragMetrics).recordRewriteFallback("unchanged");
        verify(vectorService, times(1)).similaritySearch(anyString(), anyList(), anyInt(), anyDouble());
    }

    @Test
    @DisplayName("TC-14 改写异常：记 error 并回退原 query，主流程不中断")
    void tc14_rewriteErrorFallsBackToOriginalQuery() {
        when(aiGatewayService.chat(any())).thenAnswer(invocation -> {
            AiChatRequest request = invocation.getArgument(0);
            if (REWRITE_CONTEXT.equals(request.logContext())) {
                throw new RuntimeException("rewrite down");
            }
            return "答案";
        });
        when(vectorService.similaritySearch(anyString(), anyList(), anyInt(), anyDouble()))
                .thenReturn(List.of(doc("d1", "片段一", 0.9)));

        String answer = service.answerQuestion(List.of(1L), "什么是RAG");

        assertThat(answer).startsWith("答案");
        verify(ragMetrics).recordRewriteFallback("error");
        verify(vectorService).similaritySearch(eq("什么是RAG"), anyList(), anyInt(), anyDouble());
    }

    // ==================== 检索参数与双路融合 ====================

    @Test
    @DisplayName("TC-15 历史助手回复按 200 字符截断")
    void tc15_historyTruncatedTo200Chars() {
        when(aiGatewayService.chat(any())).thenReturn("什么是RAG");
        when(vectorService.similaritySearch(anyString(), anyList(), anyInt(), anyDouble()))
                .thenReturn(List.of(doc("d1", "片段一", 0.9)));
        List<Message> history = List.of(
                new UserMessage("上一轮问题"),
                new AssistantMessage("助".repeat(300)));

        service.retrieveOnly(List.of(1L), "什么是RAG", history);

        ArgumentCaptor<AiChatRequest> captor = ArgumentCaptor.forClass(AiChatRequest.class);
        verify(aiGatewayService).chat(captor.capture());
        String rewritePrompt = captor.getValue().userPrompt();
        assertThat(rewritePrompt).contains("助手: " + "助".repeat(200) + "...");
        assertThat(rewritePrompt).doesNotContain("助".repeat(201));
    }

    @Test
    @DisplayName("TC-16 按 query 长度分档动态 topK/minScore")
    void tc16_dynamicSearchParamsByQueryLength() throws IOException {
        service = newService(false, false);
        when(aiGatewayService.chat(any())).thenReturn("答案");
        when(vectorService.similaritySearch(anyString(), anyList(), anyInt(), anyDouble()))
                .thenReturn(List.of(doc("d1", "片段一", 0.9)));

        service.answerQuestion(List.of(1L), "RAG是");
        service.answerQuestion(List.of(1L), "什么是检索增强生成技术");
        service.answerQuestion(List.of(1L), "请详细说明检索增强生成在企业知识库场景下的落地方式");

        verify(vectorService).similaritySearch(eq("RAG是"), anyList(), eq(12), eq(0.35));
        verify(vectorService).similaritySearch(eq("什么是检索增强生成技术"), anyList(), eq(10), eq(0.38));
        verify(vectorService).similaritySearch(
                eq("请详细说明检索增强生成在企业知识库场景下的落地方式"), anyList(), eq(8), eq(0.38));
    }

    @Test
    @DisplayName("TC-17 双路融合：同 ID 保留高分，按分数降序")
    void tc17_mergeKeepsHigherScoreAndSortsDescending() throws IOException {
        service = newService(true, true);
        when(aiGatewayService.chat(any())).thenReturn("改写后的问题");
        when(vectorService.similaritySearch(eq("改写后的问题"), anyList(), anyInt(), anyDouble()))
                .thenReturn(List.of(doc("d1", "改写路片段", 0.6), doc("d2", "改写路独有", 0.5)));
        when(vectorService.similaritySearch(eq("什么是RAG"), anyList(), anyInt(), anyDouble()))
                .thenReturn(List.of(doc("d1", "原路片段", 0.9), doc("d3", "原路独有", 0.4)));

        RagQueryExecution execution = service.retrieveOnly(List.of(1L), "什么是RAG", List.of());

        assertThat(execution.retrievedDocs()).hasSize(3);
        assertThat(execution.retrievedDocs())
                .extracting(RagQueryExecution.RetrievedDoc::text, RagQueryExecution.RetrievedDoc::score)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("原路片段", 0.9),
                        org.assertj.core.groups.Tuple.tuple("改写路独有", 0.5),
                        org.assertj.core.groups.Tuple.tuple("原路独有", 0.4));
        verify(ragMetrics).recordRetrievalHits("merged", 3);
    }

    @Test
    @DisplayName("TC-18 双路融合：null 分数排末尾且不抛 NPE，改写路顺序优先")
    void tc18_nullScoresSortedLast() throws IOException {
        service = newService(true, true);
        when(aiGatewayService.chat(any())).thenReturn("改写后的问题");
        when(vectorService.similaritySearch(eq("改写后的问题"), anyList(), anyInt(), anyDouble()))
                .thenReturn(List.of(doc("d1", "有分片段", 0.8), doc("d2", "改写路无分", null)));
        when(vectorService.similaritySearch(eq("什么是RAG"), anyList(), anyInt(), anyDouble()))
                .thenReturn(List.of(doc("d3", "原路无分", null)));

        RagQueryExecution execution = service.retrieveOnly(List.of(1L), "什么是RAG", List.of());

        assertThat(execution.retrievedDocs())
                .extracting(RagQueryExecution.RetrievedDoc::text, RagQueryExecution.RetrievedDoc::score)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("有分片段", 0.8),
                        org.assertj.core.groups.Tuple.tuple("改写路无分", null),
                        org.assertj.core.groups.Tuple.tuple("原路无分", null));
    }

    // ==================== 仅检索链路 ====================

    @Test
    @DisplayName("TC-19 两路检索均为空：进入无命中拒答分支")
    void tc19_bothRetrievalsEmptyRefuses() throws IOException {
        service = newService(true, true);
        when(aiGatewayService.chat(any())).thenReturn("改写后的问题");
        when(vectorService.similaritySearch(anyString(), anyList(), anyInt(), anyDouble()))
                .thenReturn(List.of());

        String answer = service.answerQuestion(List.of(1L), "什么是RAG");

        assertThat(answer).isEqualTo(NO_RESULT_RESPONSE);
        verify(ragMetrics).recordRequest("sync", "reject");
        verify(ragMetrics).recordRefusal("no_hit");
        verify(aiGatewayService, times(1)).chat(any());
    }

    // ==================== 辅助方法 ====================

    @Test
    @DisplayName("TC-20 retrieveOnly：只返回来源片段，不生成答案")
    void tc20_retrieveOnlyReturnsDocsWithoutAnswer() throws IOException {
        service = newService(false, false);
        when(vectorService.similaritySearch(anyString(), anyList(), anyInt(), anyDouble()))
                .thenReturn(List.of(doc("d1", "片段一", 0.9), doc("d2", "片段二", 0.7)));

        RagQueryExecution execution = service.retrieveOnly(List.of(1L), "什么是RAG", List.of());

        assertThat(execution.answer()).isNull();
        assertThat(execution.outcome()).isEqualTo("RETRIEVED");
        assertThat(execution.retrievedDocs()).hasSize(2);
        assertThat(execution.retrievedDocs().get(0).rank()).isEqualTo(1);
        assertThat(execution.retrievedDocs().get(1).rank()).isEqualTo(2);
        assertThat(execution.attemptedQueries()).containsExactly("什么是RAG");
        verify(aiGatewayService, never()).stream(any());
        verify(ragMetrics).recordStageDuration(eq("rewrite"), eq("success"), anyLong());
        verify(ragMetrics).recordStageDuration(eq("retrieve"), eq("success"), anyLong());
    }

    private KnowledgeBaseQueryService newService(boolean rewriteEnabled, boolean mergeOriginalQuery)
            throws IOException {
        KnowledgeBaseQueryProperties properties = new KnowledgeBaseQueryProperties();
        properties.getRewrite().setEnabled(rewriteEnabled);
        // 改写链路用例聚焦改写本身：关闭条件触发与分数门控，避免默认阈值改变检索形状
        properties.getRewrite().setConditionalOnly(false);
        properties.getSearch().setMergeOriginalQuery(mergeOriginalQuery);
        properties.getSearch().setMinTopScore(0);
        properties.getSearch().setMaxScoreGap(0);
        return new KnowledgeBaseQueryService(aiGatewayService, ragMetrics, vectorService, listService,
                countService, properties, new DefaultResourceLoader());
    }

    /**
     * 改写与生成共用 chat：按 logContext 分流返回值。
     */
    private void stubChat(String rewriteResult, String answerResult) {
        when(aiGatewayService.chat(any())).thenAnswer(invocation -> {
            AiChatRequest request = invocation.getArgument(0);
            return REWRITE_CONTEXT.equals(request.logContext()) ? rewriteResult : answerResult;
        });
    }
}
