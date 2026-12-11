package com.manbo.modules.knowledgebase.service;

import org.springframework.ai.document.Document;

import java.util.List;

/**
 * 可插拔 RAG 精排接口。
 */
public interface RagReranker {

    /**
     * 对候选片段进行精排与截断；未启用或调用失败时应安全降级返回原列表前 fallbackTopK 条。
     */
    List<Document> rerank(String query, List<Document> candidates, int fallbackTopK);
}
