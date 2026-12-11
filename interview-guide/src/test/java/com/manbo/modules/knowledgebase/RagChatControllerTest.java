package com.manbo.modules.knowledgebase;

import com.manbo.modules.knowledgebase.controller.RagChatController;
import com.manbo.modules.knowledgebase.dto.RagChatDTO.SendMessageRequest;
import com.manbo.modules.knowledgebase.model.RagChatMessage;
import com.manbo.modules.knowledgebase.service.RagChatSessionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.codec.ServerSentEvent;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import tools.jackson.databind.ObjectMapper;

import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("RAG 聊天流式接口")
class RagChatControllerTest {

    @Mock
    private RagChatSessionService sessionService;

    private RagChatController controller;

    @BeforeEach
    void setUp() {
        controller = new RagChatController(sessionService, new ObjectMapper());
    }

    @Test
    @DisplayName("客户端中断时应保存已经生成的部分回答")
    void shouldPersistPartialAnswerWhenClientCancels() {
        when(sessionService.acquireSessionStreamToken(1L)).thenReturn("token-1");
        when(sessionService.prepareStreamMessage(1L, "什么是 RAG"))
                .thenReturn(10L);
        when(sessionService.getStreamAnswer(1L, "什么是 RAG"))
                .thenReturn(Flux.concat(Flux.just("部分回答"), Flux.never()));

        Flux<ServerSentEvent<String>> response = controller.sendMessageStream(
                1L,
                new SendMessageRequest("什么是 RAG"),
                null
        );

        AtomicReference<ServerSentEvent<String>> event = new AtomicReference<>();
        Disposable subscription = response.subscribe(event::set);
        assertThat(event.get().data()).isEqualTo("{\"text\":\"部分回答\"}");
        subscription.dispose();

        verify(sessionService, timeout(2000)).completeStreamMessage(
                10L, "部分回答", RagChatMessage.MessageStatus.CANCELLED);
        verify(sessionService, timeout(2000)).releaseSessionStreamToken(1L, "token-1");
    }

    @Test
    @DisplayName("首个分片前中断时也应结束消息占位")
    void shouldCompletePlaceholderWhenClientCancelsBeforeFirstChunk() {
        when(sessionService.acquireSessionStreamToken(2L)).thenReturn("token-2");
        when(sessionService.prepareStreamMessage(2L, "解释向量检索"))
                .thenReturn(20L);
        when(sessionService.getStreamAnswer(2L, "解释向量检索"))
                .thenReturn(Flux.never());

        Flux<ServerSentEvent<String>> response = controller.sendMessageStream(
                2L,
                new SendMessageRequest("解释向量检索"),
                null
        );

        Disposable subscription = response.subscribe();
        subscription.dispose();

        verify(sessionService, timeout(2000)).completeStreamMessage(
                20L, "【已中断】回答生成已取消", RagChatMessage.MessageStatus.CANCELLED);
        verify(sessionService, timeout(2000)).releaseSessionStreamToken(2L, "token-2");
    }
}
