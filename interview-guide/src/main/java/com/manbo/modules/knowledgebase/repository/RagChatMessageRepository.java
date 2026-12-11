package com.manbo.modules.knowledgebase.repository;

import com.manbo.modules.knowledgebase.model.RagChatMessage;
import com.manbo.modules.knowledgebase.model.RagChatMessage.MessageType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/**
 * RAG聊天消息Repository
 */
@Repository
public interface RagChatMessageRepository extends JpaRepository<RagChatMessage, Long> {

    /**
     * 获取会话的所有消息（按顺序）
     */
    List<RagChatMessage> findBySessionIdOrderByMessageOrderAsc(Long sessionId);

    /**
     * 游标向前分页加载消息（首次 beforeOrder 传 null 取最新一页，后续传当前最早一条的 messageOrder）。
     * 结果按 messageOrder 倒序返回，调用方负责反转为正序。
     */
    @Query("""
            SELECT m FROM RagChatMessage m
            WHERE m.session.id = :sessionId
              AND (:beforeOrder IS NULL OR m.messageOrder < :beforeOrder)
            ORDER BY m.messageOrder DESC
            """)
    List<RagChatMessage> findPageBeforeOrder(
            @Param("sessionId") Long sessionId,
            @Param("beforeOrder") Integer beforeOrder,
            Pageable pageable);

    /**
     * 获取会话的最后一条消息
     */
    Optional<RagChatMessage> findTopBySessionIdOrderByMessageOrderDesc(Long sessionId);

    /**
     * 获取会话中最近 N 条指定状态的已完成消息（按 messageOrder 倒序取，结果需要反转为正序）
     */
    @Query("SELECT m FROM RagChatMessage m WHERE m.session.id = :sessionId AND m.completed = true AND m.status = :status ORDER BY m.messageOrder DESC")
    List<RagChatMessage> findRecentBySessionIdAndStatus(
            @Param("sessionId") Long sessionId,
            @Param("status") RagChatMessage.MessageStatus status,
            Pageable pageable);

    /**
     * 兼容旧调用入口：默认仅加载 status = COMPLETED 的正常历史消息
     */
    default List<RagChatMessage> findRecentCompletedBySessionId(Long sessionId, Pageable pageable) {
        return findRecentBySessionIdAndStatus(sessionId, RagChatMessage.MessageStatus.COMPLETED, pageable);
    }

    Integer countBySessionId(@Param("sessionId") Long sessionId);

    /**
     * 查找未完成的消息（流式响应中断时清理用）
     */
    List<RagChatMessage> findBySessionIdAndCompletedFalse(Long sessionId);

    /**
     * 删除会话的所有消息
     */
    void deleteBySessionId(Long sessionId);

    /**
     * 统计所有用户消息数（即总提问次数）
     */
    long countByType(MessageType type);

    long countBySession_UserIdAndType(Long userId, MessageType type);
}
