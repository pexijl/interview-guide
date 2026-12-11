package com.manbo.modules.knowledgebase.controller;

import com.manbo.common.annotation.RateLimit;
import com.manbo.common.api.Result;
import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.modules.knowledgebase.dto.RagChatDTO.*;
import com.manbo.modules.knowledgebase.model.RagChatMessage;
import com.manbo.modules.knowledgebase.service.RagChatSessionService;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * RAG 聊天控制器
 */
@Slf4j
@RestController
@RequiredArgsConstructor
@Tag(name = "RAG 问答", description = "基于知识库的智能问答会话")
public class RagChatController {

    private final RagChatSessionService sessionService;
    private final ObjectMapper objectMapper;

    /**
     * 创建新会话
     */
    @PostMapping("/api/rag-chat/sessions")
    public Result<SessionDTO> createSession(@Valid @RequestBody CreateSessionRequest request) {
        return Result.success(sessionService.createSession(request));
    }

    /**
     * 获取会话列表
     */
    @GetMapping("/api/rag-chat/sessions")
    public Result<List<SessionListItemDTO>> listSessions() {
        return Result.success(sessionService.listSessions());
    }

    /**
     * 获取会话详情（包含消息历史）
     * GET /api/rag-chat/sessions/{sessionId}
     */
    @GetMapping("/api/rag-chat/sessions/{sessionId}")
    public Result<SessionDetailDTO> getSessionDetail(@PathVariable Long sessionId) {
        return Result.success(sessionService.getSessionDetail(sessionId));
    }

    /**
     * 更新会话标题
     */
    @PutMapping("/api/rag-chat/sessions/{sessionId}/title")
    public Result<Void> updateSessionTitle(
            @PathVariable Long sessionId,
            @Valid @RequestBody UpdateTitleRequest request) {
        sessionService.updateSessionTitle(sessionId, request.title());
        return Result.success(null);
    }

    /**
     * 切换会话置顶状态
     * PUT /api/rag-chat/sessions/{sessionId}/pin
     */
    @PutMapping("/api/rag-chat/sessions/{sessionId}/pin")
    public Result<Void> togglePin(@PathVariable Long sessionId) {
        sessionService.togglePin(sessionId);
        return Result.success(null);
    }

    /**
     * 更新会话知识库
     */
    @PutMapping("/api/rag-chat/sessions/{sessionId}/knowledge-bases")
    public Result<Void> updateSessionKnowledgeBases(
            @PathVariable Long sessionId,
            @Valid @RequestBody UpdateKnowledgeBasesRequest request) {
        sessionService.updateSessionKnowledgeBases(sessionId, request.knowledgeBaseIds());
        return Result.success(null);
    }

    /**
     * 删除会话
     * DELETE /api/rag-chat/sessions/{sessionId}
     */
    @DeleteMapping("/api/rag-chat/sessions/{sessionId}")
    public Result<Void> deleteSession(@PathVariable Long sessionId) {
        sessionService.deleteSession(sessionId);
        return Result.success(null);
    }

