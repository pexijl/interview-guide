import {type ReactNode, useEffect, useId, useRef} from 'react';
import {createPortal} from 'react-dom';
import {X} from 'lucide-react';

export interface ModalProps {
    open: boolean;
    onClose: () => void;
    title?: string;
    description?: string;
    footer?: ReactNode;
    maxWidthClassName?: string;
    closeOnBackdrop?: boolean;
    children: ReactNode;
}

const FOCUSABLE_SELECTOR =
    'button:not([disabled]), [href], input:not([disabled]), select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])';

export function Modal({
                          open,
                          onClose,
                          title,
                          description,
                          footer,
                          maxWidthClassName = 'max-w-lg',
                          closeOnBackdrop = true,
                          children,
                      }: ModalProps) {
    const panelRef = useRef<HTMLDivElement>(null);
    const previousFocusRef = useRef<HTMLElement | null>(null);
    const titleId = useId();
    const descriptionId = useId();

    useEffect(() => {
        if (!open) return;

        previousFocusRef.current = document.activeElement as HTMLElement | null;
        const prevOverflow = document.body.style.overflow;
        document.body.style.overflow = 'hidden';

        const panel = panelRef.current;
        const firstFocusable = panel?.querySelector<HTMLElement>(FOCUSABLE_SELECTOR);
        (firstFocusable ?? panel)?.focus();

        const handleKeyDown = (event: KeyboardEvent) => {
            if (event.key === 'Escape') {
                event.preventDefault();
                onClose();
                return;
            }
            if (event.key !== 'Tab' || !panel) return;

            const focusables = Array.from(panel.querySelectorAll<HTMLElement>(FOCUSABLE_SELECTOR));
            if (focusables.length === 0) {
                event.preventDefault();
                return;
            }
            const first = focusables[0];
            const last = focusables[focusables.length - 1];
            if (event.shiftKey && document.activeElement === first) {
                event.preventDefault();
                last.focus();
            } else if (!event.shiftKey && document.activeElement === last) {
                event.preventDefault();
                first.focus();
            }
        };

        window.addEventListener('keydown', handleKeyDown);
        return () => {
            document.body.style.overflow = prevOverflow;
            window.removeEventListener('keydown', handleKeyDown);
            previousFocusRef.current?.focus();
        };
    }, [open, onClose]);

    if (!open) return null;

    return createPortal(
        <>
            <div
                aria-hidden="true"
                className="fixed inset-0 z-(--z-overlay) bg-(--scrim-default) backdrop-blur-[2px]"
                onClick={() => {
                    if (closeOnBackdrop) onClose();
                }}
            />
            <div className="fixed inset-0 z-(--z-dialog) flex items-center justify-center p-4 pointer-events-none">
                <div
                    ref={panelRef}
                    role="dialog"
                    aria-modal="true"
                    aria-labelledby={title ? titleId : undefined}
                    aria-describedby={description ? descriptionId : undefined}
                    tabIndex={-1}
                    className={`ui-dialog-panel pointer-events-auto w-full ${maxWidthClassName} max-h-[90vh] flex flex-col overflow-hidden text-(--text) focus:outline-none`}
                >
                    {(title || description) && (
                        <div
                            className="flex items-start justify-between gap-4 px-6 py-4 border-b border-(--border)">
                            <div className="min-w-0">
                                {title && (
                                    <h2 id={titleId} className="text-base font-semibold text-(--text)">
                                        {title}
                                    </h2>
                                )}
                                {description && (
                                    <p id={descriptionId} className="text-xs text-(--text-muted) mt-1">
                                        {description}
                                    </p>
                                )}
                            </div>
                            <button
                                type="button"
                                onClick={onClose}
                                aria-label="关闭弹窗"
                                className="p-1.5 rounded-full text-(--text-muted) hover:text-(--text) hover:bg-(--surface-sunken) transition-colors shrink-0 cursor-pointer"
                            >
                                <X className="w-4 h-4"/>
                            </button>
                        </div>
                    )}

                    <div className="p-6 overflow-y-auto scrollbar-thin flex-1">{children}</div>

                    {footer && (
                        <div className="px-6 py-4 border-t border-(--border) flex items-center justify-end gap-2">
                            {footer}
                        </div>
                    )}
                </div>
            </div>
        </>,
        document.body
    );
}

export default Modal;
