import {forwardRef, type InputHTMLAttributes, type SelectHTMLAttributes, type TextareaHTMLAttributes,} from 'react';

const CONTROL_BASE =
    'w-full bg-[var(--input-bg)] text-[var(--input-text)] placeholder:text-[var(--input-placeholder)] '
    + 'border border-[var(--input-border)] rounded-[var(--input-radius)] text-sm '
    + 'transition-colors focus:outline-none focus:border-[var(--input-border-focus)] focus:shadow-[var(--input-ring)] '
    + 'disabled:opacity-50 disabled:cursor-not-allowed';

export interface InputProps extends InputHTMLAttributes<HTMLInputElement> {
    hasError?: boolean;
}

export const Input = forwardRef<HTMLInputElement, InputProps>(function Input(
    {hasError = false, className = '', style, ...rest},
    ref
) {
    return (
        <input
            ref={ref}
            style={{
                height: 'var(--input-height)',
                paddingInline: 'var(--input-padding-x)',
                ...(hasError ? {borderColor: 'var(--input-border-error)'} : null),
                ...style,
            }}
            className={`${CONTROL_BASE} ${className}`}
            {...rest}
        />
    );
});

export interface SelectProps extends SelectHTMLAttributes<HTMLSelectElement> {
    hasError?: boolean;
}

export const Select = forwardRef<HTMLSelectElement, SelectProps>(function Select(
    {hasError = false, className = '', style, children, ...rest},
    ref
) {
    return (
        <select
            ref={ref}
            style={{
                height: 'var(--input-height)',
                paddingInline: 'var(--input-padding-x)',
                ...(hasError ? {borderColor: 'var(--input-border-error)'} : null),
                ...style,
            }}
            className={`${CONTROL_BASE} ${className}`}
            {...rest}
        >
            {children}
        </select>
    );
});

export interface TextareaProps extends TextareaHTMLAttributes<HTMLTextAreaElement> {
    hasError?: boolean;
}

export const Textarea = forwardRef<HTMLTextAreaElement, TextareaProps>(function Textarea(
    {hasError = false, className = '', style, ...rest},
    ref
) {
    return (
        <textarea
            ref={ref}
            style={{
                padding: 'var(--space-3) var(--input-padding-x)',
                ...(hasError ? {borderColor: 'var(--input-border-error)'} : null),
                ...style,
            }}
            className={`${CONTROL_BASE} min-h-24 ${className}`}
            {...rest}
        />
    );
});

export interface SwitchProps {
    checked: boolean;
    onChange: (checked: boolean) => void;
    disabled?: boolean;
    label?: string;
    id?: string;
}

export function Switch({checked, onChange, disabled = false, label, id}: SwitchProps) {
    return (
        <button
            id={id}
            type="button"
            role="switch"
            aria-checked={checked}
            aria-label={label}
            disabled={disabled}
            onClick={() => onChange(!checked)}
            className={[
                'relative inline-flex h-6 w-11 shrink-0 items-center rounded-full border border-transparent transition-colors cursor-pointer',
                checked ? 'bg-(--primary)' : 'bg-(--border)',
                disabled ? 'opacity-40 cursor-not-allowed' : '',
            ].join(' ')}
        >
      <span
          className={[
              'inline-block h-4 w-4 rounded-full transition-transform',
              checked
                  ? 'translate-x-5 bg-(--on-primary)'
                  : 'translate-x-1 bg-(--surface)',
          ].join(' ')}
      />
        </button>
    );
}

export interface SegmentedOption<T extends string> {
    value: T;
    label: string;
}

export interface SegmentedControlProps<T extends string> {
    value: T;
    options: SegmentedOption<T>[];
    onChange: (value: T) => void;
    size?: 'sm' | 'md';
    fullWidth?: boolean;
    className?: string;
}

export function SegmentedControl<T extends string>({
                                                       value,
                                                       options,
                                                       onChange,
                                                       size = 'md',
                                                       fullWidth = false,
                                                       className = '',
                                                   }: SegmentedControlProps<T>) {
    return (
        <div
            role="tablist"
            className={[
                'inline-flex items-center p-1 rounded-full bg-(--surface-sunken) border border-(--border)',
                fullWidth ? 'w-full' : '',
                className,
            ].join(' ')}
        >
            {options.map((opt) => {
                const active = opt.value === value;
                return (
                    <button
                        key={opt.value}
                        type="button"
                        role="tab"
                        aria-selected={active}
                        onClick={() => onChange(opt.value)}
                        className={[
                            'rounded-full font-medium transition-all cursor-pointer whitespace-nowrap',
                            size === 'sm' ? 'px-2.5 py-1 text-xs' : 'px-3.5 py-1.5 text-sm',
                            fullWidth ? 'flex-1 text-center' : '',
                            active
                                ? 'bg-(--surface) text-(--text) shadow-(--shadow-sm)'
                                : 'text-(--text-muted) hover:text-(--text)',
                        ].join(' ')}
                    >
                        {opt.label}
                    </button>
                );
            })}
        </div>
    );
}
