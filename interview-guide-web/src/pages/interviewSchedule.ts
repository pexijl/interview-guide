import type {InterviewSchedule, InterviewStatus, InterviewType,} from '../types/interviewSchedule.ts';

export type ScheduleView = 'day' | 'week' | 'month' | 'list';
export type ScheduleStatusFilter = 'ALL' | InterviewStatus;
export type ScheduleTypeFilter = 'ALL' | InterviewType;
export type ScheduleSortOrder = 'asc' | 'desc';

export interface ScheduleFilters {
    query: string;
    status: ScheduleStatusFilter;
    type: ScheduleTypeFilter;
    sort: ScheduleSortOrder;
}

export interface ScheduleConflict {
    first: InterviewSchedule;
    second: InterviewSchedule;
    gapMinutes: number;
}

export interface ScheduleCountdown {
    label: string;
    urgency: 'imminent' | 'today' | 'upcoming' | 'past';
    diffMs: number;
}

export interface ScheduleMetrics {
    total: number;
    pendingCount: number;
    rescheduledCount: number;
    completedCount: number;
    cancelledCount: number;
    activeUpcomingCount: number;
    todayCount: number;
    next7DaysCount: number;
    completionRate: number;
    nextInterview: InterviewSchedule | null;
    nextCountdown: ScheduleCountdown | null;
    conflicts: ScheduleConflict[];
}

export interface AgendaGroups {
    today: InterviewSchedule[];
    upcoming: InterviewSchedule[];
    past: InterviewSchedule[];
}

const ACTIVE_STATUSES = new Set<InterviewStatus>(['PENDING', 'RESCHEDULED']);
const WEEKDAY_NAMES = ['周日', '周一', '周二', '周三', '周四', '周五', '周六'] as const;

export function parseScheduleTimestamp(isoString: string | undefined | null): number | null {
    if (!isoString) return null;
    const ms = new Date(isoString).getTime();
    return Number.isNaN(ms) ? null : ms;
}

export function isSameLocalDay(a: Date, b: Date): boolean {
    return (
        a.getFullYear() === b.getFullYear() &&
        a.getMonth() === b.getMonth() &&
        a.getDate() === b.getDate()
    );
}

export function startOfLocalDay(date: Date): Date {
    return new Date(date.getFullYear(), date.getMonth(), date.getDate(), 0, 0, 0, 0);
}

export function padTwo(value: number): string {
    return String(value).padStart(2, '0');
}

export function formatLocalDateTimeForApi(date: Date): string {
    return (
        `${date.getFullYear()}-${padTwo(date.getMonth() + 1)}-${padTwo(date.getDate())}` +
        `T${padTwo(date.getHours())}:${padTwo(date.getMinutes())}:${padTwo(date.getSeconds())}`
    );
}

export function formatDateTimeInputValue(isoString: string | undefined | null): string {
    if (!isoString) return '';
    const trimmed = isoString.trim();
    if (/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}/.test(trimmed)) {
        return trimmed.slice(0, 16);
    }
    const ms = parseScheduleTimestamp(trimmed);
    if (ms === null) return '';
    const d = new Date(ms);
    return (
        `${d.getFullYear()}-${padTwo(d.getMonth() + 1)}-${padTwo(d.getDate())}` +
        `T${padTwo(d.getHours())}:${padTwo(d.getMinutes())}`
    );
}

export function normalizeInterviewTimeForApi(value: string): string {
    const trimmed = value.trim();
    if (!trimmed) return '';
    if (/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}$/.test(trimmed)) {
        return `${trimmed}:00`;
    }
    if (/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}$/.test(trimmed)) {
        return trimmed;
    }
    const ms = parseScheduleTimestamp(trimmed);
    if (ms === null) return trimmed;
    return formatLocalDateTimeForApi(new Date(ms));
}

export function formatTimeHHmm(isoString: string): string {
    const ms = parseScheduleTimestamp(isoString);
    if (ms === null) return '--:--';
    const d = new Date(ms);
    return `${padTwo(d.getHours())}:${padTwo(d.getMinutes())}`;
}

