import type {HTMLAttributes} from 'react';

export type CardVariant = 'surface' | 'sunken' | 'elevated' | 'ai-highlight';

export interface CardProps extends HTMLAttributes<HTMLDivElement> {
    variant?: CardVariant;
    padded?: boolean;
}

const VARIANT_CLASSES: Record<CardVariant, string> = {
    surface: 'bg-[var(--card-bg)] border border-[var(--border)] shadow-[var(--shadow-sm)]',
    sunken: 'bg-[var(--surface-sunken)] border border-[var(--border)]',
    elevated: 'bg-[var(--surface-elevated)] border border-[var(--border)] shadow-[var(--shadow-md)]',
    'ai-highlight': 'border-ai shadow-[var(--shadow-md)]',
};

export function Card({
                         variant = 'surface',
                         padded = true,
                         className = '',
                         style,
                         children,
                         ...rest
                     }: CardProps) {
    return (
        <div
            style={{
                borderRadius: 'var(--card-radius)',
                padding: padded ? 'var(--card-padding)' : undefined,
                ...style,
            }}
            className={[VARIANT_CLASSES[variant], className].join(' ')}
            {...rest}
        >
            {children}
        </div>
    );
}

export default Card;
