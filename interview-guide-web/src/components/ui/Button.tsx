import {type ButtonHTMLAttributes, type CSSProperties, forwardRef} from 'react';
import {Loader2} from 'lucide-react';

export type ButtonVariant = 'primary' | 'secondary' | 'ghost' | 'danger' | 'ai';
export type ButtonSize = 'sm' | 'md' | 'lg';

export interface ButtonProps extends ButtonHTMLAttributes<HTMLButtonElement> {
    variant?: ButtonVariant;
    size?: ButtonSize;
    loading?: boolean;
    fullWidth?: boolean;
}

const HEIGHT_BY_SIZE: Record<ButtonSize, string> = {
    sm: 'var(--button-height-sm)',
    md: 'var(--button-height-md)',
    lg: 'var(--button-height-lg)',
};

const PADDING_BY_SIZE: Record<ButtonSize, string> = {
    sm: '0 14px',
    md: '0 var(--button-padding-x)',
    lg: '0 28px',
};

const VARIANT_CLASSES: Record<ButtonVariant, string> = {
    primary:
        'bg-[var(--button-primary-bg)] text-[var(--button-primary-text)] hover:bg-[var(--button-primary-bg-hover)]',
    secondary:
        'bg-[var(--button-secondary-bg)] text-[var(--button-secondary-text)] border border-[var(--border)] hover:opacity-90',
    ghost:
        'bg-transparent text-[var(--text)] hover:bg-[var(--surface-sunken)]',
    danger:
        'bg-[var(--button-danger-bg)] text-[var(--button-danger-text)] border border-[var(--danger)]/20 hover:opacity-90',
    ai:
        'text-white shadow-[var(--shadow-sm)] hover:opacity-95',
};

export const Button = forwardRef<HTMLButtonElement, ButtonProps>(function Button(
    {
        variant = 'primary',
        size = 'md',
        loading = false,
        fullWidth = false,
        disabled,
        type = 'button',
        className = '',
        style,
        children,
        ...rest
    },
    ref
) {
    const mergedStyle: CSSProperties = {
        height: HEIGHT_BY_SIZE[size],
        padding: PADDING_BY_SIZE[size],
        borderRadius: 'var(--button-radius)',
        fontSize: 'var(--button-font-size)',
        fontWeight: 'var(--button-font-weight)',
        ...(variant === 'ai' ? {background: 'var(--gradient-ai)'} : null),
        ...style,
    };

    return (
        <button
            ref={ref}
            type={type}
            disabled={disabled || loading}
            style={mergedStyle}
            className={[
                'inline-flex items-center justify-center gap-2 select-none whitespace-nowrap cursor-pointer',
                'transition-all duration-(--duration-base) active:scale-[0.96]',
                'disabled:opacity-40 disabled:cursor-not-allowed disabled:active:scale-100',
                VARIANT_CLASSES[variant],
                fullWidth ? 'w-full' : '',
                className,
            ].join(' ')}
            {...rest}
        >
            {loading && <Loader2 className="w-4 h-4 animate-spin shrink-0"/>}
            {children}
        </button>
    );
});

export default Button;