export function formatDateShort(isoString: string): string {
    const ms = parseScheduleTimestamp(isoString);
    if (ms === null) return '待定';
    const d = new Date(ms);
    return `${d.getMonth() + 1}月${d.getDate()}日 ${WEEKDAY_NAMES[d.getDay()]}`;
}

export function formatFullDateTime(isoString: string): string {
    const ms = parseScheduleTimestamp(isoString);
    if (ms === null) return '时间待定';
    const d = new Date(ms);
    return (
        `${d.getFullYear()}年${d.getMonth() + 1}月${d.getDate()}日 ` +
        `${WEEKDAY_NAMES[d.getDay()]} ${padTwo(d.getHours())}:${padTwo(d.getMinutes())}`
    );
}

export function formatRelativeCountdown(
    interviewTime: string,
    now: Date = new Date()
): ScheduleCountdown {
    const targetMs = parseScheduleTimestamp(interviewTime);
    if (targetMs === null) {
        return {label: '时间待定', urgency: 'upcoming', diffMs: 0};
    }

    const diffMs = targetMs - now.getTime();
    const targetDate = new Date(targetMs);

    if (diffMs < -30 * 60 * 1000) {
        return {label: '已过时间', urgency: 'past', diffMs};
    }

    if (diffMs <= 0) {
        return {label: '正在进行', urgency: 'imminent', diffMs};
    }

    const totalMinutes = Math.ceil(diffMs / (60 * 1000));
    if (totalMinutes < 60) {
        return {label: `${totalMinutes} 分钟后`, urgency: 'imminent', diffMs};
    }

    const totalHours = Math.floor(totalMinutes / 60);
    const remainMinutes = totalMinutes % 60;

    if (totalHours < 4) {
        const label = remainMinutes > 0
            ? `${totalHours} 小时 ${remainMinutes} 分钟后`
            : `${totalHours} 小时后`;
        return {label, urgency: 'imminent', diffMs};
    }

    if (isSameLocalDay(targetDate, now)) {
        return {
            label: `今天 ${padTwo(targetDate.getHours())}:${padTwo(targetDate.getMinutes())}`,
            urgency: 'today',
            diffMs,
        };
    }

    const dayDiff = Math.round(
        (startOfLocalDay(targetDate).getTime() - startOfLocalDay(now).getTime()) /
        (24 * 60 * 60 * 1000)
    );

    if (dayDiff === 1) {
        return {
            label: `明天 ${padTwo(targetDate.getHours())}:${padTwo(targetDate.getMinutes())}`,
            urgency: 'upcoming',
            diffMs,
        };
    }

    if (dayDiff <= 7) {
        return {
            label: `${dayDiff} 天后 · ${WEEKDAY_NAMES[targetDate.getDay()]}`,
            urgency: 'upcoming',
            diffMs,
        };
    }

    return {
        label: `${targetDate.getMonth() + 1}月${targetDate.getDate()}日`,
        urgency: 'upcoming',
        diffMs,
    };
}

export function detectScheduleConflicts(
    interviews: InterviewSchedule[],
    minGapMinutes = 60
): ScheduleConflict[] {
    const active = interviews
        .filter((item) => ACTIVE_STATUSES.has(item.status) && parseScheduleTimestamp(item.interviewTime) !== null)
        .sort((a, b) => (parseScheduleTimestamp(a.interviewTime) ?? 0) - (parseScheduleTimestamp(b.interviewTime) ?? 0));

    const conflicts: ScheduleConflict[] = [];
    for (let i = 0; i < active.length - 1; i += 1) {
        const current = active[i];
        const next = active[i + 1];
        const t1 = parseScheduleTimestamp(current.interviewTime);
        const t2 = parseScheduleTimestamp(next.interviewTime);
        if (t1 === null || t2 === null) continue;
        const gapMinutes = Math.round((t2 - t1) / (60 * 1000));
        if (gapMinutes < minGapMinutes) {
            conflicts.push({first: current, second: next, gapMinutes});
        }
    }
    return conflicts;
}

