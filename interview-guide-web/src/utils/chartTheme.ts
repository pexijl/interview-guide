import type {CSSProperties} from 'react';

export const CHART_COLORS = [
    'var(--chart-1)',
    'var(--chart-2)',
    'var(--chart-3)',
    'var(--chart-4)',
    'var(--chart-5)',
    'var(--chart-6)',
] as const;

export const CHART_GRID_STROKE = 'var(--chart-grid)';

export const CHART_AXIS_TICK = {fill: 'var(--chart-axis)', fontSize: 12};

export const CHART_TOOLTIP_STYLE: CSSProperties = {
    backgroundColor: 'var(--surface-elevated)',
    border: '1px solid var(--border)',
    borderRadius: 'var(--radius-md)',
    boxShadow: 'var(--shadow-md)',
    color: 'var(--text)',
    fontSize: '12px',
};
