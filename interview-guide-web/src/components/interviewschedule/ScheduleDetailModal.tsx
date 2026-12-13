import React, {useState} from 'react';
import {
    Building2,
    Calendar,
    Check,
    Copy,
    Download,
    Edit2,
    ExternalLink,
    FileText,
    Layers,
    Phone,
    Play,
    Trash2,
    User,
    Video,
} from 'lucide-react';
import type {InterviewSchedule, InterviewStatus} from '../../types/interviewSchedule';
import {
    downloadInterviewIcs,
    formatFullDateTime,
    formatRelativeCountdown,
    getSafeMeetingUrl,
    INTERVIEW_STATUS_META,
    INTERVIEW_TYPE_META,
} from '../../pages/interviewSchedule';
import {Badge, Button, Modal} from '../ui';

interface ScheduleDetailModalProps {
    interview: InterviewSchedule | null;
    isConflicted?: boolean;
    onClose: () => void;
    onEdit: (interview: InterviewSchedule) => void;
    onDelete: (id: number) => void;
    onStatusChange: (id: number, status: InterviewStatus) => Promise<void>;
    onPrepareMock: (interview: InterviewSchedule) => void;
}

const ALL_STATUSES: InterviewStatus[] = ['PENDING', 'RESCHEDULED', 'COMPLETED', 'CANCELLED'];

function renderTypeIcon(type: InterviewSchedule['interviewType']) {
    if (type === 'ONSITE') return <Building2 className="w-4 h-4 text-(--text-muted)"/>;
    if (type === 'PHONE') return <Phone className="w-4 h-4 text-(--text-muted)"/>;
    return <Video className="w-4 h-4 text-(--text-muted)"/>;
}

