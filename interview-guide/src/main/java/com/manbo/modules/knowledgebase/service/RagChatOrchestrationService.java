package com.manbo.modules.knowledgebase.service;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.modules.knowledgebase.dto.RagSourceCitation;
import com.manbo.modules.knowledgebase.model.KnowledgeBase;
import com.manbo.modules.knowledgebase.model.RagChatMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * RAG 多轮问答流式编排服务（P1-1 / P1-6）：
 * 将锁控制、单次上下文加载、结构化 SSE 包装、异步幂等落库与后置计数从 Controller 收口至服务层。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RagChatOrchestrationService {

    private final RagChatSessionService sessionService;
    private final KnowledgeBaseQueryService queryService;
    private final KnowledgeBaseCountService countService;
    private final ObjectMapper objectMapper;

    public Flux<ServerSentEvent<String>> streamMessage(Long sessionId, String question) {
        String streamToken = sessionService.acquireSessionStreamToken(sessionId);

        RagChatSessionService.PreparedStreamContext ctx;
        try {
            ctx = sessionService.prepareStreamContext(sessionId, question);
        } catch (Throwable t) {
            sessionService.releaseSessionStreamToken(sessionId, streamToken);
            throw t;
        }

        Long messageId = ctx.messageId();
        List<Long> kbIds = ctx.knowledgeBases().stream().map(KnowledgeBase::getId).toList();
        StringBuilder fullContent = new StringBuilder();
        AtomicReference<List<RagSourceCitation>> citationsRef = new AtomicReference<>(List.of());
        AtomicBoolean rejectedRef = new AtomicBoolean(false);
        AtomicBoolean finalized = new AtomicBoolean(false);

        return queryService.answerQuestionStreamEvents(ctx.knowledgeBases(), question, ctx.history())
                .map(event -> switch (event) {
                    case RagStreamEvent.Stage s -> ServerSentEvent.<String>builder()
                            .event("stage")
                            .data(toJson(buildStagePayload(s)))
                            .build();
                    case RagStreamEvent.Sources src -> {
                        citationsRef.set(src.items());
                        yield ServerSentEvent.<String>builder()
                                .event("sources")
                                .data(toJson(Map.of("items", src.items())))
                                .build();
                    }
                    case RagStreamEvent.Delta d -> {
                        fullContent.append(d.text());
                        yield ServerSentEvent.<String>builder()
                                .event("delta")
                                .data(toJson(Map.of("text", d.text())))
                                .build();
                    }
                    case RagStreamEvent.Done done -> {
                        rejectedRef.set(done.rejected());
                        Map<String, Object> payload = new LinkedHashMap<>();
                        payload.put("messageId", messageId);
                        payload.put("rejected", done.rejected());
                        if (ctx.updatedTitle() != null) {
                            payload.put("sessionTitle", ctx.updatedTitle());
                        }
                        yield ServerSentEvent.<String>builder()
                                .event("done")
                                .data(toJson(payload))
                                .build();
                    }
                })
                .doOnComplete(() -> {
                    if (finalized.compareAndSet(false, true)) {
                        String content = fullContent.toString();
                        List<RagSourceCitation> finalSources = rejectedRef.get() ? List.of() : citationsRef.get();
                        boolean countHit = !rejectedRef.get();
                        runAsync(() -> {
                            sessionService.completeStreamMessage(
                                    messageId, content, RagChatMessage.MessageStatus.COMPLETED, finalSources);
                            if (countHit) {
                                countService.updateQuestionCounts(kbIds);
                            }
                        });
                    }
                })
                .doOnCancel(() -> {
                    if (finalized.compareAndSet(false, true)) {
                        String content = !fullContent.isEmpty() ? fullContent.toString() : "【已中断】回答生成已取消";
                        List<RagSourceCitation> partialSources = citationsRef.get();
                        runAsync(() -> sessionService.completeStreamMessage(
                                messageId, content, RagChatMessage.MessageStatus.CANCELLED, partialSources));
                    }
                })
                .onErrorResume(e -> {
                    if (finalized.compareAndSet(false, true)) {
                        String content = !fullContent.isEmpty() ? fullContent.toString() : resolveErrorMessage(e);
                        runAsync(() -> sessionService.completeStreamMessage(
                                messageId, content, RagChatMessage.MessageStatus.FAILED, List.of()));
                    }
                    return Flux.just(ServerSentEvent.<String>builder()
                            .event("error")
                            .data(toErrorJson(e))
                            .build());
                })
                .doFinally(sig -> sessionService.releaseSessionStreamToken(sessionId, streamToken));
    }

    private Map<String, Object> buildStagePayload(RagStreamEvent.Stage s) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("stage", s.stage());
        if (s.hitCount() != null) {
            map.put("hitCount", s.hitCount());
        }
        return map;
    }

    private void runAsync(Runnable task) {
        Thread.startVirtualThread(() -> {
            try {
                task.run();
            } catch (Exception e) {
                log.error("流式后置异步任务失败", e);
            }
        });
    }

    private String toJson(Object payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (Exception e) {
            return "{}";
        }
    }

    private String toErrorJson(Throwable e) {
        int code = e instanceof BusinessException be ? be.getCode() : ErrorCode.AI_SERVICE_UNAVAILABLE.getCode();
        return toJson(Map.of("type", "error", "code", code, "message", resolveErrorMessage(e)));
    }

    private String resolveErrorMessage(Throwable e) {
        if (e instanceof BusinessException be && be.getMessage() != null && !be.getMessage().isBlank()) {
            return be.getMessage();
        }
        return "AI服务暂时不可用，请稍后重试";
    }
}
