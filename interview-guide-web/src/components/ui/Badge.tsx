import type {HTMLAttributes} from 'react';

export type BadgeVariant = 'neutral' | 'success' | 'warning' | 'danger' | 'info' | 'ai';

export interface BadgeProps extends HTMLAttributes<HTMLSpanElement> {
    variant?: BadgeVariant;
}

const VARIANT_CLASSES: Record<BadgeVariant, string> = {
    neutral: 'bg-[var(--surface-sunken)] text-[var(--text-subtle)] border border-[var(--border)]',
    success: 'bg-[var(--success-soft)] text-[var(--success)] border border-[var(--success)]/20',
    warning: 'bg-[var(--warning-soft)] text-[var(--warning)] border border-[var(--warning)]/20',
    danger: 'bg-[var(--danger-soft)] text-[var(--danger)] border border-[var(--danger)]/20',
    info: 'bg-[var(--info-soft)] text-[var(--info)] border border-[var(--info)]/20',
    ai: 'text-[var(--text)] border border-[var(--border)]',
};

export function Badge({
                          variant = 'neutral',
                          className = '',
                          style,
                          children,
                          ...rest
                      }: BadgeProps) {
    return (
        <span
            style={{
                minHeight: 'var(--badge-height)',
                paddingInline: 'var(--badge-padding-x)',
                borderRadius: 'var(--badge-radius)',
                fontSize: 'var(--badge-font-size)',
                ...(variant === 'ai' ? {background: 'var(--gradient-ai-soft)'} : null),
                ...style,
            }}
            className={[
                'inline-flex items-center gap-1.5 font-medium leading-none whitespace-nowrap',
                VARIANT_CLASSES[variant],
                className,
            ].join(' ')}
            {...rest}
        >
      {children}
    </span>
    );
}

export default Badge;
