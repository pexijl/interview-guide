import React from 'react';
import {
    ArrowUpDown,
    CalendarDays,
    CalendarRange,
    ChevronLeft,
    ChevronRight,
    Clock,
    LayoutGrid,
    List,
    Search,
    X,
} from 'lucide-react';
import type {InterviewStatus, InterviewType} from '../../types/interviewSchedule';
import {
    buildCalendarRangeLabel,
    type ScheduleSortOrder,
    type ScheduleStatusFilter,
    type ScheduleTypeFilter,
    type ScheduleView,
} from '../../pages/interviewSchedule';
import {Button} from '../ui';

interface ScheduleHeaderProps {
    view: ScheduleView;
    onViewChange: (view: ScheduleView) => void;
    date: Date;
    onDateChange: (date: Date) => void;
    query: string;
    onQueryChange: (value: string) => void;
    statusFilter: ScheduleStatusFilter;
    onStatusFilterChange: (value: ScheduleStatusFilter) => void;
    typeFilter: ScheduleTypeFilter;
    onTypeFilterChange: (value: ScheduleTypeFilter) => void;
    sortOrder: ScheduleSortOrder;
    onSortOrderToggle: () => void;
    counts: {
        all: number;
        PENDING: number;
        RESCHEDULED: number;
        COMPLETED: number;
        CANCELLED: number;
    };
    filteredCount: number;
    hasActiveFilters: boolean;
    onResetFilters: () => void;
}

const VIEW_OPTIONS: { key: ScheduleView; label: string; icon: React.ComponentType<{ className?: string }> }[] = [
    {key: 'week', label: '周视图', icon: CalendarRange},
    {key: 'month', label: '月视图', icon: LayoutGrid},
    {key: 'day', label: '日视图', icon: CalendarDays},
    {key: 'list', label: '议程列表', icon: List},
];

const STATUS_PILLS: { value: ScheduleStatusFilter; label: string }[] = [
    {value: 'ALL', label: '全部'},
    {value: 'PENDING', label: '待面试'},
    {value: 'RESCHEDULED', label: '已改期'},
    {value: 'COMPLETED', label: '已完成'},
    {value: 'CANCELLED', label: '已取消'},
];

const TYPE_OPTIONS: { value: ScheduleTypeFilter; label: string }[] = [
    {value: 'ALL', label: '全部形式'},
    {value: 'VIDEO', label: '视频面试'},
    {value: 'ONSITE', label: '现场面试'},
    {value: 'PHONE', label: '电话面试'},
];

