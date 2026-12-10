import {useEffect, useRef, useState} from 'react';
import {AlertCircle, BarChart3, CheckCircle2, Layers, Loader2, Play, Settings2, Sparkles, Tag,} from 'lucide-react';
import {knowledgeBaseApi, type KnowledgeBaseItem,} from '../../api/knowledgebase';
import {isQuestionGenerationActive} from '../../pages/questionGenerationStatus';
import {getFileFormatInfo} from '../../pages/knowledgeBaseLibrary';
import {
    EMPTY_QUESTION_BANK_STATS,
    type QuestionBankStats,
    reduceQuestionBankStats,
} from '../../pages/specializedInterview';
import {Badge, Button} from '../ui';

const FORMAT_TONE_CLASS: Record<string, string> = {
    danger: 'bg-(--danger-soft) text-(--danger) border-[color-mix(in_srgb,var(--danger)_25%,transparent)]',
    info: 'bg-(--info-soft) text-(--info) border-[color-mix(in_srgb,var(--info)_25%,transparent)]',
    success: 'bg-(--success-soft) text-(--success) border-[color-mix(in_srgb,var(--success)_25%,transparent)]',
    warning: 'bg-(--warning-soft) text-(--warning) border-[color-mix(in_srgb,var(--warning)_25%,transparent)]',
    neutral: 'bg-(--surface-sunken) text-(--text-subtle) border-(--border)',
};

interface KnowledgeBaseCardProps {
    kb: KnowledgeBaseItem;
    onStart: (kb: KnowledgeBaseItem) => void;
    onGenerate: (kb: KnowledgeBaseItem) => void;
    onManage: (kb: KnowledgeBaseItem) => void;
    onViewHistory?: (kb: KnowledgeBaseItem) => void;
    onStatsLoaded?: (kbId: number, stats: QuestionBankStats) => void;
}

