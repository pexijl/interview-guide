import {useMemo} from 'react';
import {
    PolarAngleAxis,
    PolarGrid,
    PolarRadiusAxis,
    Radar,
    RadarChart as RechartsRadarChart,
    ResponsiveContainer,
    Tooltip,
} from 'recharts';
import {normalizeScore} from '../utils/score';
import {CHART_AXIS_TICK, CHART_COLORS, CHART_GRID_STROKE, CHART_TOOLTIP_STYLE,} from '../utils/chartTheme';

interface RadarChartProps {
    data: Array<{ subject: string; score: number; fullMark: number }>;
    height?: number;
    className?: string;
}

export default function RadarChart({data, height = 300, className = ''}: RadarChartProps) {
    const normalizedData = useMemo(() => {
        if (!data || data.length === 0) return [];

        const maxFullMark = Math.max(...data.map((item) => item.fullMark));
        const maxNormalized = Math.max(
            maxFullMark,
            ...data.map((item) => normalizeScore(item.score, item.fullMark, maxFullMark))
        );

        return data.map((item) => ({
            subject: item.subject,
            score: normalizeScore(item.score, item.fullMark, maxFullMark),
            fullMark: maxNormalized,
            originalScore: item.score,
            originalFullMark: item.fullMark,
        }));
    }, [data]);

    return (
        <div className={className} style={{height}}>
            <ResponsiveContainer width="100%" height="100%">
                <RechartsRadarChart data={normalizedData}>
                    <PolarGrid stroke={CHART_GRID_STROKE}/>
                    <PolarAngleAxis dataKey="subject" tick={CHART_AXIS_TICK}/>
                    <PolarRadiusAxis
                        angle={90}
                        domain={[0, normalizedData[0]?.fullMark ?? 40]}
                        tick={{fill: 'var(--chart-axis)', fontSize: 10}}
                    />
                    <Radar
                        name="得分"
                        dataKey="score"
                        stroke={CHART_COLORS[0]}
                        fill={CHART_COLORS[0]}
                        fillOpacity={0.14}
                        strokeWidth={2}
                    />
                    <Tooltip
                        contentStyle={CHART_TOOLTIP_STYLE}
                        formatter={(_value, _name, props) => {
                            const originalScore = props?.payload?.originalScore ?? 0;
                            const originalFullMark = props?.payload?.originalFullMark ?? 40;
                            const pct = originalFullMark > 0 ? Math.round((originalScore / originalFullMark) * 100) : 0;
                            return [`${originalScore}/${originalFullMark} (${pct}%)`, '得分'];
                        }}
                    />
                </RechartsRadarChart>
            </ResponsiveContainer>
        </div>
    );
}
