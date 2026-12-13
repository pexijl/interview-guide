import assert from 'node:assert/strict';
import test from 'node:test';
import type {KnowledgeBaseItem, KnowledgeBaseStats} from '../api/knowledgebase.ts';
import {
    computeKnowledgeBaseSummary,
    filterAndSortKnowledgeBases,
    formatBytes,
    getFileFormatInfo,
    UNCATEGORIZED_VALUE,
} from './knowledgeBaseLibrary.ts';

function makeKb(overrides: Partial<KnowledgeBaseItem> & { id: number }): KnowledgeBaseItem {
    return {
        name: `知识库-${overrides.id}`,
        category: '后端架构',
        originalFilename: `doc-${overrides.id}.pdf`,
        fileSize: 1024 * 512,
        contentType: 'application/pdf',
        uploadedAt: '2026-12-08T10:00:00',
        lastAccessedAt: '2026-12-09T09:00:00',
        accessCount: 5,
        questionCount: 3,
        vectorStatus: 'COMPLETED',
        vectorError: null,
        chunkCount: 42,
        questionGenStatus: 'NONE',
        questionGenError: null,
        ...overrides,
    };
}

test('computeKnowledgeBaseSummary aggregates status, chunks, storage, and categories accurately', () => {
    const items: KnowledgeBaseItem[] = [
        makeKb({
            id: 1,
            category: 'Java 核心',
            fileSize: 1024 * 1024 * 2,
            chunkCount: 120,
            vectorStatus: 'COMPLETED',
            questionGenStatus: 'COMPLETED',
        }),
        makeKb({
            id: 2,
            category: 'Java 核心',
            fileSize: 1024 * 512,
            chunkCount: 60,
            vectorStatus: 'PROCESSING',
            questionGenStatus: 'NONE',
        }),
        makeKb({
            id: 3,
            category: null,
            fileSize: 1024 * 256,
            chunkCount: 0,
            vectorStatus: 'FAILED',
            vectorError: 'Embedding 服务超时',
        }),
        makeKb({
            id: 4,
            category: '系统设计',
            fileSize: 1024 * 1024,
            chunkCount: 85,
            vectorStatus: 'COMPLETED',
            questionGenStatus: 'COMPLETED',
        }),
    ];

    const stats: KnowledgeBaseStats = {
        totalCount: 4,
        totalQuestionCount: 28,
        totalAccessCount: 64,
        completedCount: 2,
        processingCount: 1,
    };

    const summary = computeKnowledgeBaseSummary(items, stats, ['Java 核心', '系统设计', '空分类']);
    assert.equal(summary.totalCount, 4);
    assert.equal(summary.completedCount, 2);
    assert.equal(summary.processingCount, 1);
    assert.equal(summary.failedCount, 1);
    assert.equal(summary.readyRate, 50);
    assert.equal(summary.totalChunks, 265);
    assert.equal(summary.totalQuestionCount, 28);
    assert.equal(summary.totalAccessCount, 64);
    assert.equal(summary.questionReadyCount, 2);
    assert.equal(summary.uncategorizedCount, 1);
    assert.deepEqual(
        summary.categories.map((c) => `${c.name}:${c.count}`),
        ['Java 核心:2', '系统设计:1']
    );
});

test('filterAndSortKnowledgeBases supports combined category, status, query, and sort modes', () => {
    const items: KnowledgeBaseItem[] = [
        makeKb({
            id: 1,
            name: 'Redis 底层原理笔记',
            category: '中间件',
            fileSize: 300_000,
            questionCount: 12,
            uploadedAt: '2026-12-07T10:00:00',
            vectorStatus: 'COMPLETED',
        }),
        makeKb({
            id: 2,
            name: 'MySQL 索引与锁机制',
            category: '中间件',
            fileSize: 800_000,
            questionCount: 4,
            uploadedAt: '2026-12-09T08:00:00',
            vectorStatus: 'PENDING',
        }),
        makeKb({
            id: 3,
            name: 'JVM 调优实战',
            category: null,
            fileSize: 500_000,
            questionCount: 20,
            uploadedAt: '2026-12-08T09:00:00',
            vectorStatus: 'COMPLETED',
        }),
    ];

    const middlewareCompleted = filterAndSortKnowledgeBases(items, {
        query: 'redis',
        category: '中间件',
        vectorStatus: 'COMPLETED',
        sortBy: 'time',
    });
    assert.deepEqual(middlewareCompleted.map((i) => i.id), [1]);

    const uncategorized = filterAndSortKnowledgeBases(items, {
        query: '',
        category: UNCATEGORIZED_VALUE,
        vectorStatus: 'ALL',
        sortBy: 'time',
    });
    assert.deepEqual(uncategorized.map((i) => i.id), [3]);

    const sortedByQuestion = filterAndSortKnowledgeBases(items, {
        query: '',
        category: null,
        vectorStatus: 'ALL',
        sortBy: 'question',
    });
    assert.deepEqual(sortedByQuestion.map((i) => i.id), [3, 1, 2]);

    const inProgress = filterAndSortKnowledgeBases(items, {
        query: '',
        category: null,
        vectorStatus: 'IN_PROGRESS',
        sortBy: 'size',
    });
    assert.deepEqual(inProgress.map((i) => i.id), [2]);
});

test('formatBytes and getFileFormatInfo produce crisp labels', () => {
    assert.equal(formatBytes(0), '0 B');
    assert.equal(formatBytes(1536), '1.5 KB');
    assert.equal(formatBytes(1024 * 1024 * 12), '12 MB');

    assert.equal(getFileFormatInfo('notes.md', 'text/markdown').ext, 'MD');
    assert.equal(getFileFormatInfo('architecture.PDF', 'application/pdf').ext, 'PDF');
    assert.equal(getFileFormatInfo('resume.docx', '').ext, 'DOCX');
    assert.equal(getFileFormatInfo('plain.txt', 'text/plain').ext, 'TXT');
});