export function computeScheduleMetrics(
    interviews: InterviewSchedule[],
    now: Date = new Date()
): ScheduleMetrics {
    const nowMs = now.getTime();
    const sevenDaysLaterMs = nowMs + 7 * 24 * 60 * 60 * 1000;

    let pendingCount = 0;
    let rescheduledCount = 0;
    let completedCount = 0;
    let cancelledCount = 0;
    let todayCount = 0;
    let next7DaysCount = 0;

    const upcomingActive: InterviewSchedule[] = [];

    for (const item of interviews) {
        if (item.status === 'PENDING') pendingCount += 1;
        else if (item.status === 'RESCHEDULED') rescheduledCount += 1;
        else if (item.status === 'COMPLETED') completedCount += 1;
        else if (item.status === 'CANCELLED') cancelledCount += 1;

        const ts = parseScheduleTimestamp(item.interviewTime);
        if (ts === null) continue;
        const itemDate = new Date(ts);

        if (ACTIVE_STATUSES.has(item.status)) {
            if (isSameLocalDay(itemDate, now)) {
                todayCount += 1;
            }
            if (ts >= nowMs - 30 * 60 * 1000) {
                upcomingActive.push(item);
                if (ts <= sevenDaysLaterMs) {
                    next7DaysCount += 1;
                }
            }
        }
    }

    upcomingActive.sort(
        (a, b) => (parseScheduleTimestamp(a.interviewTime) ?? 0) - (parseScheduleTimestamp(b.interviewTime) ?? 0)
    );

    const nextInterview = upcomingActive[0] ?? null;
    const nextCountdown = nextInterview
        ? formatRelativeCountdown(nextInterview.interviewTime, now)
        : null;

    const validTotal = interviews.length - cancelledCount;
    const completionRate = validTotal > 0 ? Math.round((completedCount / validTotal) * 100) : 0;

    return {
        total: interviews.length,
        pendingCount,
        rescheduledCount,
        completedCount,
        cancelledCount,
        activeUpcomingCount: upcomingActive.length,
        todayCount,
        next7DaysCount,
        completionRate,
        nextInterview,
        nextCountdown,
        conflicts: detectScheduleConflicts(upcomingActive),
    };
}

export function filterAndSortSchedules(
    interviews: InterviewSchedule[],
    filters: ScheduleFilters
): InterviewSchedule[] {
    const keyword = filters.query.trim().toLowerCase();

    const filtered = interviews.filter((item) => {
        if (filters.status !== 'ALL' && item.status !== filters.status) {
            return false;
        }
        if (filters.type !== 'ALL' && item.interviewType !== filters.type) {
            return false;
        }
        if (!keyword) return true;

        const haystack = [
            item.companyName,
            item.position,
            item.interviewer ?? '',
            item.notes ?? '',
        ]
            .join(' ')
            .toLowerCase();
        return haystack.includes(keyword);
    });

    const direction = filters.sort === 'asc' ? 1 : -1;
    return filtered.sort((a, b) => {
        const ta = parseScheduleTimestamp(a.interviewTime) ?? 0;
        const tb = parseScheduleTimestamp(b.interviewTime) ?? 0;
        return (ta - tb) * direction;
    });
}

export function groupSchedulesForAgenda(
    interviews: InterviewSchedule[],
    now: Date = new Date()
): AgendaGroups {
    const todayStartMs = startOfLocalDay(now).getTime();
    const today: InterviewSchedule[] = [];
    const upcoming: InterviewSchedule[] = [];
    const past: InterviewSchedule[] = [];

    for (const item of interviews) {
        const ts = parseScheduleTimestamp(item.interviewTime);
        if (ts === null) {
            past.push(item);
            continue;
        }

        const itemDate = new Date(ts);
        if (item.status === 'COMPLETED' || item.status === 'CANCELLED') {
            past.push(item);
        } else if (isSameLocalDay(itemDate, now)) {
            today.push(item);
        } else if (ts > todayStartMs) {
            upcoming.push(item);
        } else {
            past.push(item);
        }
    }

    const byTimeAsc = (a: InterviewSchedule, b: InterviewSchedule) =>
        (parseScheduleTimestamp(a.interviewTime) ?? 0) - (parseScheduleTimestamp(b.interviewTime) ?? 0);
    const byTimeDesc = (a: InterviewSchedule, b: InterviewSchedule) =>
        (parseScheduleTimestamp(b.interviewTime) ?? 0) - (parseScheduleTimestamp(a.interviewTime) ?? 0);

    today.sort(byTimeAsc);
    upcoming.sort(byTimeAsc);
    past.sort(byTimeDesc);

    return {today, upcoming, past};
}

