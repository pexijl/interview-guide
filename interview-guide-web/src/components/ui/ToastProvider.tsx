import {createContext, type ReactNode, useCallback, useContext, useEffect, useMemo, useRef, useState,} from 'react';
import {type ToastItem, type ToastVariant, ToastViewport} from './Toast';

interface ToastContextValue {
    show: (message: string, variant?: ToastVariant, durationMs?: number) => string;
    success: (message: string, durationMs?: number) => string;
    error: (message: string, durationMs?: number) => string;
    warning: (message: string, durationMs?: number) => string;
    info: (message: string, durationMs?: number) => string;
    dismiss: (id: string) => void;
}

const ToastContext = createContext<ToastContextValue | null>(null);

export function ToastProvider({children}: { children: ReactNode }) {
    const [toasts, setToasts] = useState<ToastItem[]>([]);
    const timersRef = useRef<Map<string, ReturnType<typeof setTimeout>>>(new Map());

    useEffect(() => {
        const timers = timersRef.current;
        return () => {
            for (const timer of timers.values()) clearTimeout(timer);
            timers.clear();
        };
    }, []);

    const dismiss = useCallback((id: string) => {
        const timer = timersRef.current.get(id);
        if (timer) {
            clearTimeout(timer);
            timersRef.current.delete(id);
        }
        setToasts((prev) => prev.filter((item) => item.id !== id));
    }, []);

    const show = useCallback(
        (message: string, variant: ToastVariant = 'default', durationMs = 3200): string => {
            const id = `${Date.now()}-${Math.random().toString(36).slice(2, 8)}`;
            setToasts((prev) => [...prev.slice(-4), {id, message, variant}]);
            if (durationMs > 0) {
                timersRef.current.set(id, setTimeout(() => dismiss(id), durationMs));
            }
            return id;
        },
        [dismiss]
    );

    const value = useMemo<ToastContextValue>(
        () => ({
            show,
            success: (msg, ms) => show(msg, 'success', ms),
            error: (msg, ms) => show(msg, 'danger', ms ?? 4500),
            warning: (msg, ms) => show(msg, 'warning', ms ?? 4000),
            info: (msg, ms) => show(msg, 'info', ms),
            dismiss,
        }),
        [show, dismiss]
    );

    return (
        <ToastContext.Provider value={value}>
            {children}
            <ToastViewport toasts={toasts} onDismiss={dismiss}/>
        </ToastContext.Provider>
    );
}

export function useToast(): ToastContextValue {
    const ctx = useContext(ToastContext);
    if (!ctx) {
        throw new Error('useToast 必须在 ToastProvider 内使用');
    }
    return ctx;
}
