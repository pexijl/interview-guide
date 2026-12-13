import {request} from './request';
import {streamSse} from './stream';
import type {KnowledgeBaseItem} from './knowledgebase';

export type {KnowledgeBaseItem};

// ========== 类型定义 ==========

export interface RagChatSession {
    id: number;
    title: string;
    knowledgeBaseIds: number[];
    createdAt: string;
}

export interface RagChatSessionListItem {
    id: number;
    title: string;
    messageCount: number;
    knowledgeBaseNames: string[];
    updatedAt: string;
    isPinned: boolean;
}

export interface RagSourceCitation {
    ref: string;
    knowledgeBaseId?: number | null;
    knowledgeBaseName: string;
    filename?: string;
    chunkIndex?: number | null;
    totalChunks?: number | null;
    score?: number | null;
    excerpt: string;
}

export type RagStreamStage = 'rewriting' | 'retrieving' | 'generating';

export interface RagStreamHandlers {
    onStage?: (stage: RagStreamStage, hitCount?: number) => void;
    onSources?: (sources: RagSourceCitation[]) => void;
    onDelta: (chunk: string) => void;
    onDone?: (meta: { messageId?: number; rejected?: boolean; sessionTitle?: string }) => void;
    onComplete: () => void;
    onError: (error: Error) => void;
    signal?: AbortSignal;
}

export interface RagChatMessage {
    id: number;
    type: 'user' | 'assistant';
    content: string;
    status?: 'STREAMING' | 'COMPLETED' | 'CANCELLED' | 'FAILED';
    sources?: RagSourceCitation[];
    createdAt: string;
}

export interface RagChatSessionDetail {
    id: number;
    title: string;
    knowledgeBases: KnowledgeBaseItem[];
    messages: RagChatMessage[];
    createdAt: string;
    updatedAt: string;
}

// ========== API 函数 ==========

export const ragChatApi = {
    /**
     * 创建新会话
     */
    async createSession(knowledgeBaseIds: number[], title?: string): Promise<RagChatSession> {
        return request.post<RagChatSession>('/api/rag-chat/sessions', {
            knowledgeBaseIds,
            title,
        });
    },

    /**
     * 获取会话列表
     */
    async listSessions(): Promise<RagChatSessionListItem[]> {
        return request.get<RagChatSessionListItem[]>('/api/rag-chat/sessions');
    },

    /**
     * 获取会话详情
     */
    async getSessionDetail(sessionId: number): Promise<RagChatSessionDetail> {
        return request.get<RagChatSessionDetail>(`/api/rag-chat/sessions/${sessionId}`);
    },

    /**
     * 更新会话标题
     */
    async updateSessionTitle(sessionId: number, title: string): Promise<void> {
        return request.put(`/api/rag-chat/sessions/${sessionId}/title`, {title});
    },

    /**
     * 更新会话知识库
     */
    async updateKnowledgeBases(sessionId: number, knowledgeBaseIds: number[]): Promise<void> {
        return request.put(`/api/rag-chat/sessions/${sessionId}/knowledge-bases`, {
            knowledgeBaseIds,
        });
    },

    /**
     * 切换会话置顶状态
     */
    async togglePin(sessionId: number): Promise<void> {
        return request.put(`/api/rag-chat/sessions/${sessionId}/pin`);
    },

    /**
     * 删除会话
     */
    async deleteSession(sessionId: number): Promise<void> {
        return request.delete(`/api/rag-chat/sessions/${sessionId}`);
    },

    /**
     * 发送消息（流式SSE，支持结构化具名事件）
     */
    async sendMessageStream(sessionId: number, question: string, handlers: RagStreamHandlers): Promise<void> {
        return streamSse({
            url: `/api/rag-chat/sessions/${sessionId}/messages/stream`,
            init: {
                method: 'POST',
                headers: {'Content-Type': 'application/json'},
                body: JSON.stringify({question}),
                signal: handlers.signal,
            },
            onEvent: (eventName, raw) => {
                try {
                    const data = JSON.parse(raw);
                    if (eventName === 'stage' && data.stage) {
                        handlers.onStage?.(data.stage as RagStreamStage, data.hitCount);
                    } else if (eventName === 'sources' && Array.isArray(data.items)) {
                        handlers.onSources?.(data.items as RagSourceCitation[]);
                    } else if (eventName === 'delta' && typeof data.text === 'string') {
                        handlers.onDelta(data.text);
                    } else if (eventName === 'done') {
                        handlers.onDone?.(data);
                    }
                } catch {
                    if (eventName === 'delta') handlers.onDelta(raw);
                }
            },
            onMessage: (raw) => handlers.onDelta(raw),
            onComplete: handlers.onComplete,
            onError: handlers.onError,
            parseMode: 'event',
            trimDataPrefixSpace: true,
            unescapeEscapedNewlines: false,
            dataJoiner: '\n',
        });
    },
};
