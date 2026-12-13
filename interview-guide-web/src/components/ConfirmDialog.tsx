import type {ReactNode} from 'react';
import {Button, Modal} from './ui';

export interface ConfirmDialogProps {
    open: boolean;
    title: string;
    message: string | ReactNode;
    confirmText?: string;
    cancelText?: string;
    confirmVariant?: 'danger' | 'primary' | 'warning';
    onConfirm: () => void;
    onCancel: () => void;
    loading?: boolean;
    customContent?: ReactNode;
    hideButtons?: boolean;
}

export default function ConfirmDialog({
                                          open,
                                          title,
                                          message,
                                          confirmText = '确定',
                                          cancelText = '取消',
                                          confirmVariant = 'primary',
                                          onConfirm,
                                          onCancel,
                                          loading = false,
                                          customContent,
                                          hideButtons = false,
                                      }: ConfirmDialogProps) {
    const buttonVariant = confirmVariant === 'danger' ? 'danger' : 'primary';

    return (
        <Modal
            open={open}
            onClose={onCancel}
            title={title}
            maxWidthClassName="max-w-md"
            closeOnBackdrop={!loading}
            footer={
                hideButtons ? undefined : (
                    <>
                        <Button variant="secondary" onClick={onCancel} disabled={loading}>
                            {cancelText}
                        </Button>
                        <Button variant={buttonVariant} loading={loading} onClick={onConfirm}>
                            {confirmText}
                        </Button>
                    </>
                )
            }
        >
            <div className="text-sm text-(--text-subtle) leading-relaxed">
                {typeof message === 'string' ? (
                    message && <p className="whitespace-pre-line">{message}</p>
                ) : (
                    message
                )}
                {customContent}
            </div>
        </Modal>
    );
}
