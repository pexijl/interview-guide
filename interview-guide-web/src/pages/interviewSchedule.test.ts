import assert from 'node:assert/strict';
import test from 'node:test';
import type {InterviewSchedule} from '../types/interviewSchedule.ts';
import {
    buildCalendarRangeLabel,
    computeScheduleMetrics,
    detectScheduleConflicts,
    filterAndSortSchedules,
    formatRelativeCountdown,
    groupSchedulesForAgenda,
    normalizeInterviewTimeForApi,
} from './interviewSchedule.ts';

function makeSchedule(overrides: Partial<InterviewSchedule> & { id: number }): InterviewSchedule {
    return {
        companyName: '字节跳动',
        position: '后端开发工程师',
        interviewTime: '2026-12-09T14:00:00',
        interviewType: 'VIDEO',
        roundNumber: 1,
        status: 'PENDING',
        createdAt: '2026-12-01T10:00:00',
        updatedAt: '2026-12-01T10:00:00',
        ...overrides,
    };
}

test('computeScheduleMetrics computes counts, next interview, countdown, and conflicts', () => {
    const now = new Date('2026-12-09T12:00:00');
    const items: InterviewSchedule[] = [
        makeSchedule({
            id: 1,
            companyName: '字节跳动',
            interviewTime: '2026-12-09T14:30:00',
            status: 'PENDING',
        }),
        makeSchedule({
            id: 2,
            companyName: '腾讯',
            interviewTime: '2026-12-09T15:00:00',
            status: 'RESCHEDULED',
        }),
        makeSchedule({
            id: 3,
            companyName: '阿里巴巴',
            interviewTime: '2026-12-12T10:00:00',
            status: 'PENDING',
        }),
        makeSchedule({
            id: 4,
            companyName: '美团',
            interviewTime: '2026-12-05T10:00:00',
            status: 'COMPLETED',
        }),
        makeSchedule({
            id: 5,
            companyName: '小红书',
            interviewTime: '2026-12-11T16:00:00',
            status: 'CANCELLED',
        }),
    ];

    const metrics = computeScheduleMetrics(items, now);

    assert.equal(metrics.total, 5);
    assert.equal(metrics.pendingCount, 2);
    assert.equal(metrics.rescheduledCount, 1);
    assert.equal(metrics.completedCount, 1);
    assert.equal(metrics.cancelledCount, 1);
    assert.equal(metrics.todayCount, 2);
    assert.equal(metrics.next7DaysCount, 3);
    assert.equal(metrics.activeUpcomingCount, 3);
    assert.equal(metrics.completionRate, 25); // 1 completed out of 4 non-cancelled
    assert.equal(metrics.nextInterview?.id, 1);
    assert.equal(metrics.nextCountdown?.label, '2 小时 30 分钟后');
    assert.equal(metrics.nextCountdown?.urgency, 'imminent');
    assert.equal(metrics.conflicts.length, 1);
    assert.equal(metrics.conflicts[0].gapMinutes, 30);
});

test('filterAndSortSchedules filters by query, status, type and sorts accurately', () => {
    const items: InterviewSchedule[] = [
        makeSchedule({
            id: 1,
            companyName: '字节跳动',
            position: 'Go 后端开发',
            interviewer: '张工',
            interviewTime: '2026-12-12T10:00:00',
            interviewType: 'VIDEO',
            status: 'PENDING',
        }),
        makeSchedule({
            id: 2,
            companyName: '蚂蚁集团',
            position: 'Java 架构师',
            interviewer: '李老师',
            interviewTime: '2026-12-10T15:00:00',
            interviewType: 'ONSITE',
            status: 'PENDING',
        }),
        makeSchedule({
            id: 3,
            companyName: '字节跳动',
            position: '前端开发',
            interviewTime: '2026-12-08T11:00:00',
            interviewType: 'VIDEO',
            status: 'COMPLETED',
        }),
    ];

    const byCompany = filterAndSortSchedules(items, {
        query: '字节',
        status: 'ALL',
        type: 'ALL',
        sort: 'asc',
    });
    assert.deepEqual(byCompany.map((item) => item.id), [3, 1]);

    const byStatusAndType = filterAndSortSchedules(items, {
        query: '',
        status: 'PENDING',
        type: 'ONSITE',
        sort: 'desc',
    });
    assert.deepEqual(byStatusAndType.map((item) => item.id), [2]);
});

test('groupSchedulesForAgenda splits today, upcoming, and past items in intuitive order', () => {
    const now = new Date('2026-12-09T12:00:00');
    const items: InterviewSchedule[] = [
        makeSchedule({id: 1, interviewTime: '2026-12-09T16:00:00', status: 'PENDING'}),
        makeSchedule({id: 2, interviewTime: '2026-12-09T10:00:00', status: 'PENDING'}),
        makeSchedule({id: 3, interviewTime: '2026-12-11T14:00:00', status: 'RESCHEDULED'}),
        makeSchedule({id: 4, interviewTime: '2026-12-10T09:00:00', status: 'PENDING'}),
        makeSchedule({id: 5, interviewTime: '2026-12-09T19:00:00', status: 'COMPLETED'}),
        makeSchedule({id: 6, interviewTime: '2026-12-07T14:00:00', status: 'PENDING'}),
    ];

    const groups = groupSchedulesForAgenda(items, now);
    assert.deepEqual(groups.today.map((item) => item.id), [2, 1]);
    assert.deepEqual(groups.upcoming.map((item) => item.id), [4, 3]);
    assert.deepEqual(groups.past.map((item) => item.id), [5, 6]);
});

test('normalizeInterviewTimeForApi, countdown, conflicts, and range labels work cleanly', () => {
    assert.equal(normalizeInterviewTimeForApi('2026-12-09T14:30'), '2026-12-09T14:30:00');
    assert.equal(normalizeInterviewTimeForApi('2026-12-09T14:30:00'), '2026-12-09T14:30:00');

    const now = new Date('2026-12-09T12:00:00');
    assert.equal(formatRelativeCountdown('2026-12-10T10:00:00', now).label, '明天 10:00');
    assert.equal(formatRelativeCountdown('2026-12-09T11:50:00', now).label, '正在进行');

    const noConflicts = detectScheduleConflicts([
        makeSchedule({id: 1, interviewTime: '2026-12-09T10:00:00'}),
        makeSchedule({id: 2, interviewTime: '2026-12-09T11:30:00'}),
    ]);
    assert.equal(noConflicts.length, 0);

    const sampleDate = new Date('2026-12-09T12:00:00');
    assert.equal(buildCalendarRangeLabel(sampleDate, 'month'), '2026 年 12 月');
    assert.equal(buildCalendarRangeLabel(sampleDate, 'week'), '2026 年 12 月 6 日 – 12 日');
    assert.equal(buildCalendarRangeLabel(sampleDate, 'day'), '2026 年 12 月 9 日 · 周三');
});
