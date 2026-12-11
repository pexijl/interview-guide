package com.manbo.modules.knowledgebase.service;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.infrastructure.redis.RedisService;
import com.manbo.modules.auth.security.ResourceOwnershipGuard;
import com.manbo.modules.knowledgebase.config.KnowledgeBaseQueryProperties;
import com.manbo.modules.knowledgebase.dto.KnowledgeBaseListItemDTO;
import com.manbo.modules.knowledgebase.dto.RagChatDTO.*;
import com.manbo.modules.knowledgebase.mapper.KnowledgeBaseMapper;
import com.manbo.modules.knowledgebase.mapper.RagChatMapper;
import com.manbo.modules.knowledgebase.model.KnowledgeBase;
import com.manbo.modules.knowledgebase.model.RagChatMessage;
import com.manbo.modules.knowledgebase.model.RagChatSession;
import com.manbo.modules.knowledgebase.repository.KnowledgeBaseRepository;
import com.manbo.modules.knowledgebase.repository.RagChatMessageRepository;
import com.manbo.modules.knowledgebase.repository.RagChatSessionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.*;

/**
 * RAG 聊天会话服务
 * 提供RAG聊天会话的创建、获取、更新、删除等操作
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RagChatSessionService {

    private static final String SESSION_STREAM_LOCK_PREFIX = "rag:chat:session:stream:";
    private static final Duration SESSION_STREAM_LOCK_TTL = Duration.ofMinutes(5);
    private final RagChatSessionRepository sessionRepository;
    private final RagChatMessageRepository messageRepository;
    private final KnowledgeBaseRepository knowledgeBaseRepository;
    private final RagChatMapper ragChatMapper;
    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final KnowledgeBaseQueryProperties queryProperties;
    private final ResourceOwnershipGuard ownershipGuard;
    private final KnowledgeBaseListService kbListService;
    private final RedisService redisService;
    private final KnowledgeBaseVectorService vectorService;
    private final ObjectMapper objectMapper;

    /**
     * 创建新会话
     */
    @Transactional
    public SessionDTO createSession(CreateSessionRequest request) {
        // 验证知识库存在
        List<KnowledgeBase> knowledgeBases = kbListService.getOwnedKnowledgeBasesOrThrow(request.knowledgeBaseIds());
        // P1-4：创建前校验所选知识库处于同一向量空间
        vectorService.validateAndResolveEmbeddingModelId(knowledgeBases);

        // 创建会话
        RagChatSession session = new RagChatSession();
        session.setUserId(ownershipGuard.currentUserId());
        session.setTitle(request.title() != null && !request.title().isBlank()
                ? request.title()
                : generateTitle(knowledgeBases));
        session.setKnowledgeBases(new HashSet<>(knowledgeBases));

        session = sessionRepository.save(session);

        log.info("创建 RAG 聊天会话: id={}, title={}", session.getId(), session.getTitle());

        return ragChatMapper.toSessionDTO(session);
    }

    /**
     * 获取会话列表
     */
    @Transactional(readOnly = true)
    public List<SessionListItemDTO> listSessions() {
        return sessionRepository.findByUserIdOrderByPinnedAndUpdatedAtDesc(ownershipGuard.currentUserId())
                .stream()
                .map(ragChatMapper::toSessionListItemDTO)
                .toList();
    }

    /**
     * 获取会话详情（包含消息）
     * 分两次查询避免笛卡尔积问题
     */
    public SessionDetailDTO getSessionDetail(Long sessionId) {
        // 先加载会话和知识库
        RagChatSession session = getOwnedSessionWithKbs(sessionId);

        // 再单独加载消息（避免笛卡尔积）
        List<RagChatMessage> messages = messageRepository
                .findBySessionIdOrderByMessageOrderAsc(sessionId);

        // 转换知识库列表
        List<KnowledgeBaseListItemDTO> kbDTOs = knowledgeBaseMapper.toListItemDTOList(
                new java.util.ArrayList<>(session.getKnowledgeBases())
        );

        return ragChatMapper.toSessionDetailDTO(session, messages, kbDTOs);
    }

    /**
     * 申请单会话流式互斥令牌，防止同一会话并发提问导致消息顺序错乱。
     */
    public String acquireSessionStreamToken(Long sessionId) {
        // 先校验会话存在及归属权
        getOwnedSession(sessionId);
        String token = UUID.randomUUID().toString();
        boolean acquired = redisService.tryAcquireToken(
                SESSION_STREAM_LOCK_PREFIX + sessionId, token, SESSION_STREAM_LOCK_TTL);
        if (!acquired) {
            throw new BusinessException(ErrorCode.RATE_LIMIT_EXCEEDED, "当前对话正在生成回答，请等待本轮完成后再提问");
        }
        return token;
    }

    /**
     * 释放单会话流式互斥令牌（跨线程安全）。
     */
    public void releaseSessionStreamToken(Long sessionId, String token) {
        if (token == null || token.isBlank()) {
            return;
        }
        try {
            redisService.releaseToken(SESSION_STREAM_LOCK_PREFIX + sessionId, token);
        } catch (Exception e) {
            log.warn("释放会话流式锁失败: sessionId={}", sessionId, e);
        }
    }

    /**
     * 准备流式上下文：一次性加载会话与知识库、写入 USER/ASSISTANT 占位、加载 Token 预算历史。
     */
    @Transactional
    public PreparedStreamContext prepareStreamContext(Long sessionId, String question) {
        RagChatSession session = getOwnedSessionWithKbs(sessionId);
        List<KnowledgeBase> kbs = new java.util.ArrayList<>(session.getKnowledgeBases());
        if (kbs.isEmpty()) {
            throw new BusinessException(ErrorCode.KNOWLEDGE_BASE_QUERY_FAILED, "当前会话未关联知识库，请先选择知识来源");
        }
        // 前置校验所有知识库处于同一向量空间
        vectorService.validateAndResolveEmbeddingModelId(kbs);

        int nextOrder = messageRepository.findTopBySessionIdOrderByMessageOrderDesc(sessionId)
                .map(last -> last.getMessageOrder() + 1)
                .orElse(0);

        // 先读取历史（此时当前轮尚未入库，无需 subList(1) 脆弱截断）
        List<Message> history = queryProperties.getHistory().isEnabled()
                ? loadHistoryWithTokenBudget(sessionId, 1800)
                : List.of();

        // 首轮提问且当前为默认标题时，自动以首问前 24 字命名
        String updatedTitle = null;
        if (nextOrder == 0 && isDefaultTitle(session.getTitle(), kbs)) {
            updatedTitle = buildTitleFromQuestion(question);
            session.setTitle(updatedTitle);
        }

        RagChatMessage userMessage = new RagChatMessage();
        userMessage.setSession(session);
        userMessage.setType(RagChatMessage.MessageType.USER);
        userMessage.setContent(question);
        userMessage.setMessageOrder(nextOrder);
        userMessage.setCompleted(true);
        userMessage.setStatus(RagChatMessage.MessageStatus.COMPLETED);
        messageRepository.save(userMessage);

        RagChatMessage assistantMessage = new RagChatMessage();
        assistantMessage.setSession(session);
        assistantMessage.setType(RagChatMessage.MessageType.ASSISTANT);
        assistantMessage.setContent("");
        assistantMessage.setMessageOrder(nextOrder + 1);
        assistantMessage.setCompleted(false);
        assistantMessage.setStatus(RagChatMessage.MessageStatus.STREAMING);
        assistantMessage = messageRepository.save(assistantMessage);

        session.setMessageCount(nextOrder + 2);
        sessionRepository.save(session);

        log.info("准备流式上下文: sessionId={}, messageId={}", sessionId, assistantMessage.getId());

        return new PreparedStreamContext(assistantMessage.getId(), kbs, history, updatedTitle);
    }

    /**
     * 流式响应终态落库（支持 COMPLETED / CANCELLED / FAILED），并持久化结构化引用来源。
     */
    @Transactional
    public void completeStreamMessage(
            Long messageId,
            String content,
            RagChatMessage.MessageStatus status,
            List<com.manbo.modules.knowledgebase.dto.RagSourceCitation> sources) {
        RagChatMessage message = messageRepository.findById(messageId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "消息不存在"));

        message.setContent(content != null ? content : "");
        message.setStatus(status != null ? status : RagChatMessage.MessageStatus.COMPLETED);
        message.setCompleted(message.getStatus() == RagChatMessage.MessageStatus.COMPLETED);
        if (sources != null && !sources.isEmpty()) {
            try {
                message.setSourcesJson(objectMapper.writeValueAsString(sources));
            } catch (Exception e) {
                log.warn("序列化引用来源失败: messageId={}", messageId, e);
            }
        }
        messageRepository.save(message);

        log.info("完成流式消息: messageId={}, status={}, contentLength={}",
                messageId, message.getStatus(), message.getContent().length());
    }

    /**
     * 更新会话标题
     */
    @Transactional
    public void updateSessionTitle(Long sessionId, String title) {
        RagChatSession session = getOwnedSession(sessionId);

        session.setTitle(title);
        sessionRepository.save(session);

        log.info("更新会话标题: sessionId={}, title={}", sessionId, title);
    }

    /**
     * 切换会话置顶状态
     */
    @Transactional
    public void togglePin(Long sessionId) {
        RagChatSession session = getOwnedSession(sessionId);

        // 处理 null 值（兼容旧数据）
        boolean currentPinned = session.getIsPinned() != null && session.getIsPinned();
        session.setIsPinned(!currentPinned);
        sessionRepository.save(session);

        log.info("切换会话置顶状态: sessionId={}, isPinned={}", sessionId, session.getIsPinned());
    }

    /**
     * 两段式分页查询会话列表：先按 DB 级分页取 ID，再批量抓取关联知识库，避开 JOIN FETCH 内存分页。
     */
    @Transactional(readOnly = true)
    public PagedSessionsDTO listSessionsPaged(RagChatSession.SessionStatus status, int page, int size) {
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), 100);
        RagChatSession.SessionStatus effectiveStatus = status != null ? status : RagChatSession.SessionStatus.ACTIVE;

        var idPage = sessionRepository.findIdsByUserIdAndStatus(
                ownershipGuard.currentUserId(), effectiveStatus, PageRequest.of(safePage, safeSize));
        List<Long> ids = idPage.getContent();
        if (ids.isEmpty()) {
            return new PagedSessionsDTO(List.of(), safePage, safeSize, idPage.getTotalElements(), false);
        }

        // 按 idPage 的原始顺序重排，保证置顶与时间排序不变
        Map<Long, RagChatSession> byId = new HashMap<>();
        for (RagChatSession s : sessionRepository.findAllByIdInWithKnowledgeBases(ids)) {
            byId.put(s.getId(), s);
        }
        List<SessionListItemDTO> items = ids.stream()
                .map(byId::get)
                .filter(Objects::nonNull)
                .map(ragChatMapper::toSessionListItemDTO)
                .toList();

        return new PagedSessionsDTO(items, safePage, safeSize, idPage.getTotalElements(), idPage.hasNext());
    }

    /**
     * 游标向前分页加载会话消息：首次 beforeOrder 传 null 取最新一页，结果已反转为正序。
     */
    @Transactional(readOnly = true)
    public SessionMessagesPageDTO listSessionMessagesPage(Long sessionId, Integer beforeOrder, int size) {
        getOwnedSession(sessionId);
        int safeSize = Math.min(Math.max(size, 1), 100);
        // 多查 1 条判断 hasMore
        List<RagChatMessage> desc = messageRepository.findPageBeforeOrder(
                sessionId, beforeOrder, PageRequest.of(0, safeSize + 1));
        boolean hasMore = desc.size() > safeSize;
        List<RagChatMessage> pageAsc = (hasMore ? desc.subList(0, safeSize) : desc).reversed();
        Integer nextCursor = pageAsc.isEmpty() ? null : pageAsc.getFirst().getMessageOrder();
        return new SessionMessagesPageDTO(ragChatMapper.toMessageDTOList(pageAsc), hasMore, nextCursor);
    }

    /**
     * 切换会话归档状态（ACTIVE <-> ARCHIVED）。
     */
    @Transactional
    public void toggleArchive(Long sessionId) {
        RagChatSession session = getOwnedSession(sessionId);
        session.setStatus(session.getStatus() == RagChatSession.SessionStatus.ARCHIVED
                ? RagChatSession.SessionStatus.ACTIVE
                : RagChatSession.SessionStatus.ARCHIVED);
        sessionRepository.save(session);
        log.info("切换会话归档状态: sessionId={}, status={}", sessionId, session.getStatus());
    }

    /**
     * 更新会话的知识库关联
     */
    @Transactional
    public void updateSessionKnowledgeBases(Long sessionId, List<Long> knowledgeBaseIds) {
        RagChatSession session = getOwnedSession(sessionId);

        List<KnowledgeBase> knowledgeBases = kbListService.getOwnedKnowledgeBasesOrThrow(knowledgeBaseIds);
        // P1-4：更新前校验所选知识库处于同一向量空间
        vectorService.validateAndResolveEmbeddingModelId(knowledgeBases);

        session.setKnowledgeBases(new HashSet<>(knowledgeBases));
        sessionRepository.save(session);

        log.info("更新会话知识库: sessionId={}, kbIds={}", sessionId, knowledgeBaseIds);
    }

    /**
     * 删除会话
     */
    @Transactional
    public void deleteSession(Long sessionId) {
        RagChatSession session = getOwnedSession(sessionId);
        sessionRepository.delete(session);

        log.info("删除会话: sessionId={}", sessionId);
    }

    /**
     * 加载会话中最近的历史消息作为多轮上下文，按 Token 预算从近到远累加。
     */
    private List<Message> loadHistoryWithTokenBudget(Long sessionId, int maxTokensBudget) {
        int maxCount = queryProperties.getHistory().getMaxMessages();
        List<RagChatMessage> recentDesc = messageRepository.findRecentBySessionIdAndStatus(
                sessionId, RagChatMessage.MessageStatus.COMPLETED, PageRequest.of(0, maxCount));
        if (recentDesc.isEmpty()) {
            return List.of();
        }
        List<Message> selectedDesc = new java.util.ArrayList<>();
        int usedTokens = 0;
        for (RagChatMessage m : recentDesc) {
            String cleaned = stripLegacyFooter(m.getContent());
            if (cleaned.isBlank()) {
                continue;
            }
            // 中英混合粗估：中文约 1 字 ≈ 1 token，ASCII 约 4 字符 ≈ 1 token
            int estTokens = estimateTokens(cleaned);
            if (!selectedDesc.isEmpty() && usedTokens + estTokens > maxTokensBudget) {
                break;
            }
            usedTokens += estTokens;
            selectedDesc.add(m.getType() == RagChatMessage.MessageType.USER
                    ? new UserMessage(cleaned)
                    : new AssistantMessage(cleaned));
        }
        return selectedDesc.reversed();
    }

    // ========== 私有方法 ==========

    private String stripLegacyFooter(String content) {
        if (content == null) return "";
        int footerIdx = content.indexOf("\n\n---\n\n参考片段（本次检索提供）");
        return (footerIdx >= 0 ? content.substring(0, footerIdx) : content).trim();
    }

    private int estimateTokens(String text) {
        int cjk = 0;
        int other = 0;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch >= 0x4E00 && ch <= 0x9FFF) cjk++;
            else other++;
        }
        return cjk + (other + 3) / 4;
    }

    private boolean isDefaultTitle(String title, List<KnowledgeBase> kbs) {
        if (title == null || title.isBlank() || "新对话".equals(title)) {
            return true;
        }
        if (kbs.size() == 1 && title.equals(kbs.getFirst().getName())) {
            return true;
        }
        return title.equals(kbs.size() + " 个知识库对话");
    }

    private String buildTitleFromQuestion(String question) {
        String compact = question == null ? "" : question.replaceAll("[\\r\\n]+", " ").trim();
        if (compact.isEmpty()) return "新对话";
        return compact.length() > 24 ? compact.substring(0, 24) + "…" : compact;
    }

    private String generateTitle(List<KnowledgeBase> knowledgeBases) {
        if (knowledgeBases.isEmpty()) {
            return "新对话";
        }
        if (knowledgeBases.size() == 1) {
            return knowledgeBases.getFirst().getName();
        }
        return knowledgeBases.size() + " 个知识库对话";
    }

    private RagChatSession getOwnedSessionWithKbs(Long sessionId) {
        RagChatSession session = sessionRepository.findByIdWithKnowledgeBases(sessionId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "会话不存在"));
        ownershipGuard.assertOwnerOrAdmin(session.getUserId(), "RAG对话会话");
        return session;
    }

    private RagChatSession getOwnedSession(Long sessionId) {
        RagChatSession session = sessionRepository.findById(sessionId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "会话不存在"));
        ownershipGuard.assertOwnerOrAdmin(session.getUserId(), "RAG对话会话");
        return session;
    }

    /**
     * P1-6 一次性上下文准备结果：AI 占位消息 ID、已校验的知识库实体、Token 预算历史与自动标题。
     */
    public record PreparedStreamContext(
            Long messageId,
            List<KnowledgeBase> knowledgeBases,
            List<Message> history,
            String updatedTitle
    ) {
    }
}