export function buildCalendarRangeLabel(date: Date, view: ScheduleView): string {
    if (view === 'list') {
        return '全部议程时间轴';
    }
    if (view === 'month') {
        return `${date.getFullYear()} 年 ${date.getMonth() + 1} 月`;
    }
    if (view === 'day') {
        return `${date.getFullYear()} 年 ${date.getMonth() + 1} 月 ${date.getDate()} 日 · ${WEEKDAY_NAMES[date.getDay()]}`;
    }

    // week view (Sunday to Saturday, matching react-big-calendar default week start)
    const start = new Date(date.getFullYear(), date.getMonth(), date.getDate() - date.getDay());
    const end = new Date(start.getFullYear(), start.getMonth(), start.getDate() + 6);

    if (start.getFullYear() !== end.getFullYear()) {
        return `${start.getFullYear()} 年 ${start.getMonth() + 1} 月 ${start.getDate()} 日 – ${end.getFullYear()} 年 ${end.getMonth() + 1} 月 ${end.getDate()} 日`;
    }
    if (start.getMonth() !== end.getMonth()) {
        return `${start.getFullYear()} 年 ${start.getMonth() + 1} 月 ${start.getDate()} 日 – ${end.getMonth() + 1} 月 ${end.getDate()} 日`;
    }
    return `${start.getFullYear()} 年 ${start.getMonth() + 1} 月 ${start.getDate()} 日 – ${end.getDate()} 日`;
}

export const INTERVIEW_STATUS_META: Record<
    InterviewStatus,
    {
        label: string;
        badgeVariant: 'info' | 'success' | 'neutral' | 'warning';
        dotClass: string;
        accentVar: string;
        softVar: string;
    }
> = {
    PENDING: {
        label: '待面试',
        badgeVariant: 'info',
        dotClass: 'bg-(--info)',
        accentVar: 'var(--info)',
        softVar: 'var(--info-soft)',
    },
    RESCHEDULED: {
        label: '已改期',
        badgeVariant: 'warning',
        dotClass: 'bg-(--warning)',
        accentVar: 'var(--warning)',
        softVar: 'var(--warning-soft)',
    },
    COMPLETED: {
        label: '已完成',
        badgeVariant: 'success',
        dotClass: 'bg-(--success)',
        accentVar: 'var(--success)',
        softVar: 'var(--success-soft)',
    },
    CANCELLED: {
        label: '已取消',
        badgeVariant: 'neutral',
        dotClass: 'bg-(--text-disabled)',
        accentVar: 'var(--text-muted)',
        softVar: 'var(--surface-sunken)',
    },
};

export const INTERVIEW_TYPE_META: Record<InterviewType, { label: string; shortLabel: string }> = {
    VIDEO: {label: '视频面试', shortLabel: '视频'},
    ONSITE: {label: '现场面试', shortLabel: '现场'},
    PHONE: {label: '电话面试', shortLabel: '电话'},
};

/**
 * 仅允许 http / https 协议的会议链接作为外链跳转；
 * 纯会议号（如 "会议号 682 419 503"）或非法协议（如 javascript:）返回 null。
 */
export function getSafeMeetingUrl(raw?: string | null): string | null {
    if (!raw) return null;
    const trimmed = raw.trim();
    if (!trimmed) return null;
    try {
        const parsed = new URL(trimmed);
        if (parsed.protocol === 'http:' || parsed.protocol === 'https:') {
            return parsed.href;
        }
        return null;
    } catch {
        return null;
    }
}

function escapeIcsText(text: string): string {
    return text
        .replace(/\\/g, '\\\\')
        .replace(/\r?\n/g, '\\n')
        .replace(/,/g, '\\,')
        .replace(/;/g, '\\;');
}

function formatIcsLocalDateTime(date: Date): string {
    const pad = (n: number) => String(n).padStart(2, '0');
    return (
        `${date.getFullYear()}${pad(date.getMonth() + 1)}${pad(date.getDate())}` +
        `T${pad(date.getHours())}${pad(date.getMinutes())}${pad(date.getSeconds())}`
    );
}

