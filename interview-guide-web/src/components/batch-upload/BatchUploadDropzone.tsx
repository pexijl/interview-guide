import {type ChangeEvent, type DragEvent, useId, useState} from 'react';
import {AlertCircle, Upload} from 'lucide-react';
import type {FileUploadPolicy} from '../../types/batchUpload';

interface BatchUploadDropzoneProps {
    policy: FileUploadPolicy;
    entityLabel: string;
    full: boolean;
    notice: string;
    onFilesSelected: (files: FileList) => void;
}

export default function BatchUploadDropzone({
                                                policy,
                                                entityLabel,
                                                full,
                                                notice,
                                                onFilesSelected,
                                            }: BatchUploadDropzoneProps) {
    const inputId = useId();
    const [dragOver, setDragOver] = useState(false);

    const handleFileChange = (event: ChangeEvent<HTMLInputElement>) => {
        if (event.target.files) onFilesSelected(event.target.files);
        event.target.value = '';
    };

    const handleDrop = (event: DragEvent<HTMLLabelElement>) => {
        event.preventDefault();
        setDragOver(false);
        if (!full) onFilesSelected(event.dataTransfer.files);
    };

    return (
        <>
            <label
                htmlFor={inputId}
                style={{
                    border: full
                        ? 'var(--stroke-card)'
                        : dragOver
                            ? 'var(--stroke-selected)'
                            : 'var(--stroke-dropzone)',
                    background: dragOver ? 'var(--gradient-ai-soft)' : 'var(--surface)',
                }}
                className={[
                    'relative block rounded-lg p-10 text-center transition-all',
                    full ? 'cursor-not-allowed opacity-50' : 'cursor-pointer hover:border-(--text)',
                ].join(' ')}
                onDragOver={(event) => {
                    event.preventDefault();
                    if (!full) setDragOver(true);
                }}
                onDragLeave={(event) => {
                    event.preventDefault();
                    setDragOver(false);
                }}
                onDrop={handleDrop}
            >
                <input
                    id={inputId}
                    className="sr-only"
                    aria-label={`选择${entityLabel}文件`}
                    type="file"
                    accept={policy.extensions.map((ext) => `.${ext}`).join(',')}
                    multiple
                    disabled={full}
                    onChange={handleFileChange}
                />
                <div
                    className="mx-auto mb-4 w-12 h-12 rounded-full bg-(--surface-sunken) border border-(--border) flex items-center justify-center">
                    <Upload className="h-5 w-5 text-(--text)"/>
                </div>
                <p className="mb-1.5 text-base font-semibold text-(--text)">
                    点击选择或拖拽多个文件到此处
                </p>
                <p className="text-xs text-(--text-muted)">
                    支持 {policy.formatLabel}，单个文件最大 {policy.maxSizeLabel}；上传期间可继续添加
                </p>
            </label>

            {notice && (
                <div
                    className="mt-4 flex items-start gap-2 rounded-md border border-(--warning)/30 bg-(--warning-soft) px-4 py-3 text-sm text-(--warning)">
                    <AlertCircle className="mt-0.5 h-4 w-4 shrink-0"/>
                    <span className="wrap-break-word">{notice}</span>
                </div>
            )}
        </>
    );
}