export const ScheduleDetailModal: React.FC<ScheduleDetailModalProps> = ({
                                                                            interview,
                                                                            isConflicted = false,
                                                                            onClose,
                                                                            onEdit,
                                                                            onDelete,
                                                                            onStatusChange,
                                                                            onPrepareMock,
                                                                        }) => {
    const [copied, setCopied] = useState(false);
    const [updatingStatus, setUpdatingStatus] = useState<InterviewStatus | null>(null);

    if (!interview) return null;

    const statusMeta = INTERVIEW_STATUS_META[interview.status] ?? INTERVIEW_STATUS_META.PENDING;
    const typeMeta = INTERVIEW_TYPE_META[interview.interviewType] ?? INTERVIEW_TYPE_META.VIDEO;
    const countdown = formatRelativeCountdown(interview.interviewTime);
    const isActive = interview.status === 'PENDING' || interview.status === 'RESCHEDULED';
    const safeMeetingUrl = getSafeMeetingUrl(interview.meetingLink);

    const handleCopyLink = async () => {
        if (!interview.meetingLink) return;
        try {
            await navigator.clipboard.writeText(interview.meetingLink);
            setCopied(true);
            window.setTimeout(() => setCopied(false), 1800);
        } catch {
            // ignore clipboard failure
        }
    };

    const handleStatusSelect = async (nextStatus: InterviewStatus) => {
        if (nextStatus === interview.status || updatingStatus) return;
        setUpdatingStatus(nextStatus);
        try {
            await onStatusChange(interview.id, nextStatus);
        } finally {
            setUpdatingStatus(null);
        }
    };

    return (
        <Modal
            open={Boolean(interview)}
            onClose={onClose}
            title={interview.companyName}
            description={`${interview.position} · 第 ${interview.roundNumber || 1} 轮`}
            maxWidthClassName="max-w-xl"
            footer={
                <div className="flex items-center justify-between w-full gap-2">
                    <Button
                        variant="danger"
                        size="sm"
                        onClick={() => onDelete(interview.id)}
                    >
                        <Trash2 className="w-3.5 h-3.5"/>
                        删除
                    </Button>
                    <div className="flex items-center gap-2 flex-wrap justify-end">
                        <Button
                            variant="ghost"
                            size="sm"
                            onClick={() => downloadInterviewIcs(interview)}
                            title="导出 .ics 文件导入手机或系统日历"
                        >
                            <Download className="w-3.5 h-3.5"/>
                            导出日历
                        </Button>
                        <Button
                            variant="secondary"
                            size="sm"
                            onClick={() => onEdit(interview)}
                        >
                            <Edit2 className="w-3.5 h-3.5"/>
                            编辑详情
                        </Button>
                        {isActive && (
                            <Button
                                variant="primary"
                                size="sm"
                                onClick={() => onPrepareMock(interview)}
                            >
                                <Play className="w-3.5 h-3.5"/>
                                去模拟面试热身
                            </Button>
                        )}
                    </div>
                </div>
            }
        >
            <div className="space-y-5">
                {/* 状态与倒计时横条 */}
                <div
                    className="flex flex-wrap items-center justify-between gap-2 p-3.5 rounded-xl bg-(--surface-sunken) border border-(--border)">
                    <div className="flex items-center gap-2">
                        <Badge variant={statusMeta.badgeVariant}>
                            <span className={`w-1.5 h-1.5 rounded-full ${statusMeta.dotClass}`}/>
                            {statusMeta.label}
                        </Badge>
                        {isConflicted && <Badge variant="warning">存在相近场次冲突</Badge>}
                    </div>
                    {isActive && (
                        <span className="font-mono text-xs font-semibold tabular-nums text-(--text)">
                            {countdown.label}
                        </span>
                    )}
                </div>

                {/* 核心字段网格 */}
                <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
                    <div className="p-3.5 rounded-xl border border-(--border) bg-(--surface)">
                        <div className="flex items-center gap-1.5 text-[11px] font-medium text-(--text-muted) mb-1">
                            <Calendar className="w-3.5 h-3.5"/>
                            面试时间
                        </div>
                        <div className="text-sm font-semibold text-(--text) tabular-nums">
                            {formatFullDateTime(interview.interviewTime)}
                        </div>
                    </div>

                    <div className="p-3.5 rounded-xl border border-(--border) bg-(--surface)">
                        <div className="flex items-center gap-1.5 text-[11px] font-medium text-(--text-muted) mb-1">
                            {renderTypeIcon(interview.interviewType)}
                            面试形式与轮次
                        </div>
                        <div className="text-sm font-semibold text-(--text) flex items-center gap-2">
                            <span>{typeMeta.label}</span>
                            <span className="text-(--border)">|</span>
                            <span className="inline-flex items-center gap-1 text-(--text-subtle)">
                                <Layers className="w-3.5 h-3.5"/>第 {interview.roundNumber || 1} 轮
                            </span>
                        </div>
                    </div>

                    {interview.interviewer && (
                        <div className="p-3.5 rounded-xl border border-(--border) bg-(--surface) sm:col-span-2">
                            <div className="flex items-center gap-1.5 text-[11px] font-medium text-(--text-muted) mb-1">
                                <User className="w-3.5 h-3.5"/>
                                面试官
                            </div>
                            <div className="text-sm font-medium text-(--text)">{interview.interviewer}</div>
                        </div>
                    )}
                </div>

                {/* 会议链接 / 会议号卡片 */}
                {interview.meetingLink && (
                    <div className="p-3.5 rounded-xl border border-(--border) bg-(--surface) space-y-2.5">
                        <div className="flex items-center justify-between gap-2">
                            <span className="text-xs font-semibold text-(--text)">
                                {safeMeetingUrl ? '会议链接' : '会议信息'}
                            </span>
                            <div className="flex items-center gap-1.5">
                                <button
                                    type="button"
                                    onClick={handleCopyLink}
                                    className="inline-flex items-center gap-1 px-2.5 py-1 rounded-full text-xs font-medium bg-(--surface-sunken) text-(--text-subtle) hover:text-(--text) transition-colors cursor-pointer"
                                >
                                    {copied ? (
                                        <>
                                            <Check className="w-3.5 h-3.5 text-(--success)"/>
                                            已复制
                                        </>
                                    ) : (
                                        <>
                                            <Copy className="w-3.5 h-3.5"/>
                                            {safeMeetingUrl ? '复制链接' : '复制信息'}
                                        </>
                                    )}
                                </button>
                                {safeMeetingUrl && (
                                    <a
                                        href={safeMeetingUrl}
                                        target="_blank"
                                        rel="noopener noreferrer"
                                        className="inline-flex items-center gap-1 px-2.5 py-1 rounded-full text-xs font-medium bg-(--primary) text-(--on-primary) hover:bg-(--primary-hover) transition-colors"
                                    >
                                        <ExternalLink className="w-3.5 h-3.5"/>
                                        进入会议
                                    </a>
                                )}
                            </div>
                        </div>
                        <p className="text-xs font-mono text-(--text-muted) break-all">
                            {interview.meetingLink}
                        </p>
                    </div>
                )}

                {/* 备注 */}
                {interview.notes && (
                    <div className="p-3.5 rounded-xl border border-(--border) bg-(--surface) space-y-1.5">
                        <div className="flex items-center gap-1.5 text-xs font-semibold text-(--text)">
                            <FileText className="w-3.5 h-3.5 text-(--text-muted)"/>
                            备忘与注意事项
                        </div>
                        <p className="text-xs text-(--text-subtle) whitespace-pre-wrap leading-relaxed">
                            {interview.notes}
                        </p>
                    </div>
                )}

                {/* 快速切换状态 */}
                <div className="space-y-2">
                    <div className="text-xs font-semibold text-(--text-muted)">快速更新状态</div>
                    <div className="grid grid-cols-2 sm:grid-cols-4 gap-2">
                        {ALL_STATUSES.map((status) => {
                            const meta = INTERVIEW_STATUS_META[status];
                            const active = interview.status === status;
                            const isLoading = updatingStatus === status;
                            return (
                                <button
                                    key={status}
                                    type="button"
                                    disabled={updatingStatus !== null}
                                    onClick={() => handleStatusSelect(status)}
                                    className={`flex items-center justify-center gap-1.5 px-3 py-2 rounded-xl text-xs font-medium border transition-all cursor-pointer disabled:opacity-60 ${
                                        active
                                            ? 'border-(--text) bg-(--primary) text-(--on-primary)'
                                            : 'border-(--border) bg-(--surface) text-(--text-subtle) hover:text-(--text) hover:bg-(--surface-sunken)'
                                    }`}
                                >
                                    <span
                                        className={`w-1.5 h-1.5 rounded-full ${
                                            active ? 'bg-(--on-primary)' : meta.dotClass
                                        }`}
                                    />
                                    <span>{isLoading ? '更新中...' : meta.label}</span>
                                </button>
                            );
                        })}
                    </div>
                </div>
            </div>
        </Modal>
    );
};
