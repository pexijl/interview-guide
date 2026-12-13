import {AlertCircle, ArrowLeft, Upload} from 'lucide-react';

import BatchUploadDropzone from './BatchUploadDropzone';
import BatchUploadList from './BatchUploadList';
import {useBatchUpload} from '../../hooks/useBatchUpload';
import {MAX_BATCH_FILES, MAX_CONCURRENT_UPLOADS} from '../../utils/batchUpload';
import type {BatchUploadAdapter, FileUploadPolicy} from '../../types/batchUpload';
import {Button} from '../ui';

interface BatchUploadPageProps {
    entityLabel: string;
    policy: FileUploadPolicy;
    adapter: BatchUploadAdapter;
    customNamePlaceholder?: string;
    backLabel: string;
    onBack: () => void;
}

export default function BatchUploadPage({
                                            entityLabel,
                                            policy,
                                            adapter,
                                            customNamePlaceholder,
                                            backLabel,
                                            onBack,
                                        }: BatchUploadPageProps) {
    const batchUpload = useBatchUpload(adapter, policy);
    const processLabel = adapter.processLabel;

    return (
        <div className="mx-auto max-w-(--container-reading) py-6 space-y-6">
            <header className="space-y-1.5">
                <button
                    type="button"
                    onClick={onBack}
                    disabled={batchUpload.hasUploadActivity}
                    className="inline-flex items-center gap-1.5 text-xs font-medium text-(--text-muted) hover:text-(--text) disabled:opacity-40 cursor-pointer mb-2"
                >
                    <ArrowLeft className="h-3.5 w-3.5"/>
                    {backLabel}
                </button>
                <h1 className="text-2xl font-bold text-(--text)">批量上传{entityLabel}</h1>
                <p className="text-sm text-(--text-muted)">
                    单批最多 {MAX_BATCH_FILES} 个文件，同时上传 {MAX_CONCURRENT_UPLOADS} 个，上传后自动异步{processLabel}
                </p>
            </header>

            <BatchUploadDropzone
                entityLabel={entityLabel}
                policy={policy}
                full={batchUpload.items.length >= MAX_BATCH_FILES}
                notice={batchUpload.selectionNotice}
                onFilesSelected={batchUpload.addFiles}
            />

            {batchUpload.pollError && (
                <div
                    className="flex items-center gap-2 rounded-md border  border-(--warning)/30 bg-(--warning-soft) px-4 py-3 text-sm text-(--warning)">
                    <AlertCircle className="h-4 w-4 shrink-0"/>
                    部分{processLabel}状态暂时无法刷新，将自动重试
                </div>
            )}

            <BatchUploadList
                processLabel={processLabel}
                customNamePlaceholder={customNamePlaceholder}
                items={batchUpload.items}
                completedCount={batchUpload.completedCount}
                failedCount={batchUpload.failedCount}
                hasUploadActivity={batchUpload.hasUploadActivity}
                retryingProcessId={batchUpload.retryingProcessId}
                onClear={batchUpload.clearItems}
                onNameChange={batchUpload.updateCustomName}
                onRemove={batchUpload.removeItem}
                onRetryUpload={batchUpload.retryUpload}
                onRetryProcessing={(clientId) => void batchUpload.retryProcessing(clientId)}
            />

            {batchUpload.readyCount > 0 && (
                <div className="flex justify-end gap-3 pt-2">
                    <Button variant="secondary" onClick={onBack} disabled={batchUpload.hasUploadActivity}>
                        {backLabel}
                    </Button>
                    <Button onClick={batchUpload.enqueueReadyItems}>
                        <Upload className="h-4 w-4"/>
                        开始上传（{batchUpload.readyCount} 个文件）
                    </Button>
                </div>
            )}
        </div>
    );
}
