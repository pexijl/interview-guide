import type {HTMLAttributes} from 'react';

export type CardVariant = 'surface' | 'sunken' | 'elevated' | 'ai-highlight';

export interface CardProps extends HTMLAttributes<HTMLDivElement> {
    variant?: CardVariant;
    padded?: boolean;
}

const VARIANT_CLASS: Record<CardVariant, string> = {
    surface: 'ui-card--surface',
    sunken: 'ui-card--sunken',
    elevated: 'ui-card--elevated',
    'ai-highlight': 'ui-card--ai',
};

export function Card({
                         variant = 'surface',
                         padded = true,
                         className = '',
                         children,
                         ...rest
                     }: CardProps) {
    const classes = [
        'ui-card',
        VARIANT_CLASS[variant],
        padded ? '' : 'ui-card--unpadded',
        className,
    ]
        .filter(Boolean)
        .join(' ');

    return (
        <div className={classes} {...rest}>
            {children}
        </div>
    );
}

export default Card;
