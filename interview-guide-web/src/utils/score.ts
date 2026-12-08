export type ScoreTier = 'excellent' | 'good' | 'fair' | 'weak';

export function calculatePercentage(score: number, maxScore: number): number {
    if (maxScore <= 0) return 0;
    return Math.max(0, Math.min(100, Math.round((score / maxScore) * 100)));
}

export function normalizeScore(score: number, originalMax: number, targetMax: number): number {
    if (originalMax <= 0) return 0;
    return (score / originalMax) * targetMax;
}

export function getScoreTier(score: number): ScoreTier {
    if (score >= 85) return 'excellent';
    if (score >= 70) return 'good';
    if (score >= 55) return 'fair';
    return 'weak';
}

export function getScoreTierLabel(score: number): string {
    const tier = getScoreTier(score);
    if (tier === 'excellent') return '优秀';
    if (tier === 'good') return '良好';
    if (tier === 'fair') return '一般';
    return '待提升';
}

export function getScoreVar(score: number): string {
    return `var(--score-${getScoreTier(score)})`;
}

export function getScoreColor(score: number): string {
    switch (getScoreTier(score)) {
        case 'excellent':
            return 'bg-[var(--score-excellent-soft)] text-[var(--score-excellent)]';
        case 'good':
            return 'bg-[var(--score-good-soft)] text-[var(--score-good)]';
        case 'fair':
            return 'bg-[var(--score-fair-soft)] text-[var(--score-fair)]';
        case 'weak':
            return 'bg-[var(--score-weak-soft)] text-[var(--score-weak)]';
    }
}

export function getScoreProgressColor(score: number): string {
    switch (getScoreTier(score)) {
        case 'excellent':
            return 'bg-[var(--score-excellent)]';
        case 'good':
            return 'bg-[var(--score-good)]';
        case 'fair':
            return 'bg-[var(--score-fair)]';
        case 'weak':
            return 'bg-[var(--score-weak)]';
    }
}

export function getScoreTextColor(score: number): string {
    switch (getScoreTier(score)) {
        case 'excellent':
            return 'text-[var(--score-excellent)]';
        case 'good':
            return 'text-[var(--score-good)]';
        case 'fair':
            return 'text-[var(--score-fair)]';
        case 'weak':
            return 'text-[var(--score-weak)]';
    }
}
