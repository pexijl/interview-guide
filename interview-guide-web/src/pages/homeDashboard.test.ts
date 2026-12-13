import assert from 'node:assert/strict';
import test from 'node:test';
import {buildHomeDashboardData, formatRelativeScheduleDay, getGreetingByHour,} from './homeDashboard.ts';

test('getGreetingByHour returns expected period greeting', () => {
    assert.equal(getGreetingByHour(2), '夜深了');
    assert.equal(getGreetingByHour(9), '早上好');
    assert.equal(getGreetingByHour(12), '中午好');
    assert.equal(getGreetingByHour(15), '下午好');
    assert.equal(getGreetingByHour(21), '晚上好');
});

test('formatRelativeScheduleDay formats today, tomorrow, and future days', () => {
    const now = new Date('2026-12-08T10:00:00+08:00');
    assert.equal(formatRelativeScheduleDay('2026-12-08T16:00:00+08:00', now), '今天');
    assert.equal(formatRelativeScheduleDay('2026-12-09T09:00:00+08:00', now), '明天');
    assert.equal(formatRelativeScheduleDay('2026-12-10T14:00:00+08:00', now), '后天');
    assert.equal(formatRelativeScheduleDay('2026-12-13T14:00:00+08:00', now), '5 天后');
});

test('buildHomeDashboardData aggregates metrics, unfinished session, and upcoming schedules', () => {
    const now = new Date('2026-12-08T12:00:00+08:00');
    const data = buildHomeDashboardData({
        now,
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
        resumes: [
            {
                id: 1,
                filename: 'backend-v1.pdf',
                fileSize: 1024,
                uploadedAt: '2026-12-06T10:00:00Z',
                accessCount: 2,
                latestScore: 78,
                interviewCount: 1,
                analyzeStatus: 'COMPLETED',
            },
            {
                id: 2,
                filename: 'backend-v2.pdf',
                fileSize: 2048,
                uploadedAt: '2026-12-08T01:00:00Z',
                accessCount: 1,
                latestScore: 91,
                interviewCount: 2,
                analyzeStatus: 'COMPLETED',
            },
        ],
        textSessions: [
            {
                sessionId: 'sess-completed',
                skillId: 'java-backend',
                difficulty: 'MID',
                resumeId: 2,
                totalQuestions: 5,
                status: 'COMPLETED',
                evaluateStatus: 'COMPLETED',
                evaluateError: null,
                overallScore: 86,
                sourceType: 'RESUME',
                knowledgeBaseId: null,
                createdAt: '2026-12-07T09:00:00Z',
                completedAt: '2026-12-07T09:30:00Z',
            },
            {
                sessionId: 'sess-active',
                skillId: 'java-backend',
                difficulty: 'SENIOR',
                resumeId: 2,
                totalQuestions: 6,
                status: 'IN_PROGRESS',
                evaluateStatus: null,
                evaluateError: null,
                overallScore: null,
                sourceType: 'RESUME',
                knowledgeBaseId: null,
                createdAt: '2026-12-08T03:00:00Z',
                completedAt: null,
            },
        ],
        voiceSessions: [
            {
                sessionId: 101,
                roleType: '系统设计语音面',
                status: 'COMPLETED',
                currentPhase: 'COMPLETED',
                createdAt: '2026-12-08T02:00:00Z',
                updatedAt: '2026-12-08T02:20:00Z',
                messageCount: 12,
                evaluateStatus: 'COMPLETED',
            },
        ],
        schedules: [
            {
                id: 10,
                companyName: 'Past Corp',
                position: 'Backend',
                interviewTime: '2026-12-07T10:00:00+08:00',
                interviewType: 'VIDEO',
                roundNumber: 1,
                status: 'PENDING',
                createdAt: '2026-12-01T10:00:00Z',
                updatedAt: '2026-12-01T10:00:00Z',
            },
            {
                id: 11,
                companyName: 'Future Corp B',
                position: 'Senior Java',
                interviewTime: '2026-12-10T15:00:00+08:00',
                interviewType: 'VIDEO',
                roundNumber: 2,
                status: 'PENDING',
                createdAt: '2026-12-05T10:00:00Z',
                updatedAt: '2026-12-05T10:00:00Z',
            },
            {
                id: 12,
                companyName: 'Future Corp A',
                position: 'Staff Backend',
                interviewTime: '2026-12-09T14:00:00+08:00',
                interviewType: 'ONSITE',
                roundNumber: 1,
                status: 'PENDING',
                createdAt: '2026-12-06T10:00:00Z',
                updatedAt: '2026-12-06T10:00:00Z',
            },
        ],
        knowledgeBases: [
            {
                id: 1,
                name: 'Redis 核心笔记',
                category: '中间件',
                originalFilename: 'redis.md',
                fileSize: 4096,
                contentType: 'text/markdown',
                uploadedAt: '2026-12-07T10:00:00Z',
                lastAccessedAt: '2026-12-08T01:00:00Z',
                accessCount: 5,
                questionCount: 14,
                vectorStatus: 'COMPLETED',
                vectorError: null,
                chunkCount: 32,
                questionGenStatus: 'COMPLETED',
                questionGenError: null,
            },
        ],
    });

    assert.equal(data.metrics.resumeCount, 2);
    assert.equal(data.metrics.bestResumeScore, 91);
    assert.equal(data.metrics.totalInterviews, 3);
    assert.equal(data.metrics.textInterviewCount, 2);
    assert.equal(data.metrics.voiceInterviewCount, 1);
    assert.equal(data.metrics.averageInterviewScore, 86);
    assert.equal(data.metrics.upcomingScheduleCount, 2);
    assert.equal(data.metrics.nextSchedule?.companyName, 'Future Corp A');
    assert.equal(data.metrics.knowledgeBaseCount, 1);
    assert.equal(data.metrics.vectorizedKnowledgeBaseCount, 1);
    assert.equal(data.metrics.totalQuestionCount, 14);
    assert.equal(data.onboarding.allCompleted, true);
    assert.equal(data.unfinishedTextSession?.sessionId, 'sess-active');
    assert.equal(data.recentInterviews[0]?.id, 'text-sess-active');
    assert.equal(data.recentResumes[0]?.id, 2);
});
