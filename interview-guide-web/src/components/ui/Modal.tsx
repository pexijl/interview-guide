import {type ReactNode, useEffect, useRef} from 'react';
import {createPortal} from 'react-dom';
import {X} from 'lucide-react';

export interface ModalProps {
    open: boolean;
    onClose: () => void;
    title?: string;
    description?: string;
    footer?: ReactNode;
    maxWidth?: string;
    closeOnBackdrop?: boolean;
    children: ReactNode;
}

export function Modal({
                          open,
                          onClose,
                          title,
                          description,
                          footer,
                          maxWidth = '560px',
                          closeOnBackdrop = true,
                          children,
                      }: ModalProps) {
    const panelRef = useRef<HTMLDivElement>(null);

    useEffect(() => {
        if (!open) return;

        const prevOverflow = document.body.style.overflow;
        document.body.style.overflow = 'hidden';

        const handleKeyDown = (event: KeyboardEvent) => {
            if (event.key === 'Escape') {
                onClose();
            }
        };
        window.addEventListener('keydown', handleKeyDown);

        // 将焦点移入对话框容器，保障键盘无障碍
        panelRef.current?.focus();

        return () => {
            document.body.style.overflow = prevOverflow;
            window.removeEventListener('keydown', handleKeyDown);
        };
    }, [open, onClose]);

    if (!open) {
        return null;
    }

    return createPortal(
        <div
            className="fixed inset-0 flex items-center justify-center p-4"
            style={{zIndex: 'var(--z-dialog)'}}
        >
            {/* 遮罩层 */}
            <div
                className="fixed inset-0 backdrop-blur-[2px]"
                style={{
                    zIndex: 'var(--z-overlay)',
                    backgroundColor: 'var(--scrim-default)',
                }}
                onClick={() => {
                    if (closeOnBackdrop) onClose();
                }}
            />

            {/* 对话框主体 */}
            <div
                ref={panelRef}
                role="dialog"
                aria-modal="true"
                aria-label={title}
                tabIndex={-1}
                style={{
                    zIndex: 'var(--z-dialog)',
                    maxWidth,
                    backgroundColor: 'var(--dialog-bg)',
                    borderRadius: 'var(--dialog-radius)',
                    boxShadow: 'var(--dialog-shadow)',
                    border: 'var(--stroke-card)',
                }}
                className="relative w-full max-h-[90vh] flex flex-col overflow-hidden text-(--text) focus:outline-none"
            >
                {(title || description) && (
                    <div className="flex items-start justify-between gap-4 px-6 py-4 border-b border-(--border)">
                        <div className="min-w-0">
                            {title && <h2 className="text-base font-semibold text-(--text)">{title}</h2>}
                            {description && (
                                <p className="text-xs text-(--text-muted) mt-1">{description}</p>
                            )}
                        </div>
                        <button
                            type="button"
                            onClick={onClose}
                            aria-label="关闭弹窗"
                            className="p-1.5 rounded-full text-(--text-muted) hover:text-(--text) hover:bg-(--surface-sunken) transition-colors shrink-0"
                        >
                            <X className="w-4 h-4"/>
                        </button>
                    </div>
                )}

                <div className="p-6 overflow-y-auto scrollbar-thin flex-1">{children}</div>

                {footer && (
                    <div
                        className="px-6 py-4 border-t border-(--border) flex items-center justify-end gap-2 bg-(--surface)">
                        {footer}
                    </div>
                )}
            </div>
        </div>,
        document.body
    );
}

export default Modal;
