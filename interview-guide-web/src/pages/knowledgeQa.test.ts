import assert from 'node:assert/strict';
import test from 'node:test';
import type {KnowledgeBaseItem} from '../api/knowledgebase.ts';
import type {RagChatSessionListItem} from '../api/ragChat.ts';
import {
    buildStarterPrompts,
    formatRagMarkdown,
    formatRelativeTime,
    groupAndFilterKbs,
    groupSessionsByRecency,
    splitAndFilterSessions,
} from './knowledgeQa.ts';

function makeKb(overrides: Partial<KnowledgeBaseItem> & { id: number }): KnowledgeBaseItem {
    return {
        name: `资料-${overrides.id}`,
        category: '中间件',
        originalFilename: `file-${overrides.id}.md`,
        fileSize: 2048,
        contentType: 'text/markdown',
        uploadedAt: '2026-12-08T10:00:00',
        lastAccessedAt: '2026-12-09T10:00:00',
        accessCount: 5,
        questionCount: 2,
        vectorStatus: 'COMPLETED',
        vectorError: null,
        chunkCount: 40,
        questionGenStatus: 'NONE',
        questionGenError: null,
        ...overrides,
    };
}

function makeSession(overrides: Partial<RagChatSessionListItem> & { id: number }): RagChatSessionListItem {
    return {
        title: `会话-${overrides.id}`,
        messageCount: 4,
        knowledgeBaseNames: ['Redis 实战'],
        updatedAt: '2026-12-10T10:00:00',
        isPinned: false,
        ...overrides,
    };
}

test('formatRagMarkdown normalizes heading spacing and list syntax', () => {
    const raw = '##标题\n1.第一条\n-无序项\n\n\n\n尾行';
    const formatted = formatRagMarkdown(raw);
    assert.equal(formatted, '## 标题\n1. 第一条\n- 无序项\n\n尾行');
});

test('formatRagMarkdown keeps literal \\n inside fenced code blocks', () => {
    const raw = '##标题\n```java\nSystem.out.println("a\\nb");\n```';
    const formatted = formatRagMarkdown(raw);
    assert.equal(formatted, '## 标题\n```java\nSystem.out.println("a\\nb");\n```');
});

test('groupAndFilterKbs groups categories with uncategorized last and sorts items', () => {
    const items: KnowledgeBaseItem[] = [
        makeKb({id: 1, name: '未分类笔记', category: null, fileSize: 5000}),
        makeKb({id: 2, name: 'Redis 缓存架构', category: '中间件', fileSize: 2000, questionCount: 15}),
        makeKb({id: 3, name: 'Kafka 原理', category: '中间件', fileSize: 9000, questionCount: 3}),
        makeKb({id: 4, name: 'JVM 调优', category: 'Java', fileSize: 4000}),
    ];

    const groupedBySize = groupAndFilterKbs(items, '', 'size');
    assert.deepEqual(
        groupedBySize.map((g) => g.name),
        ['中间件', 'Java', '未分类']
    );
    assert.deepEqual(
        groupedBySize[0].items.map((item) => item.id),
        [3, 2]
    );

    const filtered = groupAndFilterKbs(items, 'redis', 'question');
    assert.equal(filtered.length, 1);
    assert.deepEqual(filtered[0].items.map((i) => i.id), [2]);
});

test('splitAndFilterSessions separates pinned and recent sessions and filters by kb names', () => {
    const sessions: RagChatSessionListItem[] = [
        makeSession({id: 1, title: '旧置顶', isPinned: true, updatedAt: '2026-12-09T09:00:00'}),
        makeSession({id: 2, title: '新置顶', isPinned: true, updatedAt: '2026-12-10T11:00:00'}),
        makeSession({
            id: 3,
            title: '普通对话',
            isPinned: false,
            knowledgeBaseNames: ['JVM 调优'],
            updatedAt: '2026-12-10T08:00:00'
        }),
    ];

    const all = splitAndFilterSessions(sessions, '');
    assert.deepEqual(all.pinned.map((s) => s.id), [2, 1]);
    assert.deepEqual(all.recent.map((s) => s.id), [3]);

    const byKb = splitAndFilterSessions(sessions, 'jvm');
    assert.equal(byKb.pinned.length, 0);
    assert.deepEqual(byKb.recent.map((s) => s.id), [3]);
});

test('buildStarterPrompts and formatRelativeTime produce contextual outputs', () => {
    const single = buildStarterPrompts(['Redis 底层原理']);
    assert.equal(single.length, 4);
    assert.ok(single[0].prompt.includes('《Redis 底层原理》'));

    const multi = buildStarterPrompts(['文档A', '文档B']);
    assert.ok(multi[0].prompt.includes('已选的 2 份资料'));

    const now = new Date('2026-12-10T18:00:00');
    assert.equal(formatRelativeTime('2026-12-10T17:59:30', now), '刚刚');
    assert.equal(formatRelativeTime('2026-12-10T17:40:00', now), '20 分钟前');
    assert.equal(formatRelativeTime('2026-12-10T15:00:00', now), '3 小时前');
    assert.equal(formatRelativeTime('2026-12-08T15:00:00', now), '2 天前');
});

test('groupSessionsByRecency buckets sessions into pinned, today, week, and older', () => {
    const now = new Date('2026-12-10T18:00:00');
    const sessions: RagChatSessionListItem[] = [
        makeSession({id: 1, title: '置顶架构', isPinned: true, updatedAt: '2026-11-20T09:00:00'}),
        makeSession({id: 2, title: '今天提问', updatedAt: '2026-12-10T09:30:00'}),
        makeSession({id: 3, title: '三天前复盘', updatedAt: '2026-12-07T14:00:00'}),
        makeSession({id: 4, title: '上月笔记', updatedAt: '2026-11-28T10:00:00'}),
    ];

    const sections = groupSessionsByRecency(sessions, '', now);
    assert.deepEqual(
        sections.map((s) => ({id: s.id, ids: s.items.map((i) => i.id)})),
        [
            {id: 'pinned', ids: [1]},
            {id: 'today', ids: [2]},
            {id: 'week', ids: [3]},
            {id: 'older', ids: [4]},
        ],
    );
});
