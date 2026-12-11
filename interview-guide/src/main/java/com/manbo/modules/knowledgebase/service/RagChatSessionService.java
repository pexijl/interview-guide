package com.manbo.modules.knowledgebase.service;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.infrastructure.redis.RedisService;
import com.manbo.modules.auth.security.ResourceOwnershipGuard;
import com.manbo.modules.knowledgebase.config.KnowledgeBaseQueryProperties;
import com.manbo.modules.knowledgebase.dto.KnowledgeBaseListItemDTO;
import com.manbo.modules.knowledgebase.dto.RagChatDTO.CreateSessionRequest;
import com.manbo.modules.knowledgebase.dto.RagChatDTO.SessionDTO;
import com.manbo.modules.knowledgebase.dto.RagChatDTO.SessionDetailDTO;
import com.manbo.modules.knowledgebase.dto.RagChatDTO.SessionListItemDTO;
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
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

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
    private final KnowledgeBaseQueryService queryService;
    private final RagChatMapper ragChatMapper;
    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final KnowledgeBaseQueryProperties queryProperties;
    private final ResourceOwnershipGuard ownershipGuard;
    private final KnowledgeBaseListService kbListService;
    private final RedisService redisService;

    /**
     * 创建新会话
     */
    @Transactional
    public SessionDTO createSession(CreateSessionRequest request) {
        // 验证知识库存在
        List<KnowledgeBase> knowledgeBases = kbListService.getOwnedKnowledgeBasesOrThrow(request.knowledgeBaseIds());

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
     * 准备流式消息（保存用户消息，创建 AI 消息占位）
     *
     * @return AI 消息的 ID
     */
    @Transactional
    public Long prepareStreamMessage(Long sessionId, String question) {
        RagChatSession session = getOwnedSessionWithKbs(sessionId);

        int nextOrder = messageRepository.findTopBySessionIdOrderByMessageOrderDesc(sessionId)
                .map(last -> last.getMessageOrder() + 1)
                .orElse(0);

        // 保存用户消息
        RagChatMessage userMessage = new RagChatMessage();
        userMessage.setSession(session);
        userMessage.setType(RagChatMessage.MessageType.USER);
        userMessage.setContent(question);
        userMessage.setMessageOrder(nextOrder);
        userMessage.setCompleted(true);
        userMessage.setStatus(RagChatMessage.MessageStatus.COMPLETED);
        messageRepository.save(userMessage);

        // 创建 AI 消息占位（流式生成中）
        RagChatMessage assistantMessage = new RagChatMessage();
        assistantMessage.setSession(session);
        assistantMessage.setType(RagChatMessage.MessageType.ASSISTANT);
        assistantMessage.setContent("");
        assistantMessage.setMessageOrder(nextOrder + 1);
        assistantMessage.setCompleted(false);
        assistantMessage.setStatus(RagChatMessage.MessageStatus.STREAMING);
        assistantMessage = messageRepository.save(assistantMessage);

        // 更新会话消息数量
        session.setMessageCount(nextOrder + 2);
        sessionRepository.save(session);

        log.info("准备流式消息: sessionId={}, messageId={}", sessionId, assistantMessage.getId());

        return assistantMessage.getId();
    }

    /**
     * 兼容旧入口：默认按 COMPLETED 完成消息
     */
    @Transactional
    public void completeStreamMessage(Long messageId, String content) {
        completeStreamMessage(messageId, content, RagChatMessage.MessageStatus.COMPLETED);
    }

    /**
     * 流式响应终态落库（支持 COMPLETED / CANCELLED / FAILED）
     */
    @Transactional
    public void completeStreamMessage(Long messageId, String content, RagChatMessage.MessageStatus status) {
        RagChatMessage message = messageRepository.findById(messageId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "消息不存在"));

        message.setContent(content != null ? content : "");
        message.setStatus(status != null ? status : RagChatMessage.MessageStatus.COMPLETED);
        message.setCompleted(message.getStatus() == RagChatMessage.MessageStatus.COMPLETED);
        messageRepository.save(message);

        log.info("完成流式消息: messageId={}, status={}, contentLength={}",
                messageId, message.getStatus(), message.getContent().length());
    }

    /**
     * 获取流式回答（带多轮上下文）
     */
    public Flux<String> getStreamAnswer(Long sessionId, String question) {
        RagChatSession session = getOwnedSessionWithKbs(sessionId);

        List<Long> kbIds = session.getKnowledgeBaseIds();
        List<Message> history = queryProperties.getHistory().isEnabled()
                ? loadHistoryMessages(sessionId) : List.of();

        log.info("加载历史上下文: sessionId={}, historySize={}", sessionId, history.size());
        return queryService.answerQuestionStream(kbIds, question, history);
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
     * 更新会话的知识库关联
     */
    @Transactional
    public void updateSessionKnowledgeBases(Long sessionId, List<Long> knowledgeBaseIds) {
        RagChatSession session = getOwnedSession(sessionId);

        List<KnowledgeBase> knowledgeBases = kbListService.getOwnedKnowledgeBasesOrThrow(knowledgeBaseIds);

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

    // ========== 私有方法 ==========

    /**
     * 加载会话中最近的历史消息作为多轮上下文。
     * 排除当前轮的 user 消息（prepareStreamMessage 中 completed=true 但尚未回答）。
     */
    private List<Message> loadHistoryMessages(Long sessionId) {
        int limit = queryProperties.getHistory().getMaxMessages() + 1;
        List<RagChatMessage> recent = messageRepository
                .findRecentCompletedBySessionId(sessionId, PageRequest.of(0, limit));

        if (recent.isEmpty()) {
            return List.of();
        }

        // 查询结果按 messageOrder DESC 排列，最后一条（DESC 首条）是当前轮的 user 消息，排除
        List<RagChatMessage> historyMessages = recent.size() <= 1
                ? List.of()
                : recent.subList(1, recent.size());

        // 反转为正序（时间从早到晚）
        return historyMessages.reversed().stream()
                .map(m -> m.getType() == RagChatMessage.MessageType.USER
                        ? (Message) new UserMessage(m.getContent())
                        : (Message) new AssistantMessage(m.getContent()))
                .toList();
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
}
