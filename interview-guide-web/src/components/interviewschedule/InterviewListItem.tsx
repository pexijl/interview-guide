import React, {useState} from 'react';
import {
    Building2,
    Check,
    CheckCircle2,
    Copy,
    Edit2,
    ExternalLink,
    Phone,
    Play,
    RotateCcw,
    Trash2,
    User,
    Video,
    XCircle,
} from 'lucide-react';
import type {InterviewSchedule, InterviewStatus} from '../../types/interviewSchedule';
import {
    formatDateShort,
    formatRelativeCountdown,
    formatTimeHHmm,
    getSafeMeetingUrl,
    INTERVIEW_STATUS_META,
    INTERVIEW_TYPE_META,
} from '../../pages/interviewSchedule';
import {Badge, Button} from '../ui';

interface InterviewListItemProps {
    interview: InterviewSchedule;
    onInspect: () => void;
    onEdit: () => void;
    onDelete: () => void;
    onStatusChange: (status: InterviewStatus) => void;
    onPrepareMock: () => void;
    isConflicted?: boolean;
}

function renderTypeIcon(type: InterviewSchedule['interviewType']) {
    if (type === 'ONSITE') return <Building2 className="w-3.5 h-3.5 shrink-0"/>;
    if (type === 'PHONE') return <Phone className="w-3.5 h-3.5 shrink-0"/>;
    return <Video className="w-3.5 h-3.5 shrink-0"/>;
}

