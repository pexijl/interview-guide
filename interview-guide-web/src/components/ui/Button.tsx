import {type ButtonHTMLAttributes, forwardRef} from 'react';
import {Loader2} from 'lucide-react';

export type ButtonVariant = 'primary' | 'secondary' | 'ghost' | 'danger' | 'ai';
export type ButtonSize = 'sm' | 'md' | 'lg';

export interface ButtonProps extends ButtonHTMLAttributes<HTMLButtonElement> {
    variant?: ButtonVariant;
    size?: ButtonSize;
    loading?: boolean;
    fullWidth?: boolean;
}

export const Button = forwardRef<HTMLButtonElement, ButtonProps>(function Button(
    {
        variant = 'primary',
        size = 'md',
        loading = false,
        fullWidth = false,
        disabled,
        type = 'button',
        className = '',
        children,
        ...rest
    },
    ref
) {
    const classes = [
        'ui-btn',
        `ui-btn--${variant}`,
        size !== 'md' ? `ui-btn--${size}` : '',
        fullWidth ? 'w-full' : '',
        className,
    ]
        .filter(Boolean)
        .join(' ');

    return (
        <button ref={ref} type={type} disabled={disabled || loading} className={classes} {...rest}>
            {loading && <Loader2 className="w-4 h-4 animate-spin shrink-0"/>}
            {children}
        </button>
    );
});

export default Button;
