import React, {useCallback, useMemo, useState} from 'react';
import {useNavigate} from 'react-router-dom';
import dayjs from 'dayjs';
import type {View} from 'react-big-calendar';
import type {EventInteractionArgs} from 'react-big-calendar/lib/addons/dragAndDrop';
import {
    AlertTriangle,
    ArrowRight,
    Calendar as CalendarIcon,
    CalendarCheck2,
    CalendarClock,
    Check,
    ClipboardCheck,
    Clock,
    Copy,
    Download,
    ExternalLink,
    Mic,
    Play,
    Plus,
    RefreshCw,
    ShieldCheck,
    Sparkles,
    User,
    Video,
} from 'lucide-react';
import {useInterviewSchedule} from '../hooks/useInterviewSchedule';
import {ScheduleHeader} from '../components/interviewschedule/ScheduleHeader';
import {type CalendarScheduleEvent, ScheduleCalendar,} from '../components/interviewschedule/ScheduleCalendar';
import {ScheduleList} from '../components/interviewschedule/ScheduleList';
import {InterviewFormModal} from '../components/interviewschedule/InterviewFormModal';
import {ScheduleDetailModal} from '../components/interviewschedule/ScheduleDetailModal';
import {CalendarErrorBoundary} from '../components/interviewschedule/CalendarErrorBoundary';
import ConfirmDialog from '../components/ConfirmDialog';
import {Badge, Button, Card, useToast} from '../components/ui';
import type {InterviewFormData, InterviewSchedule, InterviewStatus,} from '../types/interviewSchedule';
import {
    computeScheduleMetrics,
    downloadInterviewIcs,
    filterAndSortSchedules,
    formatDateShort,
    formatFullDateTime,
    formatLocalDateTimeForApi,
    formatTimeHHmm,
    getSafeMeetingUrl,
    INTERVIEW_STATUS_META,
    INTERVIEW_TYPE_META,
    type ScheduleSortOrder,
    type ScheduleStatusFilter,
    type ScheduleTypeFilter,
    type ScheduleView,
} from './interviewSchedule';

function SchedulePageSkeleton() {
    return (
        <div className="max-w-7xl mx-auto space-y-6 animate-pulse">
            <div className="flex flex-col sm:flex-row sm:items-end justify-between gap-4">
                <div className="space-y-2">
                    <div className="h-3.5 w-24 rounded-full bg-(--skeleton-bg)"/>
                    <div className="h-8 w-44 rounded-lg bg-(--skeleton-bg)"/>
                    <div className="h-4 w-72 rounded-md bg-(--skeleton-bg)"/>
                </div>
                <div className="flex gap-2">
                    <div className="h-9 w-32 rounded-full bg-(--skeleton-bg)"/>
                    <div className="h-9 w-28 rounded-full bg-(--skeleton-bg)"/>
                </div>
            </div>
            <div className="grid grid-cols-2 lg:grid-cols-4 gap-4">
                {[0, 1, 2, 3].map((i) => (
                    <div key={i} className="h-24 rounded-lg bg-(--surface) border border-(--border) p-4">
                        <div className="h-3 w-20 rounded bg-(--skeleton-bg) mb-3"/>
                        <div className="h-7 w-14 rounded bg-(--skeleton-bg)"/>
                    </div>
                ))}
            </div>
            <div className="grid grid-cols-1 xl:grid-cols-12 gap-5">
                <div className="xl:col-span-9 h-140 rounded-lg bg-(--surface) border border-(--border)"/>
                <div className="xl:col-span-3 space-y-4">
                    <div className="h-64 rounded-lg bg-(--surface) border border-(--border)"/>
                    <div className="h-40 rounded-lg bg-(--surface) border border-(--border)"/>
                </div>
            </div>
        </div>
    );
}

