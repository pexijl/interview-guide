import {useMemo} from 'react';
import {AlertCircle, CheckCircle2, Download, RefreshCw, Sparkles} from 'lucide-react';
import type {AnalyzeStatus} from '../api/history';
import {formatDateTime} from '../utils/date';
import {getScoreColor, getScoreTextColor, getScoreTierLabel} from '../utils/score';
import RadarChart from './RadarChart';
import ScoreProgressBar from './ScoreProgressBar';
import {Badge, Button, Card} from './ui';

interface AnalysisPanelProps {
    analysis: any;
    analyzeStatus?: AnalyzeStatus;
    analyzeError?: string;
    onExport: () => void;
    exporting: boolean;
    onReanalyze?: () => void;
    reanalyzing?: boolean;
}

const PRIORITY_META: Record<
    string,
    { label: string; border: string; badge: 'danger' | 'warning' | 'info' }
> = {
    高: {label: '高优先级', border: 'border-l-[var(--danger)]', badge: 'danger'},
    中: {label: '中优先级', border: 'border-l-[var(--warning)]', badge: 'warning'},
    低: {label: '低优先级', border: 'border-l-[var(--info)]', badge: 'info'},
};

export default function AnalysisPanel({
                                          analysis,
                                          analyzeStatus,
                                          analyzeError,
                                          onExport,
                                          exporting,
                                          onReanalyze,
                                          reanalyzing,
                                      }: AnalysisPanelProps) {
    const isProcessing =
        analyzeStatus === 'PENDING'
        || analyzeStatus === 'PROCESSING'
        || (analyzeStatus === undefined && !analysis);
    const isValid = Boolean(analysis && typeof analysis.overallScore === 'number');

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
        const list: any[] = analysis?.suggestions ?? [];
        return {
            高: list.filter((s) => s.priority === '高'),
            中: list.filter((s) => s.priority === '中'),
            低: list.filter((s) => s.priority === '低'),
        };
    }, [analysis]);

    if (isProcessing) {
        return (
            <Card className="py-16 text-center space-y-3">
                <div
                    className="mx-auto w-10 h-10 rounded-full border-2 border-(--border) border-t-(--text) animate-spin"/>
                <h3 className="text-base font-semibold text-(--text)">
                    {analyzeStatus === 'PROCESSING' ? '正在深度分析简历...' : '排队等待 AI 分析...'}
                </h3>
                <p className="text-xs text-(--text-muted)">页面会自动刷新结果，无需手动操作</p>
            </Card>
        );
    }

    if (analyzeStatus === 'FAILED' || !isValid) {
        return (
            <Card className="py-14 text-center space-y-4">
                <AlertCircle className="w-10 h-10 text-(--danger) mx-auto"/>
                <div>
                    <h3 className="text-base font-semibold text-(--text)">简历分析失败</h3>
                    <p className="text-sm text-(--text-muted) mt-1">
                        {analyzeError || analysis?.summary || 'AI 服务暂时不可用，请稍后重试'}
                    </p>
                </div>
                {onReanalyze && (
                    <Button loading={reanalyzing} onClick={onReanalyze}>
                        <RefreshCw className="w-4 h-4"/>
                        重新分析
                    </Button>
                )}
            </Card>
        );
    }

    const overall = analysis.overallScore ?? 0;

    return (
        <div className="space-y-6">
            {/* 顶部双栏：总评 + 雷达与维度分 */}
            <div className="grid grid-cols-1 lg:grid-cols-12 gap-5">
                <Card className="lg:col-span-6 flex flex-col justify-between gap-5">
                    <div className="flex items-center justify-between gap-3">
                        <div className="flex items-center gap-2">
                            <Sparkles className="w-4 h-4 text-(--text)"/>
                            <h3 className="text-sm font-semibold text-(--text)">AI 综合评估</h3>
                        </div>
                        <div className="flex items-center gap-1.5">
                            {onReanalyze && (
                                <Button size="sm" variant="ghost" loading={reanalyzing} onClick={onReanalyze}>
                                    <RefreshCw className="w-3.5 h-3.5"/>
                                    重新分析
                                </Button>
                            )}
                            <Button size="sm" variant="secondary" loading={exporting} onClick={onExport}>
                                <Download className="w-3.5 h-3.5"/>
                                导出 PDF
                            </Button>
                        </div>
                    </div>

                    {/* 总分与档位 */}
                    <div
                        className="flex items-baseline justify-between gap-4 py-4 px-5 rounded-md bg-(--surface-sunken) border border-(--border)">
                        <div className="flex items-baseline gap-2">
                            <span
                                className={`font-bold tabular-nums leading-none ${getScoreTextColor(overall)}`}
                                style={{fontSize: 'var(--type-score-size)'}}
                            >
                                {overall}
                            </span>
                            <span className="text-sm text-(--text-muted) font-mono">/ 100</span>
                        </div>
                        <div className="text-right">
                            <span
                                className={`inline-block px-2.5 py-0.5 rounded-full text-xs font-semibold ${getScoreColor(overall)}`}>
                                {getScoreTierLabel(overall)}
                            </span>
                            {analysis.analyzedAt && (
                                <p className="text-[11px] font-mono text-(--text-muted) mt-1">
                                    {formatDateTime(analysis.analyzedAt)}
                                </p>
                            )}
                        </div>
                    </div>

                    {/* 评价正文 */}
                    <div
                        className="rounded-md p-4 border border-(--border) text-sm text-(--text) leading-relaxed"
                        style={{background: 'var(--gradient-ai-subtle)'}}
                    >
                        {analysis.summary}
                    </div>

                    {/* 优势亮点 */}
                    {analysis.strengths?.length > 0 && (
                        <div className="space-y-2">
                            <p className="text-xs font-medium text-(--text-muted)">优势亮点</p>
                            <div className="flex flex-wrap gap-1.5">
                                {analysis.strengths.map((item: string, idx: number) => (
                                    <Badge key={idx} variant="success">
                                        <CheckCircle2 className="w-3 h-3"/>
                                        {item}
                                    </Badge>
                                ))}
                            </div>
                        </div>
                    )}
                </Card>

                <Card className="lg:col-span-6 space-y-4">
                    <h3 className="text-sm font-semibold text-(--text)">多维度能力分布</h3>
                    <RadarChart data={radarData} height={260}/>
                    <div className="grid grid-cols-1 sm:grid-cols-2 gap-2.5">
                        <ScoreProgressBar
                            label="项目经验"
                            score={analysis.projectScore || 0}
                            maxScore={40}
                            className="sm:col-span-2"
                        />
                        <ScoreProgressBar label="技能匹配" score={analysis.skillMatchScore || 0} maxScore={20}/>
                        <ScoreProgressBar label="内容完整性" score={analysis.contentScore || 0} maxScore={15}/>
                        <ScoreProgressBar label="结构清晰度" score={analysis.structureScore || 0} maxScore={15}/>
                        <ScoreProgressBar label="表达专业性" score={analysis.expressionScore || 0} maxScore={10}/>
                    </div>
                </Card>
            </div>

            {/* 改进建议 */}
            <Card className="space-y-5">
                <div className="flex items-center justify-between">
                    <h3 className="text-sm font-semibold text-(--text)">改进建议</h3>
                    <span className="text-xs font-mono text-(--text-muted)">
                        共 {analysis.suggestions?.length ?? 0} 条
                    </span>
                </div>
                {!analysis.suggestions?.length ? (
                    <p className="text-sm text-(--text-muted) py-6 text-center">暂无改进建议</p>
                ) : (
                    <div className="space-y-5">
                        {(['高', '中', '低'] as const).map((priority) => {
                            const items = suggestionsByPriority[priority];
                            if (items.length === 0) return null;
                            const meta = PRIORITY_META[priority];
                            return (
                                <div key={priority} className="space-y-2.5">
                                    <div className="flex items-center gap-2">
                                        <Badge variant={meta.badge}>{meta.label}</Badge>
                                        <span className="text-xs text-(--text-muted)">{items.length} 条</span>
                                    </div>
                                    <div className="space-y-2">
                                        {items.map((s: any, idx: number) => (
                                            <div
                                                key={idx}
                                                className={`rounded-md border border-(--border) border-l-[3px] ${meta.border} bg-(--surface) px-4 py-3`}
                                            >
                                                <div className="flex items-center gap-2 mb-1">
                                                    <span className="text-sm font-semibold text-(--text)">
                                                        {s.issue || '优化建议'}
                                                    </span>
                                                    {s.category && <Badge variant="neutral">{s.category}</Badge>}
                                                </div>
                                                <p className="text-sm text-(--text-subtle) leading-relaxed">
                                                    {s.recommendation || String(s)}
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
