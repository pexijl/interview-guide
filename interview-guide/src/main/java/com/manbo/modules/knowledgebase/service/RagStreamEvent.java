package com.manbo.modules.knowledgebase.service;

import com.manbo.modules.knowledgebase.dto.RagSourceCitation;

import java.util.List;

/**
 * 结构化 RAG 流式内部事件，对应 SSE event: stage / sources / delta / done / error。
 */
public sealed interface RagStreamEvent {

    record Stage(String stage, Integer hitCount) implements RagStreamEvent {
    }

    record Sources(List<RagSourceCitation> items) implements RagStreamEvent {
    }

    record Delta(String text) implements RagStreamEvent {
    }

    record Done(boolean rejected) implements RagStreamEvent {
    }
}
