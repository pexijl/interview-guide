import assert from 'node:assert/strict';
import test from 'node:test';
import type {KnowledgeBaseItem, KnowledgeBaseQuestion} from '../api/knowledgebase.ts';
import {
    computeSpecializedOverview,
    filterAndSortSpecializedKbs,
    reduceQuestionBankStats,
} from './specializedInterview.ts';

function makeKb(overrides: Partial<KnowledgeBaseItem> & { id: number }): KnowledgeBaseItem {
    return {
        name: `知识库-${overrides.id}`,
        category: '后端架构',
        originalFilename: `doc-${overrides.id}.pdf`,
        fileSize: 512_000,
        contentType: 'application/pdf',
        uploadedAt: '2026-12-08T10:00:00',
        lastAccessedAt: '2026-12-09T10:00:00',
        accessCount: 10,
        questionCount: 4,
        vectorStatus: 'COMPLETED',
        vectorError: null,
        chunkCount: 80,
        questionGenStatus: 'NONE',
        questionGenError: null,
        ...overrides,
    };
}

function makeQuestion(status: KnowledgeBaseQuestion['status'], id: number): KnowledgeBaseQuestion {
    return {
        id,
        knowledgeBaseId: 1,
        knowledgeBaseName: '测试库',
        skillId: 'knowledge-base',
        difficulty: 'mid',
        type: 'KNOWLEDGE_BASE',
        category: 'Redis',
        question: `题目 ${id}`,
        topicSummary: null,
        referenceAnswer: '参考答案',
        keyPoints: ['要点 1'],
        scoringRubric: null,
        followUps: [],
        sourceContext: null,
        status,
        createdAt: '2026-12-09T10:00:00',
        updatedAt: '2026-12-09T10:00:00',
    };
}

test('reduceQuestionBankStats counts all question statuses accurately', () => {
    const stats = reduceQuestionBankStats([
        makeQuestion('ACTIVE', 1),
        makeQuestion('ACTIVE', 2),
        makeQuestion('DRAFT', 3),
        makeQuestion('ARCHIVED', 4),
        makeQuestion('STALE', 5),
    ]);

    assert.deepEqual(stats, {
        total: 5,
        draft: 1,
        active: 2,
        archived: 1,
        stale: 1,
    });
});

test('computeSpecializedOverview aggregates readiness stages, chunks, and categories', () => {
    const items: KnowledgeBaseItem[] = [
        makeKb({id: 1, category: '系统设计', chunkCount: 120, questionGenStatus: 'COMPLETED'}),
        makeKb({id: 2, category: '系统设计', chunkCount: 90, questionGenStatus: 'PROCESSING'}),
        makeKb({id: 3, category: '中间件', chunkCount: 60, questionGenStatus: 'NONE'}),
        makeKb({id: 4, category: null, chunkCount: 40, questionGenStatus: 'FAILED'}),
    ];

    const statsMap = {
        1: {total: 10, draft: 2, active: 8, archived: 0, stale: 0},
        3: {total: 5, draft: 5, active: 0, archived: 0, stale: 0},
    };

    const overview = computeSpecializedOverview(items, statsMap);
    assert.equal(overview.totalKbs, 4);
    assert.equal(overview.readyForInterviewCount, 1);
    assert.equal(overview.generatingCount, 1);
    assert.equal(overview.needsGenerationCount, 2);
    assert.equal(overview.failedGenCount, 1);
    assert.equal(overview.totalChunks, 310);
    assert.deepEqual(overview.categories, [
        {name: '系统设计', count: 2},
        {name: '中间件', count: 1},
    ]);
});

test('filterAndSortSpecializedKbs filters by stage, category, keyword and sorts correctly', () => {
    const items: KnowledgeBaseItem[] = [
        makeKb({
            id: 1,
            name: 'Redis 实战',
            category: '中间件',
            chunkCount: 70,
            uploadedAt: '2026-12-07T10:00:00',
            questionGenStatus: 'COMPLETED'
        }),
        makeKb({
            id: 2,
            name: 'MySQL 索引',
            category: '中间件',
            chunkCount: 140,
            uploadedAt: '2026-12-09T10:00:00',
            questionGenStatus: 'QUEUED'
        }),
        makeKb({
            id: 3,
            name: '系统设计手册',
            category: '架构',
            chunkCount: 180,
            uploadedAt: '2026-12-08T10:00:00',
            questionGenStatus: 'COMPLETED'
        }),
    ];

    const statsMap = {
        1: {total: 12, draft: 2, active: 10, archived: 0, stale: 0},
        3: {total: 6, draft: 1, active: 5, archived: 0, stale: 0},
    };

    const ready = filterAndSortSpecializedKbs(
        items,
        {keyword: '', category: null, stage: 'READY', sortKey: 'question'},
        statsMap
    );
    assert.deepEqual(ready.map((item) => item.id), [1, 3]);

    const middlewareChunks = filterAndSortSpecializedKbs(
        items,
        {keyword: '', category: '中间件', stage: 'ALL', sortKey: 'chunks'},
        statsMap
    );
    assert.deepEqual(middlewareChunks.map((item) => item.id), [2, 1]);

    const searchByKeyword = filterAndSortSpecializedKbs(
        items,
        {keyword: 'mysql', category: null, stage: 'GENERATING', sortKey: 'time'},
        statsMap
    );
    assert.deepEqual(searchByKeyword.map((item) => item.id), [2]);
});
