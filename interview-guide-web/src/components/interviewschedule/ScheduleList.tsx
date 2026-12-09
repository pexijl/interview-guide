import React, {useMemo} from 'react';
import {CalendarPlus, Clock, History, SearchX, Sparkles} from 'lucide-react';
import type {InterviewSchedule, InterviewStatus} from '../../types/interviewSchedule';
import {groupSchedulesForAgenda} from '../../pages/interviewSchedule';
import {Button, Card} from '../ui';
import {InterviewListItem} from './InterviewListItem';

interface ScheduleListProps {
    interviews: InterviewSchedule[];
    totalCount: number;
    hasActiveFilters: boolean;
    conflictedIds: Set<number>;
    onInspect: (interview: InterviewSchedule) => void;
    onEdit: (interview: InterviewSchedule) => void;
    onDelete: (id: number) => void;
    onStatusChange: (id: number, status: InterviewStatus) => void;
    onPrepareMock: (interview: InterviewSchedule) => void;
    onResetFilters: () => void;
    onOpenAiParse: () => void;
    onOpenManualCreate: () => void;
}

export const ScheduleList: React.FC<ScheduleListProps> = ({
                                                              interviews = [],
                                                              totalCount,
                                                              hasActiveFilters,
                                                              conflictedIds,
                                                              onInspect,
                                                              onEdit,
                                                              onDelete,
                                                              onStatusChange,
                                                              onPrepareMock,
                                                              onResetFilters,
                                                              onOpenAiParse,
                                                              onOpenManualCreate,
                                                          }) => {
    const groups = useMemo(() => groupSchedulesForAgenda(interviews), [interviews]);

    if (totalCount === 0) {
        return (
            <Card className="py-12 px-6 text-center">
                <div
                    className="w-12 h-12 mx-auto mb-4 rounded-2xl bg-(--surface-sunken) border border-(--border) flex items-center justify-center text-(--text)">
                    <CalendarPlus className="w-6 h-6"/>
                </div>
                <h3 className="text-lg font-semibold text-(--text)">还没有安排任何面试日程</h3>
                <p className="text-sm text-(--text-muted) max-w-md mx-auto mt-1.5">
                    直接粘贴飞书、腾讯会议或邮件里的面试邀约，AI 自动抽取公司、时间与会议链接；也可以手动录入每一轮面试。
                </p>
                <div className="flex flex-wrap items-center justify-center gap-3 mt-6">
                    <Button
                        variant="ai"
                        onClick={onOpenAiParse}
                    >
                        <Sparkles className="w-4 h-4"/>
                        AI 解析面试邀约
                    </Button>
                    <Button
                        variant="secondary"
                        onClick={onOpenManualCreate}
                    >
                        <CalendarPlus className="w-4 h-4"/>
                        手动新建日程
                    </Button>
                </div>
            </Card>
        );
    }

    if (interviews.length === 0) {
        return (
            <Card className="py-12 px-6 text-center">
                <div
                    className="w-11 h-11 mx-auto mb-3 rounded-2xl bg-(--surface-sunken) border border-(--border) flex items-center justify-center text-(--text-muted)">
                    <SearchX className="w-5 h-5"/>
                </div>
                <h3 className="text-base font-semibold text-(--text)">没有匹配的面试日程</h3>
                <p className="text-xs text-(--text-muted) mt-1">
                    尝试调整关键词、状态或面试形式筛选条件。
                </p>
                {hasActiveFilters && (
                    <div className="mt-4">
                        <Button variant="secondary" size="sm" onClick={onResetFilters}>
                            清空全部筛选
                        </Button>
                    </div>
                )}
            </Card>
        );
    }

    const sections = [
        {
            key: 'today',
            title: '今日日程',
            icon: Clock,
            accent: 'text-(--info)',
            items: groups.today,
        },
        {
            key: 'upcoming',
            title: '即将到来',
            icon: CalendarPlus,
            accent: 'text-(--text)',
            items: groups.upcoming,
        },
        {
            key: 'past',
            title: '历史与归档',
            icon: History,
            accent: 'text-(--text-muted)',
            items: groups.past,
        },
    ].filter((section) => section.items.length > 0);

    return (
        <div className="space-y-6">
            {sections.map((section) => {
                const Icon = section.icon;
                return (
                    <section key={section.key} className="space-y-3">
                        <div className="flex items-center gap-2 px-1">
                            <Icon className={`w-4 h-4 ${section.accent}`}/>
                            <h3 className="text-sm font-semibold text-(--text)">{section.title}</h3>
                            <span
                                className="font-mono text-xs tabular-nums text-(--text-muted) px-2 py-0.5 rounded-full bg-(--surface-sunken) border border-(--border)">
                                {section.items.length}
                            </span>
                        </div>
                        <div className="space-y-3">
                            {section.items.map((interview) => (
                                <InterviewListItem
                                    key={interview.id}
                                    interview={interview}
                                    isConflicted={conflictedIds.has(interview.id)}
                                    onInspect={() => onInspect(interview)}
                                    onEdit={() => onEdit(interview)}
                                    onDelete={() => onDelete(interview.id)}
                                    onStatusChange={(status) => onStatusChange(interview.id, status)}
                                    onPrepareMock={() => onPrepareMock(interview)}
                                />
                            ))}
                        </div>
                    </section>
                );
            })}
        </div>
    );
};
