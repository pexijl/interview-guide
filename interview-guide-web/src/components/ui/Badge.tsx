import type {HTMLAttributes} from 'react';

export type BadgeVariant = 'neutral' | 'success' | 'warning' | 'danger' | 'info' | 'ai';

export interface BadgeProps extends HTMLAttributes<HTMLSpanElement> {
    variant?: BadgeVariant;
}

export function Badge({
                          variant = 'neutral',
                          className = '',
                          children,
                          ...rest
                      }: BadgeProps) {
    return (
        <span className={`ui-badge ui-badge--${variant} ${className}`.trim()} {...rest}>
      {children}
    </span>
    );
}

export default Badge;
