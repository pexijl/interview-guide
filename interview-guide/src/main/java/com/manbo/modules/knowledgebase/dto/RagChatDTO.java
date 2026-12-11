package com.manbo.modules.knowledgebase.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;

import java.time.LocalDateTime;
import java.util.List;

/**
 * RAG聊天相关DTO
 */
public class RagChatDTO {

    // ========== 请求 DTO ==========

    /**
     * 创建会话请求
     */
    public record CreateSessionRequest(
            @NotEmpty(message = "至少选择一个知识库")
            List<Long> knowledgeBaseIds,

            String title  // 可选，为空则自动生成
    ) {
    }

    /**
     * 发送消息请求
     */
    public record SendMessageRequest(
            @NotBlank(message = "问题不能为空")
            String question
    ) {
    }

    /**
     * 更新标题请求
     */
    public record UpdateTitleRequest(
            @NotBlank(message = "标题不能为空")
            String title
    ) {
    }

    /**
     * 更新知识库请求
     */
    public record UpdateKnowledgeBasesRequest(
            @NotEmpty(message = "至少选择一个知识库")
            List<Long> knowledgeBaseIds
    ) {
    }

    // ========== 响应 DTO ==========

    /**
     * 会话基础信息
     */
    public record SessionDTO(
            Long id,
            String title,
            List<Long> knowledgeBaseIds,
            LocalDateTime createdAt
    ) {
    }

    /**
     * 会话列表项
     */
    public record SessionListItemDTO(
            Long id,
            String title,
            Integer messageCount,
            List<String> knowledgeBaseNames,
            LocalDateTime updatedAt,
            Boolean isPinned,
            String status
    ) {
    }

    /**
     * 会话详情（含消息）
     */
    public record SessionDetailDTO(
            Long id,
            String title,
            List<KnowledgeBaseListItemDTO> knowledgeBases,
            List<MessageDTO> messages,
            LocalDateTime createdAt,
            LocalDateTime updatedAt
    ) {
    }

    /**
     * 消息 DTO
     */
    public record MessageDTO(
            Long id,
            String type,  // "user" | "assistant"
            String content,
            String status, // "COMPLETED" | "CANCELLED" | "FAILED" | "STREAMING"
            List<RagSourceCitation> sources,
            LocalDateTime createdAt,
            Integer messageOrder  // 前端向上翻页游标
    ) {
    }

    /**
     * 分页会话列表响应
     */
    public record PagedSessionsDTO(
            List<SessionListItemDTO> items,
            int page,
            int size,
            long total,
            boolean hasMore
    ) {
    }

    /**
     * 会话消息游标分页响应
     */
    public record SessionMessagesPageDTO(
            List<MessageDTO> messages,
            boolean hasMore,
            Integer nextBeforeOrder
    ) {
    }
}
