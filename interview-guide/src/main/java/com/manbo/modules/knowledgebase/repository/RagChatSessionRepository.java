package com.manbo.modules.knowledgebase.repository;

import com.manbo.modules.knowledgebase.model.RagChatSession;
import com.manbo.modules.knowledgebase.model.RagChatSession.SessionStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/**
 * RAG聊天会话Repository
 */
@Repository
public interface RagChatSessionRepository extends JpaRepository<RagChatSession, Long> {

    /**
     * 按更新时间倒序获取所有活跃会话
     */
    List<RagChatSession> findByStatusOrderByUpdatedAtDesc(SessionStatus status);

    /**
     * 获取所有会话（按更新时间倒序）
     */
    List<RagChatSession> findAllByOrderByUpdatedAtDesc();

    /**
     * 获取所有会话（按置顶状态和更新时间排序：置顶的在前，然后按更新时间倒序）
     */
    @Query("SELECT s FROM RagChatSession s ORDER BY s.isPinned DESC, s.updatedAt DESC")
    List<RagChatSession> findAllOrderByPinnedAndUpdatedAtDesc();

    /**
     * 根据知识库ID查找相关会话
     */
    @Query("SELECT DISTINCT s FROM RagChatSession s JOIN s.knowledgeBases kb WHERE kb.id IN :kbIds ORDER BY s.updatedAt DESC")
    List<RagChatSession> findByKnowledgeBaseIds(@Param("kbIds") List<Long> knowledgeBaseIds);

    /**
     * 获取会话详情（带消息列表和知识库）
     * 注意：使用 DISTINCT 避免笛卡尔积导致的重复数据
     */
    @Query("SELECT DISTINCT s FROM RagChatSession s LEFT JOIN FETCH s.knowledgeBases WHERE s.id = :id")
    Optional<RagChatSession> findByIdWithMessagesAndKnowledgeBases(@Param("id") Long id);

    /**
     * 获取会话（带知识库，不带消息）
     */
    @Query("SELECT s FROM RagChatSession s LEFT JOIN FETCH s.knowledgeBases WHERE s.id = :id")
    Optional<RagChatSession> findByIdWithKnowledgeBases(@Param("id") Long id);

    @Query("SELECT DISTINCT s FROM RagChatSession s LEFT JOIN FETCH s.knowledgeBases WHERE s.userId = :userId ORDER BY s.isPinned DESC, s.updatedAt DESC")
    List<RagChatSession> findByUserIdOrderByPinnedAndUpdatedAtDesc(@Param("userId") Long userId);

    /**
     * 第一段：数据库级分页查会话 ID（按置顶 + 更新时间倒序），避免 JOIN FETCH 内存分页告警。
     */
    @Query("SELECT s.id FROM RagChatSession s WHERE s.userId = :userId AND s.status = :status ORDER BY s.isPinned DESC, s.updatedAt DESC")
    Page<Long> findIdsByUserIdAndStatus(
            @Param("userId") Long userId,
            @Param("status") SessionStatus status,
            Pageable pageable);

    /**
     * 第二段：按 ID 列表批量抓取关联知识库（无 N+1）。
     */
    @Query("SELECT DISTINCT s FROM RagChatSession s LEFT JOIN FETCH s.knowledgeBases WHERE s.id IN :ids")
    List<RagChatSession> findAllByIdInWithKnowledgeBases(@Param("ids") List<Long> ids);
}
