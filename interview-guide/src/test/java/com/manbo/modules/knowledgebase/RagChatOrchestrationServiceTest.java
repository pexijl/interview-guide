package com.manbo.modules.knowledgebase;

import com.manbo.modules.knowledgebase.dto.RagSourceCitation;
import com.manbo.modules.knowledgebase.model.KnowledgeBase;
import com.manbo.modules.knowledgebase.model.RagChatMessage;
import com.manbo.modules.knowledgebase.service.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.codec.ServerSentEvent;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("RAG 聊天流式编排")
class RagChatOrchestrationServiceTest {

    private final KnowledgeBase knowledgeBase = knowledgeBase(1L);
    @Mock
    private RagChatSessionService sessionService;
    @Mock
    private KnowledgeBaseQueryService queryService;
    @Mock
    private KnowledgeBaseCountService countService;
    private RagChatOrchestrationService orchestrationService;

    @BeforeEach
    void setUp() {
        orchestrationService = new RagChatOrchestrationService(
                sessionService, queryService, countService, JsonMapper.builder().build());
    }

    @Test
    @DisplayName("客户端中断时应保存已经生成的部分回答")
    void shouldPersistPartialAnswerWhenClientCancels() {
        when(sessionService.acquireSessionStreamToken(1L)).thenReturn("token-1");
        when(sessionService.prepareStreamContext(1L, "什么是 RAG"))
                .thenReturn(new RagChatSessionService.PreparedStreamContext(
                        10L, List.of(knowledgeBase), List.of(), null));
        when(queryService.answerQuestionStreamEvents(anyList(), eq("什么是 RAG"), anyList()))
                .thenReturn(Flux.concat(
                        Flux.just(new RagStreamEvent.Delta("部分回答")),
                        Flux.never()));

        Flux<ServerSentEvent<String>> response = orchestrationService.streamMessage(1L, "什么是 RAG");

        AtomicReference<ServerSentEvent<String>> event = new AtomicReference<>();
        Disposable subscription = response.subscribe(event::set);
        assertThat(event.get().event()).isEqualTo("delta");
        assertThat(event.get().data()).isEqualTo("{\"text\":\"部分回答\"}");
        subscription.dispose();

        verify(sessionService, timeout(2000)).completeStreamMessage(
                eq(10L), eq("部分回答"), eq(RagChatMessage.MessageStatus.CANCELLED), anyList());
        verify(sessionService, timeout(2000)).releaseSessionStreamToken(1L, "token-1");
    }

    @Test
    @DisplayName("首个分片前中断时也应结束消息占位")
    void shouldCompletePlaceholderWhenClientCancelsBeforeFirstChunk() {
        when(sessionService.acquireSessionStreamToken(2L)).thenReturn("token-2");
        when(sessionService.prepareStreamContext(2L, "解释向量检索"))
                .thenReturn(new RagChatSessionService.PreparedStreamContext(
                        20L, List.of(knowledgeBase), List.of(), null));
        when(queryService.answerQuestionStreamEvents(anyList(), eq("解释向量检索"), anyList()))
                .thenReturn(Flux.never());

        Disposable subscription = orchestrationService.streamMessage(2L, "解释向量检索").subscribe();
        subscription.dispose();

        verify(sessionService, timeout(2000)).completeStreamMessage(
                eq(20L), eq("【已中断】回答生成已取消"), eq(RagChatMessage.MessageStatus.CANCELLED), anyList());
        verify(sessionService, timeout(2000)).releaseSessionStreamToken(2L, "token-2");
    }

    @Test
    @DisplayName("正常完成时应落库 COMPLETED 与结构化来源，并累计提问次数")
    void shouldPersistCompletedAnswerWithSources() {
        RagSourceCitation citation = new RagSourceCitation(
                "S1", 1L, "手册", "guide.md", 0, 3, 0.82D, "片段原文");
        when(sessionService.acquireSessionStreamToken(3L)).thenReturn("token-3");
        when(sessionService.prepareStreamContext(3L, "Spring AI 是什么"))
                .thenReturn(new RagChatSessionService.PreparedStreamContext(
                        30L, List.of(knowledgeBase), List.of(), "Spring AI 是什么"));
        when(queryService.answerQuestionStreamEvents(anyList(), eq("Spring AI 是什么"), anyList()))
                .thenReturn(Flux.just(
                        new RagStreamEvent.Stage("generating", 1),
                        new RagStreamEvent.Sources(List.of(citation)),
                        new RagStreamEvent.Delta("回答内容"),
                        new RagStreamEvent.Done(false)));

        List<ServerSentEvent<String>> events = orchestrationService
                .streamMessage(3L, "Spring AI 是什么")
                .collectList()
                .block();

        assertThat(events).extracting(ServerSentEvent::event)
                .containsExactly("stage", "sources", "delta", "done");
        verify(sessionService, timeout(2000)).completeStreamMessage(
                eq(30L), eq("回答内容"), eq(RagChatMessage.MessageStatus.COMPLETED), eq(List.of(citation)));
        verify(countService, timeout(2000)).updateQuestionCounts(List.of(1L));
        verify(sessionService, timeout(2000)).releaseSessionStreamToken(3L, "token-3");
    }

    private KnowledgeBase knowledgeBase(Long id) {
        KnowledgeBase kb = new KnowledgeBase();
        kb.setId(id);
        return kb;
    }
}