export default function KnowledgeBaseCard({
                                              kb,
                                              onStart,
                                              onGenerate,
                                              onManage,
                                              onViewHistory,
                                              onStatsLoaded,
                                          }: KnowledgeBaseCardProps) {
    const ref = useRef<HTMLDivElement>(null);
    const onStatsLoadedRef = useRef(onStatsLoaded);
    onStatsLoadedRef.current = onStatsLoaded;

    const [stats, setStats] = useState<QuestionBankStats | null>(null);
    const [loading, setLoading] = useState(false);

    useEffect(() => {
        const node = ref.current;
        if (!node) return;

        let cancelled = false;
        const fetchStats = () => {
            setLoading(true);
            knowledgeBaseApi
                .listQuestions(kb.id)
                .then((list) => {
                    if (cancelled) return;
                    const nextStats = reduceQuestionBankStats(list);
                    setStats(nextStats);
                    onStatsLoadedRef.current?.(kb.id, nextStats);
                })
                .catch(() => {
                    if (cancelled) return;
                    const fallback = {...EMPTY_QUESTION_BANK_STATS};
                    setStats(fallback);
                    onStatsLoadedRef.current?.(kb.id, fallback);
                })
                .finally(() => {
                    if (!cancelled) setLoading(false);
                });
        };

        if (typeof IntersectionObserver === 'undefined') {
            fetchStats();
            return () => {
                cancelled = true;
            };
        }

        const observer = new IntersectionObserver(
            (entries) => {
                if (entries.some((entry) => entry.isIntersecting)) {
                    observer.disconnect();
                    fetchStats();
                }
            },
            {rootMargin: '400px'}
        );
        observer.observe(node);

        return () => {
            cancelled = true;
            observer.disconnect();
        };
    }, [kb.id, kb.questionGenStatus]);

    const formatInfo = getFileFormatInfo(kb.originalFilename, kb.contentType);
    const generating = isQuestionGenerationActive(kb.questionGenStatus);
    const statsReady = stats !== null && !loading;
    const hasActiveQuestions = Boolean(statsReady && stats.active > 0);
    const hasDraftOnly = Boolean(statsReady && stats.active === 0 && stats.draft > 0);
    const isFailed = kb.questionGenStatus === 'FAILED';

    const statsCell = loading || !stats
        ? {total: '–' as string | number, draft: '–', active: '–', archived: '–'}
        : stats;

    return (
        <article
            ref={ref}
            className="group rounded-(--radius-lg) border border-(--border) bg-(--surface) p-5 flex flex-col justify-between gap-4 hover:border-(--border-color-strong) hover:shadow-(--shadow-sm) transition-all"
        >
            <div className="space-y-3.5">
                {/* 顶栏：文件格式 + 名称 + 状态徽章 */}
                <div className="flex items-start justify-between gap-2.5">
                    <div className="flex items-start gap-3 min-w-0">
                        <span
                            className={`w-10 h-10 rounded-xl border font-mono text-[11px] font-bold flex items-center justify-center shrink-0 ${FORMAT_TONE_CLASS[formatInfo.tone]}`}
                        >
                            {formatInfo.ext}
                        </span>
                        <div className="min-w-0">
                            <h3 className="text-sm font-semibold text-(--text) truncate leading-snug" title={kb.name}>
                                {kb.name}
                            </h3>
                            <p className="text-xs text-(--text-muted) truncate mt-0.5" title={kb.originalFilename}>
                                {kb.originalFilename}
                            </p>
                        </div>
                    </div>

                    {generating ? (
                        <Badge variant="info" className="shrink-0">
                            <Loader2 className="w-3 h-3 animate-spin"/>
                            {kb.questionGenStatus === 'QUEUED' ? '排队出题' : '出题中'}
                        </Badge>
                    ) : isFailed ? (
                        <Badge variant="danger" className="shrink-0">
                            <span className="w-1.5 h-1.5 rounded-full bg-(--danger)"/>
                            出题失败
                        </Badge>
                    ) : !statsReady ? (
                        <Badge variant="neutral" className="shrink-0">统计中</Badge>
                    ) : hasActiveQuestions ? (
                        <Badge variant="success" className="shrink-0">
                            <span className="w-1.5 h-1.5 rounded-full bg-(--success)"/>
                            可面试
                        </Badge>
                    ) : hasDraftOnly ? (
                        <Badge variant="warning" className="shrink-0">
                            <span className="w-1.5 h-1.5 rounded-full bg-(--warning)"/>
                            待启用
                        </Badge>
                    ) : (
                        <Badge variant="neutral" className="shrink-0">待出题</Badge>
                    )}
                </div>

                {/* 分类与向量切片元数据 */}
                <div className="flex flex-wrap items-center gap-2 text-xs text-(--text-muted)">
                    <span
                        className="inline-flex items-center gap-1 px-2 py-0.5 rounded-full bg-(--surface-sunken) border border-(--border) text-(--text-subtle)">
                        <Tag className="w-3 h-3 text-(--text-muted)"/>
                        {kb.category || '未分类'}
                    </span>
                    <span className="inline-flex items-center gap-1 font-mono tabular-nums">
                        <Layers className="w-3 h-3"/>
                        {kb.chunkCount > 0 ? `${kb.chunkCount} 切片` : '已索引'}
                    </span>
                </div>

                {/* 出题失败原因提示 */}
                {isFailed && kb.questionGenError && (
                    <div
                        className="p-2.5 rounded-xl bg-(--danger-soft) border border-[color-mix(in_srgb,var(--danger)_25%,transparent)] text-xs text-(--danger) flex items-start gap-2">
                        <AlertCircle className="w-3.5 h-3.5 shrink-0 mt-0.5"/>
                        <span className="line-clamp-2 leading-relaxed">{kb.questionGenError}</span>
                    </div>
                )}

                {/* 题目状态四宫格 */}
                <div className="grid grid-cols-4 gap-2 text-center">
                    <StatCell label="总题数" value={statsCell.total}/>
                    <StatCell label="草稿" value={statsCell.draft} tone={hasDraftOnly ? 'warning' : 'default'}/>
                    <StatCell label="已启用" value={statsCell.active}
                              tone={hasActiveQuestions ? 'success' : 'default'}/>
                    <StatCell label="已归档" value={statsCell.archived}/>
                </div>
            </div>

            {/* 底部操作区 */}
            <div className="pt-3 border-t border-(--border) space-y-2">
                {generating ? (
                    <Button variant="ai" fullWidth disabled>
                        <Loader2 className="w-4 h-4 animate-spin"/>
                        AI 正在生成专项题库...
                    </Button>
                ) : !statsReady ? (
                    <Button variant="secondary" fullWidth disabled>
                        <Loader2 className="w-4 h-4 animate-spin"/>
                        正在加载题库统计...
                    </Button>
                ) : hasActiveQuestions ? (
                    <Button
                        variant="primary"
                        fullWidth
                        onClick={() => onStart(kb)}
                    >
                        <Play className="w-4 h-4"/>
                        开始专项面试
                    </Button>
                ) : hasDraftOnly ? (
                    <Button
                        variant="secondary"
                        fullWidth
                        onClick={() => onManage(kb)}
                    >
                        <CheckCircle2 className="w-4 h-4 text-(--warning)"/>
                        审核并启用 {stats?.draft} 道草稿题
                    </Button>
                ) : (
                    <Button
                        variant="ai"
                        fullWidth
                        onClick={() => onGenerate(kb)}
                    >
                        <Sparkles className="w-4 h-4"/>
                        AI 生成专项题库
                    </Button>
                )}

                <div className={`grid gap-2 ${onViewHistory ? 'grid-cols-3' : 'grid-cols-2'}`}>
                    <button
                        type="button"
                        onClick={() => onGenerate(kb)}
                        disabled={generating}
                        className="inline-flex items-center justify-center gap-1 px-2.5 py-1.5 rounded-xl border border-(--border) bg-(--surface) text-xs font-medium text-(--text-subtle) hover:text-(--text) hover:bg-(--surface-sunken) disabled:opacity-45 disabled:cursor-not-allowed whitespace-nowrap transition-colors cursor-pointer"
                    >
                        {generating ? (
                            <Loader2 className="w-3.5 h-3.5 animate-spin"/>
                        ) : (
                            <Sparkles className="w-3.5 h-3.5"/>
                        )}
                        {generating ? '生成中' : 'AI 补题'}
                    </button>

                    <button
                        type="button"
                        onClick={() => onManage(kb)}
                        className="inline-flex items-center justify-center gap-1 px-2.5 py-1.5 rounded-xl border border-(--border) bg-(--surface) text-xs font-medium text-(--text-subtle) hover:text-(--text) hover:bg-(--surface-sunken) whitespace-nowrap transition-colors cursor-pointer"
                    >
                        <Settings2 className="w-3.5 h-3.5"/>
                        管理题库
                    </button>

                    {onViewHistory && (
                        <button
                            type="button"
                            onClick={() => onViewHistory(kb)}
                            className="inline-flex items-center justify-center gap-1 px-2.5 py-1.5 rounded-xl border border-(--border) bg-(--surface) text-xs font-medium text-(--text-subtle) hover:text-(--text) hover:bg-(--surface-sunken) whitespace-nowrap transition-colors cursor-pointer"
                        >
                            <BarChart3 className="w-3.5 h-3.5"/>
                            复盘记录
                        </button>
                    )}
                </div>
            </div>
        </article>
    );
}

function StatCell({
                      label,
                      value,
                      tone = 'default',
                  }: {
    label: string;
    value: string | number;
    tone?: 'default' | 'success' | 'warning';
}) {
    const valueClass =
        tone === 'success'
            ? 'text-(--success)'
            : tone === 'warning'
                ? 'text-(--warning)'
                : 'text-(--text)';

    return (
        <div className="rounded-lg bg-(--surface-sunken) border border-(--border) py-2 px-1">
            <p className={`font-mono text-base font-bold tabular-nums leading-tight ${valueClass}`}>
                {value}
            </p>
            <p className="text-[11px] text-(--text-muted) mt-0.5">{label}</p>
        </div>
    );
}
