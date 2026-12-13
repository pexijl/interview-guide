import React from 'react';
import {Building2, Phone, Video} from 'lucide-react';
import type {InterviewSchedule} from '../../types/interviewSchedule';
import {formatTimeHHmm, INTERVIEW_STATUS_META} from '../../pages/interviewSchedule';

interface InterviewEventProps {
    event: InterviewSchedule;
    compact?: boolean;
}

const STATUS_STYLE: Record<
    InterviewSchedule['status'],
    {
        container: string;
        bar: string;
        title: string;
        meta: string;
    }
> = {
    PENDING: {
        container:
            'bg-(--info-soft) border-[color-mix(in_srgb,var(--info)_28%,transparent)] hover:border-[color-mix(in_srgb,var(--info)_55%,transparent)]',
        bar: 'bg-(--info)',
        title: 'text-(--text)',
        meta: 'text-(--info)',
    },
    RESCHEDULED: {
        container:
            'bg-(--warning-soft) border-[color-mix(in_srgb,var(--warning)_28%,transparent)] hover:border-[color-mix(in_srgb,var(--warning)_55%,transparent)]',
        bar: 'bg-(--warning)',
        title: 'text-(--text)',
        meta: 'text-(--warning)',
    },
    COMPLETED: {
        container:
            'bg-(--success-soft) border-[color-mix(in_srgb,var(--success)_28%,transparent)] hover:border-[color-mix(in_srgb,var(--success)_55%,transparent)]',
        bar: 'bg-(--success)',
        title: 'text-(--text)',
        meta: 'text-(--success)',
    },
    CANCELLED: {
        container: 'bg-(--surface-sunken) border-(--border) opacity-70',
        bar: 'bg-(--text-disabled)',
        title: 'text-(--text-muted) line-through',
        meta: 'text-(--text-muted)',
    },
};

function renderTypeIcon(type: InterviewSchedule['interviewType']) {
    if (type === 'ONSITE') return <Building2 className="w-3 h-3 shrink-0"/>;
    if (type === 'PHONE') return <Phone className="w-3 h-3 shrink-0"/>;
    return <Video className="w-3 h-3 shrink-0"/>;
}

export const InterviewEvent: React.FC<InterviewEventProps> = ({event, compact = false}) => {
    const style = STATUS_STYLE[event.status] ?? STATUS_STYLE.PENDING;
    const timeLabel = formatTimeHHmm(event.interviewTime);

    if (compact) {
        return (
            <div
                className={`group relative flex items-center gap-1.5 px-2 py-1 rounded-md border transition-colors cursor-pointer ${style.container}`}
                title={`${timeLabel} ${event.companyName} · ${event.position}（${INTERVIEW_STATUS_META[event.status].label}）`}
            >
                <span className={`w-1.5 h-1.5 rounded-full shrink-0 ${style.bar}`}/>
                <span className="font-mono text-[10px] tabular-nums text-(--text-muted) shrink-0">
                    {timeLabel}
                </span>
                <span className={`text-[11px] font-semibold truncate ${style.title}`}>
                    {event.companyName}
                </span>
            </div>
        );
    }

    return (
        <div
            className={`relative h-full w-full flex overflow-hidden rounded-lg border shadow-(--shadow-xs) transition-all cursor-pointer ${style.container}`}
            title={`${timeLabel} ${event.companyName} · ${event.position} · 第${event.roundNumber}轮`}
        >
            <span className={`w-1 shrink-0 ${style.bar}`}/>
            <div className="min-w-0 flex-1 px-1.5 py-1 flex flex-col justify-between">
                <div className="min-w-0">
                    <div className={`flex items-center gap-1 text-[10px] font-medium leading-none ${style.meta}`}>
                        {renderTypeIcon(event.interviewType)}
                        <span className="font-mono tabular-nums">{timeLabel}</span>
                        <span className="opacity-75 truncate">· 第{event.roundNumber || 1}轮</span>
                    </div>
                    <div className={`text-xs font-semibold truncate leading-snug mt-0.5 ${style.title}`}>
                        {event.companyName}
                    </div>
                    <p className="text-[11px] text-(--text-subtle) truncate leading-tight">
                        {event.position}
                    </p>
                </div>
            </div>
        </div>
    );
};