function formatIcsUtcDateTime(date: Date): string {
    const pad = (n: number) => String(n).padStart(2, '0');
    return (
        `${date.getUTCFullYear()}${pad(date.getUTCMonth() + 1)}${pad(date.getUTCDate())}` +
        `T${pad(date.getUTCHours())}${pad(date.getUTCMinutes())}${pad(date.getUTCSeconds())}Z`
    );
}

function inferDurationMinutes(notes?: string): number {
    if (!notes) return 60;
    const minMatch = notes.match(/(\d{1,3})\s*(?:分钟|min)/i);
    if (minMatch) {
        const val = Number(minMatch[1]);
        if (val >= 10 && val <= 240) return val;
    }
    const hourMatch = notes.match(/(\d(?:\.\d)?)\s*(?:小时|h(?:our)?s?)/i);
    if (hourMatch) {
        const val = Math.round(Number(hourMatch[1]) * 60);
        if (val >= 15 && val <= 240) return val;
    }
    return 60;
}

/**
 * 生成 RFC 5545 标准 .ics 日历内容（含提前 15 分钟闹钟提醒）。
 */
export function buildInterviewIcsContent(
    interview: InterviewSchedule,
    durationMinutes?: number
): string {
    const startMs = parseScheduleTimestamp(interview.interviewTime) ?? Date.now();
    const start = new Date(startMs);
    const minutes = durationMinutes ?? inferDurationMinutes(interview.notes);
    const end = new Date(start.getTime() + minutes * 60 * 1000);

    const typeMeta = INTERVIEW_TYPE_META[interview.interviewType] ?? INTERVIEW_TYPE_META.VIDEO;
    const summary = `[面试] ${interview.companyName} · ${interview.position}（第${interview.roundNumber || 1}轮）`;

    const descLines = [
        `公司：${interview.companyName}`,
        `岗位：${interview.position}`,
        `轮次：第 ${interview.roundNumber || 1} 轮`,
        `形式：${typeMeta.label}`,
    ];
    if (interview.interviewer) descLines.push(`面试官：${interview.interviewer}`);
    if (interview.meetingLink) descLines.push(`会议信息：${interview.meetingLink}`);
    if (interview.notes) descLines.push(`备注：${interview.notes}`);

    const lines = [
        'BEGIN:VCALENDAR',
        'VERSION:2.0',
        'PRODID:-//IntGuide//Interview Schedule//CN',
        'CALSCALE:GREGORIAN',
        'METHOD:PUBLISH',
        'BEGIN:VEVENT',
        `UID:intguide-interview-${interview.id}@local`,
        `DTSTAMP:${formatIcsUtcDateTime(new Date())}`,
        `DTSTART:${formatIcsLocalDateTime(start)}`,
        `DTEND:${formatIcsLocalDateTime(end)}`,
        `SUMMARY:${escapeIcsText(summary)}`,
        `DESCRIPTION:${escapeIcsText(descLines.join('\n'))}`,
        ...(interview.meetingLink ? [`LOCATION:${escapeIcsText(interview.meetingLink)}`] : []),
        'BEGIN:VALARM',
        'ACTION:DISPLAY',
        `DESCRIPTION:${escapeIcsText(`${interview.companyName} 面试将在 15 分钟后开始`)}`,
        'TRIGGER:-PT15M',
        'END:VALARM',
        'END:VEVENT',
        'END:VCALENDAR',
    ];
    return `${lines.join('\r\n')}\r\n`;
}

/**
 * 触发浏览器下载单场面试的 .ics 日历文件。
 */
export function downloadInterviewIcs(interview: InterviewSchedule): void {
    const content = buildInterviewIcsContent(interview);
    const blob = new Blob([content], {type: 'text/calendar;charset=utf-8'});
    const url = URL.createObjectURL(blob);
    const safeCompany = interview.companyName.replace(/[\\/:*?"<>|\s]+/g, '_').slice(0, 30);
    const datePart = interview.interviewTime.slice(0, 10) || 'schedule';

    const link = document.createElement('a');
    link.href = url;
    link.download = `面试日程_${safeCompany}_${datePart}.ics`;
    document.body.appendChild(link);
    link.click();
    document.body.removeChild(link);
    URL.revokeObjectURL(url);
}
