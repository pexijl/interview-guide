import {calculatePercentage, getScoreProgressColor} from '../utils/score';

interface ScoreProgressBarProps {
    label: string;
    score: number;
    maxScore: number;
    color?: string;
    delay?: number;
    className?: string;
}

export default function ScoreProgressBar({
                                             label,
                                             score,
                                             maxScore,
                                             color,
                                             className = '',
                                         }: ScoreProgressBarProps) {
    const percentage = calculatePercentage(score, maxScore);
    const barColor = color ?? getScoreProgressColor(percentage);

    return (
        <div
            className={`rounded-md bg-(--surface-sunken) border border-(--border) px-3.5 py-2.5 ${className}`.trim()}
        >
            <div className="flex items-center justify-between gap-2 text-xs mb-1.5">
                <span className="text-(--text-subtle) font-medium">{label}</span>
                <span className="font-mono font-semibold tabular-nums text-(--text)">
                    {score}
                    <span className="text-(--text-muted) font-normal">/{maxScore}</span>
                </span>
            </div>
            <div className="h-1.5 rounded-full bg-(--border) overflow-hidden">
                <div
                    className={`h-full rounded-full transition-[width] duration-500 ease-out ${barColor}`}
                    style={{width: `${percentage}%`}}
                />
            </div>
        </div>
    );
}
