import {useMemo, useState} from 'react';
import {AlertCircle, ArrowUpRight, CheckCircle2, Download, RefreshCw, Sparkles, Target,} from 'lucide-react';
import type {AnalysisItem, AnalyzeStatus} from '../api/history';
import {buildDimensionBreakdown} from '../pages/resumeDiagnosis';
import {formatDateTime} from '../utils/date';
import {getScoreColor, getScoreTextColor, getScoreTierLabel, getScoreVar,} from '../utils/score';
import RadarChart from './RadarChart';
import ScoreProgressBar from './ScoreProgressBar';
import {Badge, Button, Card} from './ui';

interface SuggestionEntry {
    priority?: string;
    category?: string;
    issue?: string;
    recommendation?: string;
}

interface AnalysisPanelProps {
    analysis?: AnalysisItem;
    analyses?: AnalysisItem[];
    selectedAnalysisIndex?: number;
    onSelectAnalysisIndex?: (index: number) => void;
    analyzeStatus?: AnalyzeStatus;
    analyzeError?: string;
    onExport: () => void;
    exporting: boolean;
    onReanalyze?: () => void;
    reanalyzing?: boolean;
}

type PriorityFilter = 'all' | '高' | '中' | '低';

const PRIORITY_META: Record<
    '高' | '中' | '低',
    { label: string; border: string; badge: 'danger' | 'warning' | 'info' }
> = {
    高: {label: '高优先级', border: 'border-l-[var(--danger)]', badge: 'danger'},
    中: {label: '中优先级', border: 'border-l-[var(--warning)]', badge: 'warning'},
    低: {label: '低优先级', border: 'border-l-[var(--info)]', badge: 'info'},
};

function normalizeSuggestion(raw: unknown): SuggestionEntry {
    if (raw && typeof raw === 'object') {
        const obj = raw as Record<string, unknown>;
        return {
            priority: typeof obj.priority === 'string' ? obj.priority : '中',
            category: typeof obj.category === 'string' ? obj.category : undefined,
            issue: typeof obj.issue === 'string' ? obj.issue : undefined,
            recommendation:
                typeof obj.recommendation === 'string'
                    ? obj.recommendation
                    : JSON.stringify(raw),
        };
    }
    return {
        priority: '中',
        recommendation: String(raw ?? ''),
    };
}

