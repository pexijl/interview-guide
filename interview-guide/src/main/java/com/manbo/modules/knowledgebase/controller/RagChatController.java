package com.manbo.modules.knowledgebase.controller;

import com.manbo.common.annotation.RateLimit;
import com.manbo.common.api.Result;
import com.manbo.modules.knowledgebase.dto.RagChatDTO.*;
import com.manbo.modules.knowledgebase.model.RagChatSession;
import com.manbo.modules.knowledgebase.service.RagChatOrchestrationService;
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

import java.util.List;

/**
 * RAG 聊天控制器
 */
@Slf4j
@RestController
@RequiredArgsConstructor
@Tag(name = "RAG 问答", description = "基于知识库的智能问答会话")
public class RagChatController {

    private final RagChatSessionService sessionService;
    private final RagChatOrchestrationService orchestrationService;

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
     * 分页获取会话列表（按 status 过滤，默认 ACTIVE）
     */
    @GetMapping("/api/rag-chat/sessions/paged")
    public Result<PagedSessionsDTO> listSessionsPaged(
            @RequestParam(defaultValue = "ACTIVE") RagChatSession.SessionStatus status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "30") int size) {
        return Result.success(sessionService.listSessionsPaged(status, page, size));
    }

    /**
     * 游标分页获取会话消息（首次 beforeOrder 传 null）
     */
    @GetMapping("/api/rag-chat/sessions/{sessionId}/messages")
    public Result<SessionMessagesPageDTO> listSessionMessages(
            @PathVariable Long sessionId,
            @RequestParam(required = false) Integer beforeOrder,
            @RequestParam(defaultValue = "30") int size) {
        return Result.success(sessionService.listSessionMessagesPage(sessionId, beforeOrder, size));
    }

    /**
     * 切换会话归档状态（ACTIVE <-> ARCHIVED）
     */
    @PutMapping("/api/rag-chat/sessions/{sessionId}/archive")
    public Result<Void> toggleArchive(@PathVariable Long sessionId) {
        sessionService.toggleArchive(sessionId);
        return Result.success(null);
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
     * P1 改造：编排下沉到 {@link RagChatOrchestrationService}，Controller 仅负责限流与响应头。
     */
    @PostMapping(value = "/api/rag-chat/sessions/{sessionId}/messages/stream",
            produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @RateLimit(dimension = RateLimit.Dimension.USER, count = 15, interval = 1, timeUnit = RateLimit.TimeUnit.MINUTES)
    @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 60, interval = 1, timeUnit = RateLimit.TimeUnit.MINUTES)
    public Flux<ServerSentEvent<String>> sendMessageStream(
            @PathVariable Long sessionId,
            @Valid @RequestBody SendMessageRequest request,
            HttpServletResponse httpResponse) {
        // 防止反向代理（Nginx）对 SSE 响应进行缓冲
        if (httpResponse != null) {
            httpResponse.setHeader("X-Accel-Buffering", "no");
            httpResponse.setHeader("Cache-Control", "no-cache");
        }
        return orchestrationService.streamMessage(sessionId, request.question());
    }
}