export const InterviewSchedulePage: React.FC = () => {
    const navigate = useNavigate();
    const toast = useToast();
    const {
        interviews,
        loading,
        error,
        fetchInterviews,
        createInterview,
        updateInterview,
        deleteInterview,
        updateStatus,
    } = useInterviewSchedule();

    // 视图与筛选状态
    const [view, setView] = useState<ScheduleView>('week');
    const [date, setDate] = useState<Date>(() => new Date());
    const [query, setQuery] = useState('');
    const [statusFilter, setStatusFilter] = useState<ScheduleStatusFilter>('ALL');
    const [typeFilter, setTypeFilter] = useState<ScheduleTypeFilter>('ALL');
    const [sortOrder, setSortOrder] = useState<ScheduleSortOrder>('asc');

    // 弹窗与交互状态
    const [inspectingId, setInspectingId] = useState<number | null>(null);
    const [isFormOpen, setIsFormOpen] = useState(false);
    const [formMode, setFormMode] = useState<'create' | 'edit'>('create');
    const [formInitialTab, setFormInitialTab] = useState<'ai' | 'manual'>('ai');
    const [formInitialTime, setFormInitialTime] = useState<string | undefined>(undefined);
    const [editingInterview, setEditingInterview] = useState<InterviewSchedule | null>(null);
    const [deleteTargetId, setDeleteTargetId] = useState<number | null>(null);
    const [deleting, setDeleting] = useState(false);
    const [copiedSpotlightLink, setCopiedSpotlightLink] = useState(false);

    // 指标聚合、冲突检测与筛选结果
    const metrics = useMemo(() => computeScheduleMetrics(interviews), [interviews]);

    const conflictedIds = useMemo(() => {
        const set = new Set<number>();
        metrics.conflicts.forEach((c) => {
            set.add(c.first.id);
            set.add(c.second.id);
        });
        return set;
    }, [metrics.conflicts]);

    const filteredInterviews = useMemo(
        () =>
            filterAndSortSchedules(interviews, {
                query,
                status: statusFilter,
                type: typeFilter,
                sort: sortOrder,
            }),
        [interviews, query, statusFilter, typeFilter, sortOrder]
    );

    const upcomingQueue = useMemo(() => {
        const nowMs = Date.now() - 30 * 60 * 1000;
        return interviews
            .filter(
                (item) =>
                    (item.status === 'PENDING' || item.status === 'RESCHEDULED') &&
                    new Date(item.interviewTime).getTime() >= nowMs
            )
            .sort(
                (a, b) =>
                    new Date(a.interviewTime).getTime() - new Date(b.interviewTime).getTime()
            )
            .slice(0, 5);
    }, [interviews]);

    const inspectingInterview = useMemo(
        () => (inspectingId === null ? null : interviews.find((item) => item.id === inspectingId) ?? null),
        [inspectingId, interviews]
    );

    const hasActiveFilters = Boolean(query.trim() || statusFilter !== 'ALL' || typeFilter !== 'ALL');

    const handleResetFilters = useCallback(() => {
        setQuery('');
        setStatusFilter('ALL');
        setTypeFilter('ALL');
    }, []);

    const handleOpenAiParse = useCallback(() => {
        setFormMode('create');
        setFormInitialTab('ai');
        setFormInitialTime(undefined);
        setEditingInterview(null);
        setIsFormOpen(true);
    }, []);

    const handleOpenManualCreate = useCallback((slotDate?: Date) => {
        setFormMode('create');
        setFormInitialTab('manual');
        setFormInitialTime(slotDate ? formatLocalDateTimeForApi(slotDate) : undefined);
        setEditingInterview(null);
        setIsFormOpen(true);
    }, []);

    const handleInspect = useCallback((interview: InterviewSchedule) => {
        setInspectingId(interview.id);
    }, []);

    const handleEditClick = useCallback((interview: InterviewSchedule) => {
        setInspectingId(null);
        setFormMode('edit');
        setFormInitialTab('manual');
        setFormInitialTime(undefined);
        setEditingInterview(interview);
        setIsFormOpen(true);
    }, []);

    const handleDeleteRequest = useCallback((id: number) => {
        setInspectingId(null);
        setIsFormOpen(false);
        setEditingInterview(null);
        setDeleteTargetId(id);
    }, []);

    const handleConfirmDelete = useCallback(async () => {
        if (deleteTargetId === null) return;
        setDeleting(true);
        try {
            await deleteInterview(deleteTargetId);
            toast.success('面试日程已删除');
            setDeleteTargetId(null);
        } catch (err) {
            console.error('Failed to delete interview:', err);
            toast.error('删除失败，请稍后重试');
        } finally {
            setDeleting(false);
        }
    }, [deleteTargetId, deleteInterview, toast]);

    const handleStatusChange = useCallback(
        async (id: number, status: InterviewStatus) => {
            try {
                await updateStatus(id, status);
                toast.success(`已更新为「${INTERVIEW_STATUS_META[status].label}」`);
            } catch (err) {
                console.error('Failed to update status:', err);
                toast.error('更新状态失败，请稍后重试');
            }
        },
        [updateStatus, toast]
    );

    const handleEventDrop = useCallback(
        async (data: EventInteractionArgs<CalendarScheduleEvent>) => {
            const interview = interviews.find((item) => item.id === data.event.id);
            if (!interview) return;
            try {
                const startDate = typeof data.start === 'string' ? new Date(data.start) : data.start;
                await updateInterview(interview.id, {
                    companyName: interview.companyName,
                    position: interview.position,
                    interviewTime: dayjs(startDate).format('YYYY-MM-DDTHH:mm:ss'),
                    interviewType: interview.interviewType,
                    meetingLink: interview.meetingLink,
                    roundNumber: interview.roundNumber,
                    interviewer: interview.interviewer,
                    notes: interview.notes,
                });
                toast.success(
                    `已调整至 ${dayjs(startDate).format('MM月DD日 HH:mm')}`
                );
            } catch (err) {
                console.error('Failed to update interview time:', err);
                toast.error('调整面试时间失败，请重试');
            }
        },
        [interviews, updateInterview, toast]
    );

    const handleFormSubmit = useCallback(
        async (data: InterviewFormData) => {
            if (formMode === 'create') {
                await createInterview(data);
                toast.success('已添加到面试日程');
            } else if (editingInterview) {
                await updateInterview(editingInterview.id, data);
                toast.success('面试日程已更新');
            }
            setIsFormOpen(false);
            setEditingInterview(null);
        },
        [formMode, editingInterview, createInterview, updateInterview, toast]
    );

    const handlePrepareMock = useCallback(
        (_interview?: InterviewSchedule) => {
            navigate('/interview-hub');
        },
        [navigate]
    );

    const handleCopySpotlightLink = async (link: string) => {
        try {
            await navigator.clipboard.writeText(link);
            setCopiedSpotlightLink(true);
            toast.success('会议链接已复制');
            window.setTimeout(() => setCopiedSpotlightLink(false), 1800);
        } catch {
            toast.error('复制失败，请手动复制');
        }
    };

    const handleJumpToSchedule = (item: InterviewSchedule) => {
        const target = new Date(item.interviewTime);
        if (!Number.isNaN(target.getTime())) {
            setDate(target);
        }
        setInspectingId(item.id);
    };

    if (loading && interviews.length === 0) {
        return <SchedulePageSkeleton/>;
    }

    if (error && interviews.length === 0) {
        return (
            <div className="max-w-7xl mx-auto">
                <Card className="py-14 text-center">
                    <div
                        className="w-12 h-12 mx-auto mb-4 rounded-2xl bg-(--danger-soft) text-(--danger) flex items-center justify-center">
                        <AlertTriangle className="w-6 h-6"/>
                    </div>
                    <h2 className="text-base font-semibold text-(--text)">加载面试日程失败</h2>
                    <p className="text-sm text-(--text-muted) mt-1.5 mb-5">{error}</p>
                    <Button
                        variant="primary"
                        size="sm"
                        onClick={() => fetchInterviews()}
                    >
                        <RefreshCw className="w-4 h-4"/>
                        重新加载
                    </Button>
                </Card>
            </div>
        );
    }

    const subtitleText = metrics.nextInterview && metrics.nextCountdown
        ? `未来 7 天共 ${metrics.next7DaysCount} 场待面 · 最近一场「${metrics.nextInterview.companyName}」将在 ${metrics.nextCountdown.label}`
        : '统一规划每轮真实面试排期，支持 AI 解析邀约文本与日历拖拽调期';

    const spotlight = metrics.nextInterview;
    const spotlightCountdown = metrics.nextCountdown;

    return (
        <div className="max-w-7xl mx-auto space-y-6 pb-8">
            {/* 顶部页头 */}
            <header className="flex flex-col md:flex-row md:items-end justify-between gap-4">
                <div className="space-y-1 min-w-0">
                    <div
                        className="inline-flex items-center gap-2 text-[11px] font-mono font-semibold uppercase tracking-[0.14em] text-(--text-muted)">
                        <CalendarClock className="w-3.5 h-3.5"/>
                        <span>Schedule</span>
                    </div>
                    <h1 className="text-2xl sm:text-3xl font-bold tracking-tight text-(--text)">
                        面试日程
                    </h1>
                    <p className="text-sm text-(--text-subtle) leading-relaxed">
                        {subtitleText}
                    </p>
                </div>

                <div className="flex flex-wrap items-center gap-2.5 shrink-0">
                    <Button
                        variant="ai"
                        onClick={handleOpenAiParse}
                    >
                        <Sparkles className="w-4 h-4"/>
                        AI 解析邀约
                    </Button>
                    <Button
                        variant="primary"
                        onClick={() => handleOpenManualCreate()}
                    >
                        <Plus className="w-4 h-4"/>
                        新建日程
                    </Button>
                </div>
            </header>

            {/* 时间冲突预警条 */}
            {metrics.conflicts.length > 0 && (
                <div
                    className="rounded-lg border border-[color-mix(in_srgb,var(--warning)_35%,transparent)] bg-(--warning-soft) px-4 py-3 flex flex-col sm:flex-row sm:items-center justify-between gap-3">
                    <div className="flex items-start sm:items-center gap-2.5 min-w-0">
                        <AlertTriangle className="w-4 h-4 text-(--warning) shrink-0 mt-0.5 sm:mt-0"/>
                        <div className="text-xs sm:text-sm text-(--text) leading-snug">
                            <span className="font-semibold text-(--warning)">
                                检测到 {metrics.conflicts.length} 处临近时间冲突：
                            </span>
                            <span className="text-(--text-subtle)">
                                「{metrics.conflicts[0].first.companyName}」({formatTimeHHmm(metrics.conflicts[0].first.interviewTime)}) 与 「{metrics.conflicts[0].second.companyName}」({formatTimeHHmm(metrics.conflicts[0].second.interviewTime)}) 仅间隔 {metrics.conflicts[0].gapMinutes} 分钟，建议提前协调改期。
                            </span>
                        </div>
                    </div>
                    <Button
                        variant="secondary"
                        size="sm"
                        onClick={() => handleJumpToSchedule(metrics.conflicts[0].second)}
                    >
                        立即调整
                    </Button>
                </div>
            )}

            {/* 4 格精简 KPI 概览 */}
            <section className="grid grid-cols-2 lg:grid-cols-4 gap-3.5">
                <Card className="p-4 sm:p-5">
                    <div className="flex items-center justify-between text-xs text-(--text-muted) mb-2">
                        <span>待进行面试</span>
                        <CalendarClock className="w-4 h-4 text-(--info)"/>
                    </div>
                    <div className="flex items-baseline gap-2">
                        <span className="font-mono text-2xl sm:text-3xl font-bold text-(--text) tabular-nums">
                            {metrics.pendingCount + metrics.rescheduledCount}
                        </span>
                        <span className="text-xs text-(--text-muted)">场</span>
                    </div>
                    <p className="text-xs text-(--text-muted) mt-1.5">
                        {metrics.todayCount > 0 ? `今日安排 ${metrics.todayCount} 场` : '今日暂无待面安排'}
                    </p>
                </Card>

                <Card className="p-4 sm:p-5">
                    <div className="flex items-center justify-between text-xs text-(--text-muted) mb-2">
                        <span>未来 7 天</span>
                        <Clock className="w-4 h-4 text-(--text-subtle)"/>
                    </div>
                    <div className="flex items-baseline gap-2">
                        <span className="font-mono text-2xl sm:text-3xl font-bold text-(--text) tabular-nums">
                            {metrics.next7DaysCount}
                        </span>
                        <span className="text-xs text-(--text-muted)">场</span>
                    </div>
                    <p className="text-xs text-(--text-muted) mt-1.5">
                        {metrics.next7DaysCount >= 4
                            ? '本周排期密集，注意留出复盘空档'
                            : '节奏适中，可搭配模拟面试热身'}
                    </p>
                </Card>

                <Card className="p-4 sm:p-5">
                    <div className="flex items-center justify-between text-xs text-(--text-muted) mb-2">
                        <span>已完成实战</span>
                        <CalendarCheck2 className="w-4 h-4 text-(--success)"/>
                    </div>
                    <div className="flex items-baseline gap-2">
                        <span className="font-mono text-2xl sm:text-3xl font-bold text-(--text) tabular-nums">
                            {metrics.completedCount}
                        </span>
                        <span className="text-xs text-(--text-muted)">场</span>
                    </div>
                    <p className="text-xs text-(--text-muted) mt-1.5 tabular-nums">
                        履约完成率 {metrics.completionRate}% · 共录入 {metrics.total} 场
                    </p>
                </Card>

                <Card className="p-4 sm:p-5">
                    <div className="flex items-center justify-between text-xs text-(--text-muted) mb-2">
                        <span>行程冲突状态</span>
                        <ShieldCheck
                            className={`w-4 h-4 ${
                                metrics.conflicts.length > 0 ? 'text-(--warning)' : 'text-(--success)'
                            }`}
                        />
                    </div>
                    <div className="flex items-baseline gap-2">
                        <span
                            className={`font-mono text-2xl sm:text-3xl font-bold tabular-nums ${
                                metrics.conflicts.length > 0 ? 'text-(--warning)' : 'text-(--text)'
                            }`}
                        >
                            {metrics.conflicts.length}
                        </span>
                        <span className="text-xs text-(--text-muted)">处冲突</span>
                    </div>
                    <p className="text-xs text-(--text-muted) mt-1.5">
                        {metrics.conflicts.length === 0
                            ? '各场次间隔 ≥ 60 分钟，排期顺畅'
                            : '存在相近场次，建议错峰协调'}
                    </p>
                </Card>
            </section>

            {/* 下一场面试备战焦点卡片 */}
            {spotlight && spotlightCountdown && (
                <Card variant="ai-highlight" className="p-4 sm:p-5">
                    <div className="flex flex-col lg:flex-row lg:items-center justify-between gap-4">
                        <div className="min-w-0 space-y-2">
                            <div className="flex flex-wrap items-center gap-2">
                                <Badge variant="ai">下一场待面</Badge>
                                <span
                                    className={`inline-flex items-center gap-1 px-2.5 py-0.5 rounded-full text-xs font-semibold font-mono tabular-nums ${
                                        spotlightCountdown.urgency === 'imminent'
                                            ? 'bg-(--danger-soft) text-(--danger)'
                                            : 'bg-(--info-soft) text-(--info)'
                                    }`}
                                >
                                    <Clock className="w-3 h-3"/>
                                    {spotlightCountdown.label}
                                </span>
                                <span className="text-xs text-(--text-muted) font-mono tabular-nums">
                                    {formatFullDateTime(spotlight.interviewTime)}
                                </span>
                            </div>

                            <div className="flex flex-wrap items-baseline gap-x-2.5 gap-y-1">
                                <h2 className="text-lg sm:text-xl font-bold text-(--text) tracking-tight">
                                    {spotlight.companyName}
                                </h2>
                                <span className="text-sm font-medium text-(--text-subtle)">
                                    {spotlight.position}
                                </span>
                                <span
                                    className="text-xs px-2 py-0.5 rounded-full bg-(--surface-sunken) border border-(--border) text-(--text-subtle)">
                                    第 {spotlight.roundNumber || 1} 轮 · {INTERVIEW_TYPE_META[spotlight.interviewType]?.label ?? '视频面试'}
                                </span>
                                {spotlight.interviewer && (
                                    <span className="inline-flex items-center gap-1 text-xs text-(--text-muted)">
                                        <User className="w-3.5 h-3.5"/>
                                        {spotlight.interviewer}
                                    </span>
                                )}
                            </div>
                        </div>

                        <div className="flex flex-wrap items-center gap-2 shrink-0">
                            {spotlight.meetingLink && (() => {
                                const safeUrl = getSafeMeetingUrl(spotlight.meetingLink);
                                return (
                                    <>
                                        {safeUrl && (
                                            <a
                                                href={safeUrl}
                                                target="_blank"
                                                rel="noopener noreferrer"
                                                className="ui-btn ui-btn--primary ui-btn--sm"
                                            >
                                                <ExternalLink className="w-3.5 h-3.5"/>
                                                进入会议
                                            </a>
                                        )}
                                        <Button
                                            variant="secondary"
                                            size="sm"
                                            onClick={() => handleCopySpotlightLink(spotlight.meetingLink!)}
                                        >
                                            {copiedSpotlightLink ? (
                                                <Check className="w-3.5 h-3.5 text-(--success)"/>
                                            ) : (
                                                <Copy className="w-3.5 h-3.5"/>
                                            )}
                                            {copiedSpotlightLink ? '已复制' : safeUrl ? '复制链接' : '复制会议信息'}
                                        </Button>
                                    </>
                                );
                            })()}
                            <Button
                                variant="secondary"
                                size="sm"
                                onClick={() => handlePrepareMock(spotlight)}
                            >
                                <Play className="w-3.5 h-3.5"/>
                                模拟热身
                            </Button>
                            <Button
                                variant="secondary"
                                size="sm"
                                onClick={() => downloadInterviewIcs(spotlight)}
                                title="导出 .ics 到系统日历（含提前 15 分钟提醒）"
                            >
                                <Download className="w-3.5 h-3.5"/>
                                导出日历
                            </Button>
                            <Button
                                variant="ghost"
                                size="sm"
                                onClick={() => handleInspect(spotlight)}
                            >
                                查看详情
                            </Button>
                        </div>
                    </div>
                </Card>
            )}

            {/* 主工作台：左 9 日历/议程 + 右 3 行程雷达 */}
            <div className="grid grid-cols-1 xl:grid-cols-12 gap-5 items-start">
                {/* 左侧主区 */}
                <div className="xl:col-span-9 space-y-4 min-w-0">
                    <Card className="p-4 sm:p-5 space-y-4">
                        <ScheduleHeader
                            view={view}
                            onViewChange={setView}
                            date={date}
                            onDateChange={setDate}
                            query={query}
                            onQueryChange={setQuery}
                            statusFilter={statusFilter}
                            onStatusFilterChange={setStatusFilter}
                            typeFilter={typeFilter}
                            onTypeFilterChange={setTypeFilter}
                            sortOrder={sortOrder}
                            onSortOrderToggle={() =>
                                setSortOrder((prev) => (prev === 'asc' ? 'desc' : 'asc'))
                            }
                            counts={{
                                all: metrics.total,
                                PENDING: metrics.pendingCount,
                                RESCHEDULED: metrics.rescheduledCount,
                                COMPLETED: metrics.completedCount,
                                CANCELLED: metrics.cancelledCount,
                            }}
                            filteredCount={filteredInterviews.length}
                            hasActiveFilters={hasActiveFilters}
                            onResetFilters={handleResetFilters}
                        />

                        {view === 'list' ? (
                            <ScheduleList
                                interviews={filteredInterviews}
                                totalCount={interviews.length}
                                hasActiveFilters={hasActiveFilters}
                                conflictedIds={conflictedIds}
                                onInspect={handleInspect}
                                onEdit={handleEditClick}
                                onDelete={handleDeleteRequest}
                                onStatusChange={handleStatusChange}
                                onPrepareMock={handlePrepareMock}
                                onResetFilters={handleResetFilters}
                                onOpenAiParse={handleOpenAiParse}
                                onOpenManualCreate={() => handleOpenManualCreate()}
                            />
                        ) : (
                            <div className="space-y-3">
                                <CalendarErrorBoundary>
                                    <ScheduleCalendar
                                        interviews={filteredInterviews}
                                        onSelectEvent={handleInspect}
                                        onSelectSlot={(slotDate) => handleOpenManualCreate(slotDate)}
                                        view={view as View}
                                        onViewChange={(next) =>
                                            setView(next as 'day' | 'week' | 'month')
                                        }
                                        date={date}
                                        onDateChange={setDate}
                                        onEventDrop={handleEventDrop}
                                    />
                                </CalendarErrorBoundary>

                                {/* 底部图例与操作提示 */}
                                <div
                                    className="flex flex-wrap items-center justify-between gap-2 pt-1 text-xs text-(--text-muted)">
                                    <div className="flex flex-wrap items-center gap-3">
                                        {(['PENDING', 'RESCHEDULED', 'COMPLETED', 'CANCELLED'] as InterviewStatus[]).map(
                                            (status) => (
                                                <span key={status} className="inline-flex items-center gap-1.5">
                                                    <span
                                                        className={`w-2 h-2 rounded-full ${INTERVIEW_STATUS_META[status].dotClass}`}
                                                    />
                                                    <span>{INTERVIEW_STATUS_META[status].label}</span>
                                                </span>
                                            )
                                        )}
                                    </div>
                                    <span className="text-[11px]">
                                        点击空白时段快速新建 · 拖拽日程卡片可直接调整时间
                                    </span>
                                </div>
                            </div>
                        )}
                    </Card>
                </div>

                {/* 右侧行程雷达辅栏 */}
                <aside className="xl:col-span-3 space-y-4 min-w-0">
                    {/* 近期日程队列 */}
                    <Card className="p-4 sm:p-5 space-y-3.5">
                        <div className="flex items-center justify-between gap-2">
                            <div className="flex items-center gap-2">
                                <CalendarIcon className="w-4 h-4 text-(--text)"/>
                                <h3 className="text-sm font-semibold text-(--text)">近期排期</h3>
                            </div>
                            <span className="font-mono text-xs tabular-nums text-(--text-muted)">
                                {upcomingQueue.length} 场
                            </span>
                        </div>

                        {upcomingQueue.length === 0 ? (
                            <div
                                className="rounded-xl bg-(--surface-sunken) border border-(--border) p-4 text-center space-y-2">
                                <p className="text-xs text-(--text-muted)">
                                    暂无即将到来的面试安排
                                </p>
                                <Button
                                    variant="secondary"
                                    size="sm"
                                    onClick={handleOpenAiParse}
                                >
                                    粘贴邀约快速添加
                                </Button>
                            </div>
                        ) : (
                            <div className="space-y-2">
                                {upcomingQueue.map((item) => {
                                    const meta = INTERVIEW_STATUS_META[item.status];
                                    const isConflict = conflictedIds.has(item.id);
                                    return (
                                        <button
                                            key={item.id}
                                            type="button"
                                            onClick={() => handleJumpToSchedule(item)}
                                            className={`w-full text-left p-3 rounded-xl border transition-all cursor-pointer hover:border-(--border-color-strong) hover:bg-(--surface-sunken) ${
                                                isConflict
                                                    ? 'border-(--warning) bg-(--warning-soft)'
                                                    : 'border-(--border) bg-(--surface)'
                                            }`}
                                        >
                                            <div className="flex items-center justify-between gap-2 mb-1">
                                                <span
                                                    className="inline-flex items-center gap-1.5 text-[11px] font-mono tabular-nums text-(--text-muted)">
                                                    <span className={`w-1.5 h-1.5 rounded-full ${meta.dotClass}`}/>
                                                    {formatDateShort(item.interviewTime)} · {formatTimeHHmm(item.interviewTime)}
                                                </span>
                                                <span className="text-[10px] font-medium text-(--text-muted)">
                                                    第{item.roundNumber || 1}轮
                                                </span>
                                            </div>
                                            <div className="text-xs font-semibold text-(--text) truncate">
                                                {item.companyName}
                                            </div>
                                            <div className="flex items-center justify-between gap-2 mt-0.5">
                                                <span className="text-[11px] text-(--text-subtle) truncate">
                                                    {item.position}
                                                </span>
                                                {item.meetingLink && (
                                                    <Video className="w-3 h-3 text-(--info) shrink-0"/>
                                                )}
                                            </div>
                                        </button>
                                    );
                                })}
                            </div>
                        )}

                        {view !== 'list' && interviews.length > 0 && (
                            <button
                                type="button"
                                onClick={() => setView('list')}
                                className="w-full pt-2 border-t border-(--border) flex items-center justify-between text-xs font-medium text-(--text-subtle) hover:text-(--text) transition-colors cursor-pointer"
                            >
                                <span>查看全部议程列表</span>
                                <ArrowRight className="w-3.5 h-3.5"/>
                            </button>
                        )}
                    </Card>

                    {/* AI 邀约解析卡片 */}
                    <Card variant="ai-highlight" className="p-4 sm:p-5 space-y-3">
                        <div className="flex items-center gap-2">
                            <div
                                className="w-7 h-7 rounded-lg bg-(--primary) text-(--on-primary) flex items-center justify-center shrink-0">
                                <Sparkles className="w-3.5 h-3.5"/>
                            </div>
                            <div>
                                <h3 className="text-sm font-semibold text-(--text)">AI 邀约速录</h3>
                                <p className="text-[11px] text-(--text-muted)">飞书 / 腾讯会议 / Zoom / 邮件</p>
                            </div>
                        </div>
                        <p className="text-xs text-(--text-subtle) leading-relaxed">
                            无需手动逐条填表，复制面试邀约通知粘贴即可自动提取公司、时间、轮次与入会链接。
                        </p>
                        <Button
                            variant="primary"
                            size="sm"
                            fullWidth
                            onClick={handleOpenAiParse}
                        >
                            <Sparkles className="w-3.5 h-3.5"/>
                            粘贴邀约文本解析
                        </Button>
                    </Card>

                    {/* 备战闭环快捷入口 */}
                    <Card className="p-4 sm:p-5 space-y-2.5">
                        <h3 className="text-xs font-semibold uppercase tracking-wider text-(--text-muted)">
                            面试备战联动
                        </h3>
                        <button
                            type="button"
                            onClick={() => navigate('/interview-hub')}
                            className="w-full flex items-center justify-between gap-2 p-2.5 rounded-xl border border-(--border) bg-(--surface) hover:bg-(--surface-sunken) transition-colors text-left cursor-pointer"
                        >
                            <div className="flex items-center gap-2.5 min-w-0">
                                <Mic className="w-4 h-4 text-(--text) shrink-0"/>
                                <div className="min-w-0">
                                    <div className="text-xs font-semibold text-(--text)">模拟面试热身</div>
                                    <div className="text-[11px] text-(--text-muted) truncate">
                                        按岗位 JD 定制语音 / 文字演练
                                    </div>
                                </div>
                            </div>
                            <ArrowRight className="w-3.5 h-3.5 text-(--text-muted) shrink-0"/>
                        </button>
                        <button
                            type="button"
                            onClick={() => navigate('/interviews')}
                            className="w-full flex items-center justify-between gap-2 p-2.5 rounded-xl border border-(--border) bg-(--surface) hover:bg-(--surface-sunken) transition-colors text-left cursor-pointer"
                        >
                            <div className="flex items-center gap-2.5 min-w-0">
                                <ClipboardCheck className="w-4 h-4 text-(--text) shrink-0"/>
                                <div className="min-w-0">
                                    <div className="text-xs font-semibold text-(--text)">历史面试复盘</div>
                                    <div className="text-[11px] text-(--text-muted) truncate">
                                        考前回顾薄弱题与参考答案
                                    </div>
                                </div>
                            </div>
                            <ArrowRight className="w-3.5 h-3.5 text-(--text-muted) shrink-0"/>
                        </button>
                    </Card>
                </aside>
            </div>

            {/* 详情预览弹窗 */}
            <ScheduleDetailModal
                interview={inspectingInterview}
                isConflicted={inspectingInterview ? conflictedIds.has(inspectingInterview.id) : false}
                onClose={() => setInspectingId(null)}
                onEdit={handleEditClick}
                onDelete={handleDeleteRequest}
                onStatusChange={handleStatusChange}
                onPrepareMock={handlePrepareMock}
            />

            {/* 新建 / AI 解析 / 编辑弹窗 */}
            <InterviewFormModal
                isOpen={isFormOpen}
                onClose={() => {
                    setIsFormOpen(false);
                    setEditingInterview(null);
                    setFormInitialTime(undefined);
                }}
                onSubmit={handleFormSubmit}
                onDelete={handleDeleteRequest}
                initialData={editingInterview || undefined}
                initialModeTab={formInitialTab}
                initialTime={formInitialTime}
                mode={formMode}
            />

            {/* 删除确认对话框 */}
            <ConfirmDialog
                open={deleteTargetId !== null}
                title="确认删除该面试日程"
                message="删除后该场次将从日历和议程列表中永久移除，无法撤销。"
                confirmText="确认删除"
                confirmVariant="danger"
                loading={deleting}
                onConfirm={handleConfirmDelete}
                onCancel={() => {
                    if (!deleting) setDeleteTargetId(null);
                }}
            />
        </div>
    );
};

export default InterviewSchedulePage;