export default function AnalysisPanel({
                                          analysis,
                                          analyses,
                                          selectedAnalysisIndex = 0,
                                          onSelectAnalysisIndex,
                                          analyzeStatus,
                                          analyzeError,
                                          onExport,
                                          exporting,
                                          onReanalyze,
                                          reanalyzing,
                                      }: AnalysisPanelProps) {
    const [priorityFilter, setPriorityFilter] = useState<PriorityFilter>('all');

    const isProcessing =
        analyzeStatus === 'PENDING'
        || analyzeStatus === 'PROCESSING'
        || (analyzeStatus === undefined && !analysis);
    const isValid = Boolean(analysis && typeof analysis.overallScore === 'number');

    const breakdown = useMemo(
        () => (analysis ? buildDimensionBreakdown(analysis) : null),
        [analysis]
    );

    const radarData = useMemo(() => {
        if (!analysis) return [];
        return [
            {subject: '表达专业性', score: analysis.expressionScore || 0, fullMark: 10},
            {subject: '技能匹配', score: analysis.skillMatchScore || 0, fullMark: 20},
            {subject: '内容完整性', score: analysis.contentScore || 0, fullMark: 15},
            {subject: '结构清晰度', score: analysis.structureScore || 0, fullMark: 15},
            {subject: '项目经验', score: analysis.projectScore || 0, fullMark: 40},
        ];
    }, [analysis]);

    const suggestionsByPriority = useMemo(() => {
        const rawList = analysis?.suggestions ?? [];
        const list = rawList.map(normalizeSuggestion);
        return {
            高: list.filter((s) => s.priority === '高'),
            中: list.filter((s) => s.priority === '中' || (s.priority !== '高' && s.priority !== '低')),
            低: list.filter((s) => s.priority === '低'),
            total: list.length,
        };
    }, [analysis]);

    if (isProcessing) {
        return (
            <Card className="py-16 px-6 text-center space-y-4">
                <div
                    className="mx-auto w-12 h-12 rounded-2xl flex items-center justify-center text-white shadow-sm"
                    style={{background: 'var(--gradient-ai)'}}
                >
                    <RefreshCw className="w-5 h-5 animate-spin"/>
                </div>
                <div className="space-y-1">
                    <h3 className="text-base font-semibold text-(--text)">
                        {analyzeStatus === 'PROCESSING'
                            ? 'AI 正在深度诊断你的简历...'
                            : '已加入诊断队列，即将开始分析...'}
                    </h3>
                    <p className="text-xs text-(--text-muted)">
                        正在从项目经验、技能匹配、内容结构与专业表达五个维度生成评分与改写建议，页面将自动刷新。
                    </p>
                </div>
            </Card>
        );
    }

    if (analyzeStatus === 'FAILED' || !isValid || !analysis) {
        return (
            <Card className="py-14 px-6 text-center space-y-4">
                <AlertCircle className="w-10 h-10 text-(--danger) mx-auto"/>
                <div className="max-w-md mx-auto">
                    <h3 className="text-base font-semibold text-(--text)">简历诊断未能完成</h3>
                    <p className="text-sm text-(--text-muted) mt-1">
                        {analyzeError || analysis?.summary || 'AI 服务暂时不可用或文档解析异常，请稍后重试。'}
                    </p>
                </div>
                {onReanalyze && (
                    <Button loading={reanalyzing} onClick={onReanalyze}>
                        <RefreshCw className="w-4 h-4"/>
                        <span>重新诊断</span>
                    </Button>
                )}
            </Card>
        );
    }

    const overall = Math.max(0, Math.min(100, analysis.overallScore ?? 0));
    const radius = 38;
    const circumference = 2 * Math.PI * radius;
    const strokeDashoffset = circumference - (overall / 100) * circumference;

    const visiblePriorities =
        priorityFilter === 'all' ? (['高', '中', '低'] as const) : ([priorityFilter] as const);

    return (
        <div className="space-y-6">
            {/* 历史诊断版本切换条（存在多次诊断记录时展示） */}
            {analyses && analyses.length > 1 && onSelectAnalysisIndex && (
                <div
                    className="flex flex-wrap items-center justify-between gap-2 px-4 py-2.5 rounded-2xl bg-(--surface) border border-(--border)">
                    <span className="text-xs font-medium text-(--text-muted)">
                        历史诊断记录（共 {analyses.length} 次）
                    </span>
                    <div className="flex flex-wrap items-center gap-1.5">
                        {analyses.map((item, idx) => {
                            const active = idx === selectedAnalysisIndex;
                            return (
                                <button
                                    key={item.id ?? idx}
                                    type="button"
                                    onClick={() => onSelectAnalysisIndex(idx)}
                                    className={[
                                        'px-2.5 py-1 rounded-full text-xs font-mono transition-colors cursor-pointer',
                                        active
                                            ? 'bg-(--primary) text-(--on-primary) font-semibold'
                                            : 'bg-(--surface-sunken) text-(--text-subtle) hover:text-(--text)',
                                    ].join(' ')}
                                >
                                    {idx === 0 ? '最新' : `#${analyses.length - idx}`} · {item.overallScore}分
                                </button>
                            );
                        })}
                    </div>
                </div>
            )}

            {/* 顶部双栏：左总评仪表盘 + 右五维雷达与进度条 */}
            <div className="grid grid-cols-1 lg:grid-cols-12 gap-5">
                <Card className="lg:col-span-6 flex flex-col justify-between gap-5">
                    <div className="flex flex-wrap items-center justify-between gap-3">
                        <div className="flex items-center gap-2">
                            <Sparkles className="w-4 h-4 text-(--text)"/>
                            <h3 className="text-sm font-semibold text-(--text)">AI 综合竞争力诊断</h3>
                        </div>
                        <div className="flex items-center gap-1.5">
                            {onReanalyze && (
                                <Button
                                    size="sm"
                                    variant="ghost"
                                    loading={reanalyzing}
                                    onClick={onReanalyze}
                                >
                                    <RefreshCw className="w-3.5 h-3.5"/>
                                    <span>重新诊断</span>
                                </Button>
                            )}
                            <Button
                                size="sm"
                                variant="secondary"
                                loading={exporting}
                                onClick={onExport}
                            >
                                <Download className="w-3.5 h-3.5"/>
                                <span>导出报告 PDF</span>
                            </Button>
                        </div>
                    </div>

                    {/* 环形得分仪表 + 最强/待补强维度提示 */}
                    <div
                        className="flex flex-col sm:flex-row sm:items-center gap-5 p-4 rounded-2xl bg-(--surface-sunken)/70 border border-(--border)">
                        <div className="relative w-24 h-24 shrink-0 mx-auto sm:mx-0">
                            <svg className="w-24 h-24 -rotate-90" viewBox="0 0 96 96" aria-hidden="true">
                                <circle
                                    cx="48"
                                    cy="48"
                                    r={radius}
                                    fill="none"
                                    stroke="var(--border)"
                                    strokeWidth="7"
                                />
                                <circle
                                    cx="48"
                                    cy="48"
                                    r={radius}
                                    fill="none"
                                    stroke={getScoreVar(overall)}
                                    strokeWidth="7"
                                    strokeLinecap="round"
                                    strokeDasharray={circumference}
                                    strokeDashoffset={strokeDashoffset}
                                    className="transition-all duration-700 ease-out"
                                />
                            </svg>
                            <div className="absolute inset-0 flex flex-col items-center justify-center">
                                <span
                                    className={`text-2xl font-bold font-mono tabular-nums leading-none ${getScoreTextColor(
                                        overall
                                    )}`}
                                >
                                    {overall}
                                </span>
                                <span className="text-[10px] font-mono text-(--text-muted) mt-0.5">
                                    / 100
                                </span>
                            </div>
                        </div>

                        <div className="flex-1 space-y-2.5 text-center sm:text-left">
                            <div className="flex flex-wrap items-center justify-center sm:justify-start gap-2">
                                <span
                                    className={`inline-block px-2.5 py-0.5 rounded-full text-xs font-semibold ${getScoreColor(
                                        overall
                                    )}`}
                                >
                                    综合评级 · {getScoreTierLabel(overall)}
                                </span>
                                {analysis.analyzedAt && (
                                    <span className="text-[11px] font-mono text-(--text-muted)">
                                        {formatDateTime(analysis.analyzedAt)}
                                    </span>
                                )}
                            </div>

                            {breakdown && (
                                <div className="grid grid-cols-1 sm:grid-cols-2 gap-2 text-xs">
                                    {breakdown.strongest && (
                                        <div
                                            className="px-3 py-2 rounded-xl bg-(--surface) border border-(--border) text-left space-y-0.5">
                                            <div
                                                className="text-[11px] text-(--text-muted) inline-flex items-center gap-1 whitespace-nowrap">
                                                <ArrowUpRight className="w-3.5 h-3.5 text-(--success) shrink-0"/>
                                                <span>优势维度</span>
                                            </div>
                                            <div className="font-semibold text-(--text) truncate">
                                                {breakdown.strongest.label} · {breakdown.strongest.percentage}%
                                            </div>
                                        </div>
                                    )}
                                    {breakdown.weakest && (
                                        <div
                                            className="px-3 py-2 rounded-xl bg-(--surface) border border-(--border) text-left space-y-0.5">
                                            <div
                                                className="text-[11px] text-(--text-muted) inline-flex items-center gap-1 whitespace-nowrap">
                                                <Target className="w-3.5 h-3.5 text-(--warning) shrink-0"/>
                                                <span>优先补强</span>
                                            </div>
                                            <div className="font-semibold text-(--text) truncate">
                                                {breakdown.weakest.label} · {breakdown.weakest.percentage}%
                                            </div>
                                        </div>
                                    )}
                                </div>
                            )}
                        </div>
                    </div>

                    {/* 诊断总评摘要 */}
                    <div
                        className="rounded-2xl p-4 border border-(--border) text-sm text-(--text) leading-relaxed"
                        style={{background: 'var(--gradient-ai-subtle)'}}
                    >
                        {analysis.summary}
                    </div>

                    {/* 核心优势亮点 */}
                    {analysis.strengths?.length > 0 && (
                        <div className="space-y-2">
                            <p className="text-xs font-medium text-(--text-muted)">识别到的优势亮点</p>
                            <div className="flex flex-wrap gap-1.5">
                                {analysis.strengths.map((item, idx) => (
                                    <Badge key={idx} variant="success">
                                        <CheckCircle2 className="w-3 h-3"/>
                                        <span>{item}</span>
                                    </Badge>
                                ))}
                            </div>
                        </div>
                    )}
                </Card>

                {/* 右卡：五维能力雷达与得分明细 */}
                <Card className="lg:col-span-6 space-y-4">
                    <div className="flex items-center justify-between">
                        <h3 className="text-sm font-semibold text-(--text)">五维能力分布</h3>
                        <span className="text-xs font-mono text-(--text-muted)">满分 100 分</span>
                    </div>
                    <RadarChart data={radarData} height={250}/>
                    <div className="grid grid-cols-1 sm:grid-cols-2 gap-2.5">
                        <ScoreProgressBar
                            label="项目经验"
                            score={analysis.projectScore || 0}
                            maxScore={40}
                            className="sm:col-span-2"
                        />
                        <ScoreProgressBar
                            label="技能匹配"
                            score={analysis.skillMatchScore || 0}
                            maxScore={20}
                        />
                        <ScoreProgressBar
                            label="内容完整性"
                            score={analysis.contentScore || 0}
                            maxScore={15}
                        />
                        <ScoreProgressBar
                            label="结构清晰度"
                            score={analysis.structureScore || 0}
                            maxScore={15}
                        />
                        <ScoreProgressBar
                            label="表达专业性"
                            score={analysis.expressionScore || 0}
                            maxScore={10}
                        />
                    </div>
                </Card>
            </div>

            {/* 逐条优化与改写建议 */}
            <Card className="space-y-5">
                <div className="flex flex-wrap items-center justify-between gap-3">
                    <div>
                        <h3 className="text-sm font-semibold text-(--text)">逐条优化与改写建议</h3>
                        <p className="text-xs text-(--text-muted) mt-0.5">
                            建议优先解决高优先级问题，优化后可重新上传或重新诊断验证提升幅度
                        </p>
                    </div>

                    {suggestionsByPriority.total > 0 && (
                        <div
                            role="tablist"
                            aria-label="建议优先级筛选"
                            className="inline-flex items-center gap-1 p-1 rounded-full bg-(--surface-sunken) border border-(--border)"
                        >
                            {(
                                [
                                    {id: 'all', label: '全部', count: suggestionsByPriority.total},
                                    {id: '高', label: '高优', count: suggestionsByPriority.高.length},
                                    {id: '中', label: '中优', count: suggestionsByPriority.中.length},
                                    {id: '低', label: '低优', count: suggestionsByPriority.低.length},
                                ] as const
                            ).map((tab) => {
                                if (tab.id !== 'all' && tab.count === 0) return null;
                                const active = priorityFilter === tab.id;
                                return (
                                    <button
                                        key={tab.id}
                                        type="button"
                                        role="tab"
                                        aria-selected={active}
                                        onClick={() => setPriorityFilter(tab.id)}
                                        className={[
                                            'px-2.5 py-1 rounded-full text-xs font-medium transition-colors cursor-pointer',
                                            active
                                                ? 'bg-(--surface) text-(--text) shadow-xs'
                                                : 'text-(--text-muted) hover:text-(--text)',
                                        ].join(' ')}
                                    >
                                        {tab.label} ({tab.count})
                                    </button>
                                );
                            })}
                        </div>
                    )}
                </div>

                {suggestionsByPriority.total === 0 ? (
                    <p className="text-sm text-(--text-muted) py-6 text-center">暂无改进建议</p>
                ) : (
                    <div className="space-y-5">
                        {visiblePriorities.map((priority) => {
                            const items = suggestionsByPriority[priority];
                            if (items.length === 0) return null;
                            const meta = PRIORITY_META[priority];
                            return (
                                <div key={priority} className="space-y-2.5">
                                    <div className="flex items-center gap-2">
                                        <Badge variant={meta.badge}>{meta.label}</Badge>
                                        <span className="text-xs font-mono text-(--text-muted)">
                                            {items.length} 条
                                        </span>
                                    </div>
                                    <div className="space-y-2.5">
                                        {items.map((s, idx) => (
                                            <div
                                                key={idx}
                                                className={`rounded-xl border border-(--border) border-l-[3px] ${meta.border} bg-(--surface) px-4 py-3.5`}
                                            >
                                                <div className="flex flex-wrap items-center gap-2 mb-1.5">
                                                    <span className="text-sm font-semibold text-(--text)">
                                                        {s.issue || '优化建议'}
                                                    </span>
                                                    {s.category && (
                                                        <Badge variant="neutral">{s.category}</Badge>
                                                    )}
                                                </div>
                                                <p className="text-sm text-(--text-subtle) leading-relaxed">
                                                    {s.recommendation}
                                                </p>
                                            </div>
                                        ))}
                                    </div>
                                </div>
                            );
                        })}
                    </div>
                )}
            </Card>
        </div>
    );
}