export const ScheduleHeader: React.FC<ScheduleHeaderProps> = ({
                                                                  view,
                                                                  onViewChange,
                                                                  date,
                                                                  onDateChange,
                                                                  query,
                                                                  onQueryChange,
                                                                  statusFilter,
                                                                  onStatusFilterChange,
                                                                  typeFilter,
                                                                  onTypeFilterChange,
                                                                  sortOrder,
                                                                  onSortOrderToggle,
                                                                  counts,
                                                                  filteredCount,
                                                                  hasActiveFilters,
                                                                  onResetFilters,
                                                              }) => {
    const handlePrevious = () => {
        const nextDate = new Date(date);
        if (view === 'day') nextDate.setDate(nextDate.getDate() - 1);
        else if (view === 'week') nextDate.setDate(nextDate.getDate() - 7);
        else if (view === 'month') nextDate.setMonth(nextDate.getMonth() - 1);
        onDateChange(nextDate);
    };

    const handleNext = () => {
        const nextDate = new Date(date);
        if (view === 'day') nextDate.setDate(nextDate.getDate() + 1);
        else if (view === 'week') nextDate.setDate(nextDate.getDate() + 7);
        else if (view === 'month') nextDate.setMonth(nextDate.getMonth() + 1);
        onDateChange(nextDate);
    };

    const handleToday = () => {
        onDateChange(new Date());
    };

    const rangeLabel = buildCalendarRangeLabel(date, view);

    const getStatusCount = (status: ScheduleStatusFilter): number => {
        if (status === 'ALL') return counts.all;
        return counts[status as InterviewStatus];
    };

    return (
        <div className="space-y-3.5">
            {/* 第一行：日期导航 + 视图切换 */}
            <div className="flex flex-col lg:flex-row lg:items-center lg:justify-between gap-3">
                <div className="flex flex-wrap items-center gap-2.5 min-w-0">
                    {view !== 'list' ? (
                        <>
                            <div
                                className="inline-flex items-center rounded-full border border-(--border) bg-(--surface) p-0.5">
                                <button
                                    type="button"
                                    onClick={handlePrevious}
                                    aria-label="上一时间段"
                                    className="w-8 h-8 rounded-full flex items-center justify-center text-(--text-subtle) hover:text-(--text) hover:bg-(--surface-sunken) transition-colors cursor-pointer"
                                >
                                    <ChevronLeft className="w-4 h-4"/>
                                </button>
                                <button
                                    type="button"
                                    onClick={handleToday}
                                    className="px-3 h-8 rounded-full text-xs font-semibold text-(--text) hover:bg-(--surface-sunken) transition-colors cursor-pointer"
                                >
                                    今天
                                </button>
                                <button
                                    type="button"
                                    onClick={handleNext}
                                    aria-label="下一时间段"
                                    className="w-8 h-8 rounded-full flex items-center justify-center text-(--text-subtle) hover:text-(--text) hover:bg-(--surface-sunken) transition-colors cursor-pointer"
                                >
                                    <ChevronRight className="w-4 h-4"/>
                                </button>
                            </div>
                            <h2 className="text-base sm:text-lg font-semibold text-(--text) tracking-tight tabular-nums">
                                {rangeLabel}
                            </h2>
                        </>
                    ) : (
                        <div className="flex items-center gap-2">
                            <Clock className="w-4 h-4 text-(--text-muted)"/>
                            <h2 className="text-base sm:text-lg font-semibold text-(--text) tracking-tight">
                                {rangeLabel}
                            </h2>
                            <span
                                className="text-xs font-mono tabular-nums text-(--text-muted) px-2 py-0.5 rounded-full bg-(--surface-sunken) border border-(--border)">
                                {filteredCount} 场
                            </span>
                        </div>
                    )}
                </div>

                {/* 视图切换 */}
                <div
                    role="tablist"
                    aria-label="日程视图切换"
                    className="inline-flex items-center p-1 rounded-full bg-(--surface-sunken) border border-(--border) self-start lg:self-auto overflow-x-auto max-w-full"
                >
                    {VIEW_OPTIONS.map(({key, label, icon: Icon}) => {
                        const active = view === key;
                        return (
                            <button
                                key={key}
                                type="button"
                                role="tab"
                                aria-selected={active}
                                onClick={() => onViewChange(key)}
                                className={`inline-flex items-center gap-1.5 px-3 py-1.5 rounded-full text-xs font-semibold transition-all whitespace-nowrap cursor-pointer ${
                                    active
                                        ? 'bg-(--surface) text-(--text) shadow-(--shadow-xs)'
                                        : 'text-(--text-subtle) hover:text-(--text)'
                                }`}
                            >
                                <Icon className="w-3.5 h-3.5"/>
                                {label}
                            </button>
                        );
                    })}
                </div>
            </div>

            {/* 第二行：状态筛选 + 搜索 + 形式筛选 */}
            <div className="flex flex-col gap-2.5 pt-3 border-t border-(--border)">
                <div className="flex flex-wrap items-center justify-between gap-2.5">
                    {/* 状态 Pills */}
                    <div className="flex items-center gap-1.5 overflow-x-auto pb-0.5 max-w-full">
                        {STATUS_PILLS.map((pill) => {
                            const active = statusFilter === pill.value;
                            const count = getStatusCount(pill.value);
                            return (
                                <button
                                    key={pill.value}
                                    type="button"
                                    onClick={() => onStatusFilterChange(pill.value)}
                                    className={`inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full text-xs font-medium border transition-colors whitespace-nowrap shrink-0 cursor-pointer ${
                                        active
                                            ? 'bg-(--primary) text-(--on-primary) border-(--primary)'
                                            : 'bg-(--surface) text-(--text-subtle) border-(--border) hover:text-(--text) hover:bg-(--surface-sunken)'
                                    }`}
                                >
                                    <span>{pill.label}</span>
                                    <span
                                        className={`font-mono text-[11px] tabular-nums ${
                                            active ? 'opacity-80' : 'text-(--text-muted)'
                                        }`}
                                    >
                                        {count}
                                    </span>
                                </button>
                            );
                        })}
                    </div>

                    {/* 搜索、形式与排序 */}
                    <div className="flex flex-wrap items-center gap-2 w-full sm:w-auto">
                        <div className="relative w-full sm:w-48">
                            <Search
                                className="w-3.5 h-3.5 text-(--text-muted) absolute left-3 top-1/2 -translate-y-1/2 pointer-events-none"/>
                            <input
                                type="text"
                                value={query}
                                onChange={(e) => onQueryChange(e.target.value)}
                                placeholder="搜索公司、岗位、面试官..."
                                aria-label="搜索面试日程"
                                className="w-full h-8 pl-8 pr-7 rounded-full text-xs bg-(--surface) border border-(--border) text-(--text) placeholder:text-(--text-muted) focus:outline-none focus:border-(--text) transition-colors"
                            />
                            {query && (
                                <button
                                    type="button"
                                    onClick={() => onQueryChange('')}
                                    aria-label="清空搜索"
                                    className="absolute right-2 top-1/2 -translate-y-1/2 p-0.5 rounded-full text-(--text-muted) hover:text-(--text) hover:bg-(--surface-sunken) cursor-pointer"
                                >
                                    <X className="w-3 h-3"/>
                                </button>
                            )}
                        </div>

                        <select
                            value={typeFilter}
                            onChange={(e) => onTypeFilterChange(e.target.value as InterviewType | 'ALL')}
                            aria-label="按面试形式筛选"
                            className="h-8 px-3 rounded-full text-xs font-medium bg-(--surface) border border-(--border) text-(--text-subtle) focus:outline-none focus:border-(--text) cursor-pointer shrink-0"
                        >
                            {TYPE_OPTIONS.map((option) => (
                                <option key={option.value} value={option.value}>
                                    {option.label}
                                </option>
                            ))}
                        </select>

                        {view === 'list' && (
                            <button
                                type="button"
                                onClick={onSortOrderToggle}
                                className="inline-flex items-center gap-1.5 h-8 px-3 rounded-full text-xs font-medium bg-(--surface) border border-(--border) text-(--text-subtle) hover:text-(--text) hover:bg-(--surface-sunken) transition-colors whitespace-nowrap shrink-0 cursor-pointer"
                                title="切换时间排序方向"
                            >
                                <ArrowUpDown className="w-3.5 h-3.5"/>
                                {sortOrder === 'asc' ? '由近及远' : '由远及近'}
                            </button>
                        )}

                        {hasActiveFilters && (
                            <Button variant="ghost" size="sm" onClick={onResetFilters}>
                                重置筛选
                            </Button>
                        )}
                    </div>
                </div>
            </div>
        </div>
    );
};
