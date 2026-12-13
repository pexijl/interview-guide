import {AlertCircle, AlertTriangle, CheckCircle2, Info, X} from 'lucide-react';

export type ToastVariant = 'default' | 'success' | 'warning' | 'danger' | 'info';

export interface ToastItem {
    id: string;
    message: string;
    variant: ToastVariant;
}

const ICON_BY_VARIANT = {
    default: Info,
    success: CheckCircle2,
    warning: AlertTriangle,
    danger: AlertCircle,
    info: Info,
};

const TONE_BY_VARIANT: Record<ToastVariant, string> = {
    default: 'text-[var(--text-subtle)]',
    success: 'text-[var(--success)]',
    warning: 'text-[var(--warning)]',
    danger: 'text-[var(--danger)]',
    info: 'text-[var(--info)]',
};

export function ToastViewport({
                                  toasts,
                                  onDismiss,
                              }: {
    toasts: ToastItem[];
    onDismiss: (id: string) => void;
}) {
    if (toasts.length === 0) return null;

    return (
        <div
            aria-live="polite"
            className="fixed top-5 right-5 z-[var(--z-toast)] flex flex-col gap-2 max-w-sm w-[calc(100vw-2.5rem)] pointer-events-none"
        >
            {toasts.map((item) => {
                const Icon = ICON_BY_VARIANT[item.variant];
                return (
                    <div
                        key={item.id}
                        role="status"
                        className="ui-toast pointer-events-auto flex items-start gap-2.5 text-sm"
                    >
                        <Icon className={`w-4 h-4 mt-0.5 shrink-0 ${TONE_BY_VARIANT[item.variant]}`}/>
                        <span className="flex-1 leading-snug wrap-break-word">{item.message}</span>
                        <button
                            type="button"
                            onClick={() => onDismiss(item.id)}
                            aria-label="关闭通知"
                            className="text-(--text-muted) hover:text-(--text) transition-colors shrink-0 cursor-pointer"
                        >
                            <X className="w-4 h-4"/>
                        </button>
                    </div>
                );
            })}
        </div>
    );
}
