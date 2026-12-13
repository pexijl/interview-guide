package com.manbo.modules.knowledgebase.dto;

/**
 * 结构化 RAG 引用来源（用于 SSE sources 事件与消息持久化）。
 */
public record RagSourceCitation(
        String ref,           // 如 "S1"
        Long knowledgeBaseId,
        String knowledgeBaseName,
        String filename,
        Integer chunkIndex,
        Integer totalChunks,
        Double score,
        String excerpt        // 片段原文摘录（供前端点击展开核验）
) {
}