export const InterviewListItem: React.FC<InterviewListItemProps> = ({
                                                                        interview,
                                                                        onInspect,
                                                                        onEdit,
                                                                        onDelete,
                                                                        onStatusChange,
                                                                        onPrepareMock,
                                                                        isConflicted = false,
                                                                    }) => {
    const [copied, setCopied] = useState(false);

    const statusMeta = INTERVIEW_STATUS_META[interview.status] ?? INTERVIEW_STATUS_META.PENDING;
    const typeMeta = INTERVIEW_TYPE_META[interview.interviewType] ?? INTERVIEW_TYPE_META.VIDEO;
    const countdown = formatRelativeCountdown(interview.interviewTime);
    const isActive = interview.status === 'PENDING' || interview.status === 'RESCHEDULED';

    const handleCopyLink = async (e: React.MouseEvent) => {
        e.stopPropagation();
        if (!interview.meetingLink) return;
        try {
            await navigator.clipboard.writeText(interview.meetingLink);
            setCopied(true);
            window.setTimeout(() => setCopied(false), 1800);
        } catch {
            // Clipboard may be unavailable in restricted contexts
        }
    };

    return (
        <div
            onClick={onInspect}
            role="button"
            tabIndex={0}
            onKeyDown={(e) => {
                if (e.key === 'Enter' || e.key === ' ') {
                    e.preventDefault();
                    onInspect();
                }
            }}
            className={`group rounded-lg border bg-(--surface) p-4 sm:p-5 transition-all cursor-pointer hover:border-(--border-color-strong) hover:shadow-(--shadow-sm) ${
                isConflicted ? 'border-(--warning)' : 'border-(--border)'
            } ${interview.status === 'CANCELLED' ? 'opacity-75' : ''}`}
        >
            <div className="flex flex-col sm:flex-row sm:items-start gap-4">
                {/* 左侧时间锚点块 */}
                <div
                    className="flex sm:flex-col items-center sm:items-start justify-between sm:justify-start gap-2 sm:w-32 shrink-0 sm:border-r sm:border-(--border) sm:pr-4">
                    <div>
                        <div className="font-mono text-lg sm:text-xl font-bold text-(--text) tabular-nums leading-none">
                            {formatTimeHHmm(interview.interviewTime)}
                        </div>
                        <div className="text-xs text-(--text-muted) mt-1 font-medium">
                            {formatDateShort(interview.interviewTime)}
                        </div>
                    </div>

                    {isActive && (
                        <span
                            className={`inline-flex items-center gap-1 px-2 py-0.5 rounded-full text-[11px] font-medium ${
                                countdown.urgency === 'imminent'
                                    ? 'bg-(--danger-soft) text-(--danger)'
                                    : countdown.urgency === 'today'
                                        ? 'bg-(--info-soft) text-(--info)'
                                        : 'bg-(--surface-sunken) text-(--text-subtle)'
                            }`}
                        >
                            {countdown.label}
                        </span>
                    )}
                </div>

                {/* 中间主信息区 */}
                <div className="min-w-0 flex-1">
                    <div className="flex flex-wrap items-center gap-2 mb-1.5">
                        <Badge variant={statusMeta.badgeVariant}>
                            <span className={`w-1.5 h-1.5 rounded-full ${statusMeta.dotClass}`}/>
                            {statusMeta.label}
                        </Badge>
                        <span
                            className="inline-flex items-center px-2 py-0.5 rounded-full text-[11px] font-medium bg-(--surface-sunken) text-(--text-subtle) border border-(--border)">
                            第 {interview.roundNumber || 1} 轮
                        </span>
                        <span className="inline-flex items-center gap-1 text-xs text-(--text-muted)">
                            {renderTypeIcon(interview.interviewType)}
                            {typeMeta.label}
                        </span>
                        {isConflicted && (
                            <Badge variant="warning">行程临近冲突</Badge>
                        )}
                    </div>

                    <h3
                        className={`text-base font-semibold text-(--text) tracking-tight truncate ${
                            interview.status === 'CANCELLED' ? 'line-through text-(--text-muted)' : ''
                        }`}
                    >
                        {interview.companyName}
                        <span className="font-normal text-(--text-subtle)"> · {interview.position}</span>
                    </h3>

                    <div className="flex flex-wrap items-center gap-x-4 gap-y-1.5 mt-2 text-xs text-(--text-muted)">
                        {interview.interviewer && (
                            <span className="inline-flex items-center gap-1">
                                <User className="w-3.5 h-3.5"/>
                                面试官：{interview.interviewer}
                            </span>
                        )}
                        {interview.meetingLink && (() => {
                            const safeUrl = getSafeMeetingUrl(interview.meetingLink);
                            return (
                                <span className="inline-flex items-center gap-1.5">
                                    {safeUrl ? (
                                        <a
                                            href={safeUrl}
                                            target="_blank"
                                            rel="noopener noreferrer"
                                            onClick={(e) => e.stopPropagation()}
                                            className="inline-flex items-center gap-1 font-medium text-(--info) hover:underline"
                                        >
                                            <ExternalLink className="w-3.5 h-3.5"/>
                                            进入会议
                                        </a>
                                    ) : (
                                        <span className="font-mono text-[11px] text-(--text-subtle) max-w-44 truncate">
                                            {interview.meetingLink}
                                        </span>
                                    )}
                                    <button
                                        type="button"
                                        onClick={handleCopyLink}
                                        aria-label="复制会议信息"
                                        className="inline-flex items-center gap-1 px-1.5 py-0.5 rounded-md text-[11px] text-(--text-muted) hover:text-(--text) hover:bg-(--surface-sunken) transition-colors cursor-pointer"
                                    >
                                        {copied ? (
                                            <>
                                                <Check className="w-3 h-3 text-(--success)"/>
                                                已复制
                                            </>
                                        ) : (
                                            <>
                                                <Copy className="w-3 h-3"/>
                                                复制
                                            </>
                                        )}
                                    </button>
                                </span>
                            );
                        })()}
                    </div>

                    {interview.notes && (
                        <p className="text-xs text-(--text-subtle) mt-2.5 line-clamp-2 leading-relaxed bg-(--surface-sunken) rounded-lg px-3 py-2">
                            {interview.notes}
                        </p>
                    )}
                </div>

                {/* 右侧操作按钮 */}
                <div
                    className="flex flex-wrap sm:flex-col items-center sm:items-end justify-between sm:justify-start gap-2 pt-2 sm:pt-0 border-t sm:border-t-0 border-(--border) shrink-0"
                    onClick={(e) => e.stopPropagation()}
                >
                    <div className="flex items-center gap-1 shrink-0">
                        {isActive && (
                            <Button
                                variant="secondary"
                                size="sm"
                                onClick={onPrepareMock}
                            >
                                <Play className="w-3.5 h-3.5"/>
                                模拟热身
                            </Button>
                        )}
                        <button
                            type="button"
                            onClick={onEdit}
                            aria-label="编辑日程"
                            title="编辑日程"
                            className="p-2 rounded-full text-(--text-muted) hover:text-(--text) hover:bg-(--surface-sunken) transition-colors cursor-pointer"
                        >
                            <Edit2 className="w-4 h-4"/>
                        </button>
                        <button
                            type="button"
                            onClick={onDelete}
                            aria-label="删除日程"
                            title="删除日程"
                            className="p-2 rounded-full text-(--text-muted) hover:text-(--danger) hover:bg-(--danger-soft) transition-colors cursor-pointer"
                        >
                            <Trash2 className="w-4 h-4"/>
                        </button>
                    </div>

                    {/* 状态快捷动作 */}
                    <div className="flex items-center gap-1.5 shrink-0">
                        {isActive ? (
                            <>
                                <button
                                    type="button"
                                    onClick={() => onStatusChange('COMPLETED')}
                                    className="inline-flex items-center gap-1 px-2.5 py-1 rounded-full text-[11px] font-medium whitespace-nowrap bg-(--success-soft) text-(--success) hover:opacity-85 transition-opacity cursor-pointer"
                                >
                                    <CheckCircle2 className="w-3 h-3 shrink-0"/>
                                    标记完成
                                </button>
                                <button
                                    type="button"
                                    onClick={() => onStatusChange('CANCELLED')}
                                    className="inline-flex items-center gap-1 px-2.5 py-1 rounded-full text-[11px] font-medium whitespace-nowrap bg-(--surface-sunken) text-(--text-muted) hover:text-(--text) transition-colors cursor-pointer"
                                >
                                    <XCircle className="w-3 h-3 shrink-0"/>
                                    取消
                                </button>
                            </>
                        ) : (
                            <button
                                type="button"
                                onClick={() => onStatusChange('PENDING')}
                                className="inline-flex items-center gap-1 px-2.5 py-1 rounded-full text-[11px] font-medium whitespace-nowrap bg-(--surface-sunken) text-(--text-subtle) hover:text-(--text) transition-colors cursor-pointer"
                            >
                                <RotateCcw className="w-3 h-3 shrink-0"/>
                                恢复待面试
                            </button>
                        )}
                    </div>
                </div>
            </div>
        </div>
    );
};
