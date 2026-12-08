import assert from 'node:assert/strict';
import test from 'node:test';
import {
    buildHubInterviewSummary,
    estimateTextDurationMinutes,
    getEnabledVoiceStageLabels,
    resolveHubInterviewDestination,
} from './interviewHub.ts';

test('estimateTextDurationMinutes scales with question count', () => {
    assert.equal(estimateTextDurationMinutes(6), '15~24 分钟');
    assert.equal(estimateTextDurationMinutes(10), '25~40 分钟');
});

test('getEnabledVoiceStageLabels always includes intro and enabled optional stages', () => {
    assert.deepEqual(
        getEnabledVoiceStageLabels({techEnabled: true, projectEnabled: false, hrEnabled: true}),
        ['自我介绍', '技术考察', 'HR 反问']
    );
});

test('buildHubInterviewSummary merges sessions, computes stats, and finds resumable item', () => {
    const result = buildHubInterviewSummary({
        skills: [
            {
                id: 'java-backend',
                name: 'Java 后端开发',
                description: '',
                categories: [],
                isPreset: true,
                sourceJd: null,
            },
        ],
        textSessions: [
            {
                sessionId: 'done-1',
                skillId: 'java-backend',
                difficulty: 'mid',
                resumeId: null,
                totalQuestions: 6,
                status: 'COMPLETED',
                evaluateStatus: 'COMPLETED',
                evaluateError: null,
                overallScore: 84,
                sourceType: 'RESUME',
                knowledgeBaseId: null,
                createdAt: '2026-12-07T10:00:00Z',
                completedAt: '2026-12-07T10:30:00Z',
            },
            {
                sessionId: 'active-2',
                skillId: 'java-backend',
                difficulty: 'senior',
                resumeId: 3,
                totalQuestions: 8,
                status: 'IN_PROGRESS',
                evaluateStatus: null,
                evaluateError: null,
                overallScore: null,
                sourceType: 'RESUME',
                knowledgeBaseId: null,
                createdAt: '2026-12-08T10:00:00Z',
                completedAt: null,
            },
        ],
        voiceSessions: [
            {
                sessionId: 88,
                roleType: '系统设计语音面',
                status: 'PAUSED',
                currentPhase: 'TECH',
                createdAt: '2026-12-08T09:00:00Z',
                updatedAt: '2026-12-08T09:15:00Z',
                messageCount: 6,
                evaluateStatus: undefined,
            },
        ],
    });

    assert.equal(result.stats.totalCount, 3);
    assert.equal(result.stats.textCount, 2);
    assert.equal(result.stats.voiceCount, 1);
    assert.equal(result.stats.averageScore, 84);
    assert.equal(result.resumableItem?.sessionId, 'active-2');
    assert.deepEqual(resolveHubInterviewDestination(result.recentItems[0]), {
        path: '/interview/session/active-2',
    });
    assert.deepEqual(resolveHubInterviewDestination(result.recentItems[1]), {
        path: '/voice-interview',
        state: {voiceSessionId: 88},
    });
});
