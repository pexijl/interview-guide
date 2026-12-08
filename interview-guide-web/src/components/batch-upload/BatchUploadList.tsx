import {AlertCircle, CheckCircle2, Clock3, FileText, Loader2, RefreshCw, X,} from 'lucide-react';

import {MAX_BATCH_FILES} from '../../utils/batchUpload';
import type {BatchUploadItem, BatchUploadStatus} from '../../types/batchUpload';
import {Badge, type BadgeVariant, Card, Input} from '../ui';

interface BatchUploadListProps {
    processLabel: string;
    customNamePlaceholder?: string;
    items: BatchUploadItem[];
    completedCount: number;
    failedCount: number;
    hasUploadActivity: boolean;
    retryingProcessId: number | null;
    onClear: () => void;
    onNameChange: (clientId: string, customName: string) => void;
    onRemove: (clientId: string) => void;
    onRetryUpload: (clientId: string) => void;
    onRetryProcessing: (clientId: string) => void;
}

function formatFileSize(bytes: number): string {
    if (bytes < 1024) return `${bytes} B`;
    if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
    return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
}

function StatusBadge({status, processLabel}: { status: BatchUploadStatus; processLabel: string }) {
    const map: Record<
        BatchUploadStatus,
        { variant: BadgeVariant; label: string; icon: typeof Clock3; spin?: boolean }
    > = {
        READY: {variant: 'neutral', label: '待提交', icon: Clock3},
        QUEUED: {variant: 'neutral', label: '等待上传', icon: Clock3},
        UPLOADING: {variant: 'info', label: '上传中', icon: Loader2, spin: true},
        PENDING: {variant: 'warning', label: `等待${processLabel}`, icon: Clock3},
        PROCESSING: {variant: 'ai', label: `${processLabel}中`, icon: Loader2, spin: true},
        COMPLETED: {variant: 'success', label: '已完成', icon: CheckCircle2},
        UPLOAD_FAILED: {variant: 'danger', label: '上传失败', icon: AlertCircle},
        PROCESS_FAILED: {variant: 'danger', label: `${processLabel}失败`, icon: AlertCircle},
    };
    const cfg = map[status];
    const Icon = cfg.icon;

    return (
        <Badge variant={cfg.variant}>
            <Icon className={`h-3.5 w-3.5 ${cfg.spin ? 'animate-spin' : ''}`}/>
            {cfg.label}
        </Badge>
    );
}

export default function BatchUploadList({
                                            processLabel,
                                            customNamePlaceholder,
                                            items,
                                            completedCount,
                                            failedCount,
                                            hasUploadActivity,
                                            retryingProcessId,
                                            onClear,
                                            onNameChange,
                                            onRemove,
                                            onRetryUpload,
                                            onRetryProcessing,
                                        }: BatchUploadListProps) {
    if (items.length === 0) return null;

    return (
        <Card padded={false} className="mt-6 overflow-hidden">
            <div
                className="flex flex-wrap items-center justify-between gap-3 border-b border-(--border) px-6 py-4">
                <div>
                    <h2 className="text-sm font-semibold text-(--text)">
                        上传队列（{items.length}/{MAX_BATCH_FILES}）
                    </h2>
                    <p className="mt-0.5 text-xs text-(--text-muted)" aria-live="polite">
                        已完成 {completedCount} 个{failedCount > 0 ? ` · 失败 ${failedCount} 个` : ''}
                    </p>
                </div>
                <button
                    type="button"
                    disabled={hasUploadActivity}
                    onClick={onClear}
                    className="text-xs font-medium text-(--text-muted) hover:text-(--danger) transition-colors disabled:opacity-40 cursor-pointer"
                >
                    清空列表
                </button>
            </div>

            <div className="divide-y divide-(--border)">
                {items.map((item) => {
                    const canEdit = item.status === 'READY' || item.status === 'UPLOAD_FAILED';
                    const retryCoolingDown = Boolean(item.retryAvailableAt);
                    return (
                        <div key={item.clientId} className="px-6 py-4">
                            <div className="flex flex-col gap-3 md:flex-row md:items-start">
                                <div className="flex min-w-0 flex-1 items-start gap-3">
                                    <div
                                        className="flex h-9 w-9 shrink-0 items-center justify-center rounded-sm bg-(--surface-sunken) border border-(--border) text-(--text-subtle)">
                                        <FileText className="h-4 w-4"/>
                                    </div>
                                    <div className="min-w-0 flex-1">
                                        <div className="flex flex-wrap items-center gap-2">
                                            <p className="max-w-full truncate text-sm font-medium text-(--text)">
                                                {item.file.name}
                                            </p>
                                            {item.duplicate && <Badge variant="neutral">已存在</Badge>}
                                        </div>
                                        <p className="mt-0.5 text-xs font-mono text-(--text-muted)">
                                            {formatFileSize(item.file.size)}
                                        </p>
                                        {customNamePlaceholder && (
                                            <Input
                                                type="text"
                                                value={item.customName}
                                                disabled={!canEdit}
                                                onChange={(e) => onNameChange(item.clientId, e.target.value)}
                                                placeholder={customNamePlaceholder}
                                                aria-label={`${item.file.name}的名称`}
                                                className="mt-2.5"
                                            />
                                        )}
                                    </div>
                                </div>

                                <div className="flex shrink-0 items-center justify-between gap-1.5 md:justify-end">
                                    <StatusBadge status={item.status} processLabel={processLabel}/>
                                    {item.status === 'UPLOAD_FAILED' && (
                                        <button
                                            type="button"
                                            disabled={retryCoolingDown}
                                            onClick={() => onRetryUpload(item.clientId)}
                                            title={retryCoolingDown ? '2 秒后可重试' : '重新上传'}
                                            className="p-1.5 rounded-full text-(--text-muted) hover:text-(--text) hover:bg-(--surface-sunken) disabled:opacity-40 cursor-pointer"
                                        >
                                            <RefreshCw className="h-4 w-4"/>
                                        </button>
                                    )}
                                    {item.status === 'PROCESS_FAILED' && item.entityId && (
                                        <button
                                            type="button"
                                            disabled={retryingProcessId !== null}
                                            onClick={() => onRetryProcessing(item.clientId)}
                                            title={`重新${processLabel}`}
                                            className="p-1.5 rounded-full text-(--text-muted) hover:text-(--text) hover:bg-(--surface-sunken) disabled:opacity-40 cursor-pointer"
                                        >
                                            <RefreshCw
                                                className={`h-4 w-4 ${retryingProcessId === item.entityId ? 'animate-spin' : ''}`}
                                            />
                                        </button>
                                    )}
                                    {canEdit && (
                                        <button
                                            type="button"
                                            onClick={() => onRemove(item.clientId)}
                                            title="移除文件"
                                            className="p-1.5 rounded-full text-(--text-muted) hover:text-(--danger) hover:bg-(--danger-soft) cursor-pointer"
                                        >
                                            <X className="h-4 w-4"/>
                                        </button>
                                    )}
                                </div>
                            </div>

                            {item.error && (
                                <div
                                    className="mt-3 flex items-start gap-2 rounded-sm bg-(--danger-soft) px-3 py-2 text-xs text-(--danger) md:ml-12">
                                    <AlertCircle className="mt-0.5 h-3.5 w-3.5 shrink-0"/>
                                    <span className="wrap-break-word">{item.error}</span>
                                </div>
                            )}
                        </div>
                    );
                })}
            </div>
        </Card>
    );
}