    /**
     * 发送消息（流式SSE）
     * P0 改造：
     * 1. 增加用户/全局限流与单会话互斥锁
     * 2. 响应头追加 X-Accel-Buffering: no 防止 Nginx 缓冲
     * 3. data 改用 JSON {"text":"..."} 无损传输换行与代码块
     * 4. 错误改走显式 event: error，并标记消息状态为 FAILED，不污染历史
     */
    @PostMapping(value = "/api/rag-chat/sessions/{sessionId}/messages/stream",
            produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @RateLimit(dimension = RateLimit.Dimension.USER, count = 15, interval = 1, timeUnit = RateLimit.TimeUnit.MINUTES)
    @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 60, interval = 1, timeUnit = RateLimit.TimeUnit.MINUTES)
    public Flux<ServerSentEvent<String>> sendMessageStream(
            @PathVariable Long sessionId,
            @Valid @RequestBody SendMessageRequest request,
            HttpServletResponse httpResponse) {

        log.info("收到 RAG 聊天流式请求: sessionId={}, questionLength={}, 线程: {} (虚拟线程: {})",
                sessionId, request.question().length(), Thread.currentThread(), Thread.currentThread().isVirtual());

        // 防止反向代理（Nginx）对 SSE 响应进行缓冲
        if (httpResponse != null) {
            httpResponse.setHeader("X-Accel-Buffering", "no");
            httpResponse.setHeader("Cache-Control", "no-cache");
        }

        // 1. 抢占单会话流式互斥令牌（冲突时直接抛 BusinessException，走统一 JSON 响应）
        String streamToken = sessionService.acquireSessionStreamToken(sessionId);

        Long messageId;
        Flux<String> answerFlux;
        try {
            // 2. 准备消息（保存用户消息，创建 STREAMING 占位）
            messageId = sessionService.prepareStreamMessage(sessionId, request.question());
            // 3. 发起流式回答
            answerFlux = sessionService.getStreamAnswer(sessionId, request.question());
        } catch (Throwable t) {
            sessionService.releaseSessionStreamToken(sessionId, streamToken);
            throw t;
        }

        StringBuilder fullContent = new StringBuilder();
        AtomicBoolean finalized = new AtomicBoolean(false);

        return answerFlux
                .doOnNext(fullContent::append)
                .map(chunk -> ServerSentEvent.<String>builder()
                        .data(toDeltaJson(chunk))
                        .build())
                .doOnComplete(() -> {
                    if (finalized.compareAndSet(false, true)) {
                        String content = fullContent.toString();
                        persistAsync(() -> sessionService.completeStreamMessage(
                                messageId, content, RagChatMessage.MessageStatus.COMPLETED));
                        log.info("RAG 聊天流式完成: sessionId={}, messageId={}", sessionId, messageId);
                    }
                })
                .doOnCancel(() -> {
                    if (finalized.compareAndSet(false, true)) {
                        String content = !fullContent.isEmpty()
                                ? fullContent.toString()
                                : "【已中断】回答生成已取消";
                        persistAsync(() -> sessionService.completeStreamMessage(
                                messageId, content, RagChatMessage.MessageStatus.CANCELLED));
                        log.info("RAG 聊天流式取消: sessionId={}, messageId={}", sessionId, messageId);
                    }
                })
                .onErrorResume(e -> {
                    if (finalized.compareAndSet(false, true)) {
                        String partialOrErr = !fullContent.isEmpty()
                                ? fullContent.toString()
                                : resolveUserErrorMessage(e);
                        persistAsync(() -> sessionService.completeStreamMessage(
                                messageId, partialOrErr, RagChatMessage.MessageStatus.FAILED));
                        log.error("RAG 聊天流式错误: sessionId={}, messageId={}", sessionId, messageId, e);
                    }
                    return Flux.just(ServerSentEvent.<String>builder()
                            .event("error")
                            .data(toErrorJson(e))
                            .build());
                })
                .doFinally(signalType -> sessionService.releaseSessionStreamToken(sessionId, streamToken));
    }

    private void persistAsync(Runnable task) {
        Thread.startVirtualThread(() -> {
            try {
                task.run();
            } catch (Exception e) {
                log.error("异步持久化流式消息终态失败", e);
            }
        });
    }

    private String toDeltaJson(String text) {
        try {
            return objectMapper.writeValueAsString(Map.of("text", text));
        } catch (Exception e) {
            return "{\"text\":\"\"}";
        }
    }

    private String toErrorJson(Throwable e) {
        int code = e instanceof BusinessException be ? be.getCode() : ErrorCode.AI_SERVICE_UNAVAILABLE.getCode();
        String message = resolveUserErrorMessage(e);
        try {
            return objectMapper.writeValueAsString(Map.of(
                    "type", "error",
                    "code", code,
                    "message", message
            ));
        } catch (Exception ex) {
            return "{\"type\":\"error\",\"code\":7001,\"message\":\"AI服务暂时不可用，请稍后重试\"}";
        }
    }

    private String resolveUserErrorMessage(Throwable e) {
        if (e instanceof BusinessException be && be.getMessage() != null && !be.getMessage().isBlank()) {
            return be.getMessage();
        }
        return "AI服务暂时不可用，请稍后重试";
    }
}
