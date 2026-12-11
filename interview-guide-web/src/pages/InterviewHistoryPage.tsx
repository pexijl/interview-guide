import {useCallback, useEffect, useMemo, useRef, useState} from 'react';
import {useNavigate} from 'react-router-dom';
import {CartesianGrid, Line, LineChart, ReferenceLine, ResponsiveContainer, Tooltip, XAxis, YAxis,} from 'recharts';
import {
    AlertCircle,
    ArrowDownRight,
    ArrowLeft,
    ArrowRight,
    ArrowUpRight,
    BookOpen,
    CheckCircle2,
    ClipboardCheck,
    Clock,
    FileDown,
    FileText,
    LayoutGrid,
    List,
    Loader2,
    Mic,
    Play,
    RefreshCw,
    RotateCcw,
    Search,
    Sparkles,
    Tag,
    Trash2,
    TrendingUp,
    X,
} from 'lucide-react';
import {historyApi} from '../api/history';
import {interviewApi, type TextSessionMeta} from '../api/interview';
import {skillApi, type SkillDTO} from '../api/skill';
import {type SessionMeta, voiceInterviewApi} from '../api/voiceInterview';
import DeleteConfirmDialog from '../components/DeleteConfirmDialog';
import {Badge, Button, Card, Input, Select, useToast} from '../components/ui';
import {CHART_AXIS_TICK, CHART_COLORS, CHART_GRID_STROKE, CHART_TOOLTIP_STYLE,} from '../utils/chartTheme';
import {formatDate, formatDateOnly} from '../utils/date';
import {getScoreColor, getScoreProgressColor, getScoreTextColor, getScoreTierLabel,} from '../utils/score';
import {getTemplateName} from '../utils/voiceInterview';
import {
    calculateInterviewStats,
    getKnowledgeBaseInterviewCategoryLabel,
    isCompletedStatus,
    isEvaluateCompleted,
} from './interviewHistoryStats.ts';
import {computeReviewInsights, type ReviewSort, type ReviewViewMode, sortReviewItems,} from './interviewReview.ts';
import {getVoiceEvaluationPresentation, shouldRefreshVoiceEvaluationPresentation,} from './voiceEvaluationStatus.ts';

type InterviewTypeFilter = 'all' | 'text' | 'voice';
type TimeRange = 'all' | '7d' | '30d' | '90d';
type CompletionFilter = 'all' | 'inProgress' | 'completed';

const TIME_RANGE_OPTIONS: { value: TimeRange; label: string }[] = [
    {value: 'all', label: '全部时间'},
    {value: '7d', label: '近 7 天'},
    {value: '30d', label: '近 30 天'},
    {value: '90d', label: '近 90 天'},
];

const COMPLETION_OPTIONS: { value: CompletionFilter; label: string }[] = [
    {value: 'all', label: '全部状态'},
    {value: 'completed', label: '已出报告'},
    {value: 'inProgress', label: '进行中 / 待完成'},
];

const ALL_DIRECTIONS_LABEL = '全部方向';
const ALL_DIRECTIONS_VALUE = '__all_directions__';

interface UnifiedInterviewItem {
    id: string;
    type: 'text' | 'voice';
    sourceType?: string | null;
    title: string;
    sessionId: string;
    status: string;
    evaluateStatus?: string;
    evaluateError?: string;
    evaluateStatusUpdatedAt?: string;
    overallScore: number | null;
    totalQuestions?: number;
    actualDuration?: number;
    createdAt: string;
    resumeId?: number;
    knowledgeBaseId?: number;
    interviewCategory?: string | null;
    voiceSessionId?: number;
}

interface InterviewHistoryPageProps {
    onBack: () => void;
    onViewInterview: (sessionId: string, resumeId?: number) => void;
    onRestartInterview?: (resumeId: number) => void;
    onContinueInterview?: (sessionId: string) => void;
    knowledgeBaseId?: number;
}

function isLiveStatus(status: string): boolean {
    return status === 'IN_PROGRESS' || status === 'PAUSED';
}

function isEvaluating(item: UnifiedInterviewItem): boolean {
    return item.evaluateStatus === 'PENDING' || item.evaluateStatus === 'PROCESSING';
}

function isEvaluateFailed(item: UnifiedInterviewItem): boolean {
    return item.evaluateStatus === 'FAILED';
}

function getItemEvaluationPresentation(item: UnifiedInterviewItem) {
    return getVoiceEvaluationPresentation({
        status: item.evaluateStatus,
        statusUpdatedAt: item.evaluateStatusUpdatedAt,
    });
}

function isVoiceEvaluationRetryable(item: UnifiedInterviewItem): boolean {
    return item.type === 'voice' && getItemEvaluationPresentation(item).retryable;
}

function formatDuration(seconds?: number): string {
    if (!seconds || seconds <= 0) return '—';
    const mins = Math.floor(seconds / 60);
    const secs = seconds % 60;
    if (mins === 0) return `${secs} 秒`;
    return `${mins} 分 ${secs} 秒`;
}

function itemsEqual(a: UnifiedInterviewItem[], b: UnifiedInterviewItem[]): boolean {
    if (a.length !== b.length) return false;
    for (let i = 0; i < a.length; i++) {
        const ai = a[i];
        const bi = b[i];
        if (
            ai.id !== bi.id
            || ai.status !== bi.status
            || ai.evaluateStatus !== bi.evaluateStatus
            || ai.evaluateStatusUpdatedAt !== bi.evaluateStatusUpdatedAt
            || ai.overallScore !== bi.overallScore
        ) {
            return false;
        }
    }
    return true;
}

export default function InterviewHistoryPage({
                                                 onBack,
                                                 onViewInterview,
                                                 onRestartInterview,
                                                 onContinueInterview,
                                                 knowledgeBaseId,
                                             }: InterviewHistoryPageProps) {
    const toast = useToast();
    const navigate = useNavigate();

    const knowledgeBaseFilterId = knowledgeBaseId ?? null;
    const isKnowledgeBaseView =
        knowledgeBaseFilterId !== null && !Number.isNaN(knowledgeBaseFilterId);

    const [items, setItems] = useState<UnifiedInterviewItem[]>([]);
    const [loading, setLoading] = useState(true);
    const [refreshing, setRefreshing] = useState(false);

    const [searchTerm, setSearchTerm] = useState('');
    const [typeFilter, setTypeFilter] = useState<InterviewTypeFilter>('all');
    const [categoryFilter, setCategoryFilter] = useState<string>('all');
    const [timeFilter, setTimeFilter] = useState<TimeRange>('all');
    const [completionFilter, setCompletionFilter] = useState<CompletionFilter>('all');
    const [sort, setSort] = useState<ReviewSort>('newest');
    const [viewMode, setViewMode] = useState<ReviewViewMode>('grid');

    const [deletingSessionId, setDeletingSessionId] = useState<string | null>(null);
    const [deleteItem, setDeleteItem] = useState<UnifiedInterviewItem | null>(null);
    const [exporting, setExporting] = useState<string | null>(null);
    const [retryingVoiceSessionId, setRetryingVoiceSessionId] = useState<number | null>(null);

    const pollingRef = useRef<number | null>(null);
    const skillsRef = useRef<SkillDTO[]>([]);
    const skillsLoadedRef = useRef(false);

    const hasActiveFilters =
        typeFilter !== 'all'
        || searchTerm.trim().length > 0
        || categoryFilter !== 'all'
        || timeFilter !== 'all'
        || completionFilter !== 'all';

    const resetAllFilters = () => {
        setTypeFilter('all');
        setSearchTerm('');
        setCategoryFilter('all');
        setTimeFilter('all');
        setCompletionFilter('all');
    };

    const loadTextInterviews = async (skills: SkillDTO[]): Promise<UnifiedInterviewItem[]> => {
        try {
            const sessions = await interviewApi.listSessions();
            return sessions.map((session: TextSessionMeta) => ({
                id: session.sessionId,
                type: 'text' as const,
                sourceType: session.sourceType,
                title:
                    session.sourceType === 'KNOWLEDGE_BASE'
                        ? `${getTemplateName(session.skillId, skills)} · 知识库专项`
                        : getTemplateName(session.skillId, skills),
                sessionId: session.sessionId,
                status: session.status,
                evaluateStatus: session.evaluateStatus ?? undefined,
                evaluateError: session.evaluateError ?? undefined,
                overallScore: session.overallScore,
                totalQuestions: session.totalQuestions,
                createdAt: session.createdAt,
                resumeId: session.resumeId ?? undefined,
                knowledgeBaseId: session.knowledgeBaseId ?? undefined,
                interviewCategory: session.interviewCategory ?? null,
            }));
        } catch {
            return [];
        }
    };

    const loadVoiceInterviews = async (): Promise<UnifiedInterviewItem[]> => {
        try {
            const sessions = await voiceInterviewApi.getAllSessions();
            return sessions.map((session: SessionMeta) => ({
                id: `voice-${session.sessionId}`,
                type: 'voice' as const,
                title: session.roleType,
                sessionId: String(session.sessionId),
                status: session.status,
                evaluateStatus: session.evaluateStatus,
                evaluateError: session.evaluateError,
                evaluateStatusUpdatedAt: session.updatedAt,
                overallScore: null,
                actualDuration: session.actualDuration,
                createdAt: session.createdAt,
                voiceSessionId: session.sessionId,
            }));
        } catch {
            return [];
        }
    };

    const loadAll = useCallback(
        async (options?: { isPolling?: boolean; isManual?: boolean }) => {
            const isPolling = Boolean(options?.isPolling);
            const isManual = Boolean(options?.isManual);

            if (isManual) setRefreshing(true);
            else if (!isPolling) setLoading(true);

            try {
                if (!skillsLoadedRef.current) {
                    skillsRef.current = await skillApi.listSkills().catch(() => [] as SkillDTO[]);
                    skillsLoadedRef.current = true;
                }
                const loadedSkills = skillsRef.current;
                const [textInterviews, voiceSessions] = await Promise.all([
                    loadTextInterviews(loadedSkills),
                    isKnowledgeBaseView ? Promise.resolve([]) : loadVoiceInterviews(),
                ]);
                const scopedTextInterviews = isKnowledgeBaseView
                    ? textInterviews.filter((item) => item.knowledgeBaseId === knowledgeBaseFilterId)
                    : textInterviews.filter((item) => item.sourceType !== 'KNOWLEDGE_BASE');

                const voiceWithNames = voiceSessions.map((item) => {
                    const skillName = getTemplateName(item.title, loadedSkills);
                    return skillName !== item.title ? {...item, title: skillName} : item;
                });

                const all = [...scopedTextInterviews, ...voiceWithNames];
                all.sort(
                    (a, b) => new Date(b.createdAt).getTime() - new Date(a.createdAt).getTime()
                );

                setItems((prev) => {
                    const hasActiveEvaluation = all.some((item) =>
                        shouldRefreshVoiceEvaluationPresentation(item.evaluateStatus)
                    );
                    if (isPolling && itemsEqual(prev, all) && !hasActiveEvaluation) return prev;
                    return all;
                });
            } catch (err) {
                console.error('加载面试复盘失败', err);
                if (!isPolling) toast.error('加载面试复盘失败，请稍后重试');
            } finally {
                if (isManual) setRefreshing(false);
                else if (!isPolling) setLoading(false);
            }
        },
        [isKnowledgeBaseView, knowledgeBaseFilterId, toast]
    );

    useEffect(() => {
        void loadAll();
    }, [loadAll]);

    useEffect(() => {
        const hasEvaluating = items.some((i) => isEvaluating(i));

        if (hasEvaluating && !pollingRef.current) {
            pollingRef.current = window.setInterval(() => {
                if (!document.hidden) {
                    void loadAll({isPolling: true});
                }
            }, 3000);
        } else if (!hasEvaluating && pollingRef.current) {
            clearInterval(pollingRef.current);
            pollingRef.current = null;
        }

        return () => {
            if (pollingRef.current) {
                clearInterval(pollingRef.current);
                pollingRef.current = null;
            }
        };
    }, [items, loadAll]);

    const handleContinueClick = (item: UnifiedInterviewItem, e?: React.MouseEvent) => {
        e?.stopPropagation();
        if (item.type === 'voice' && item.voiceSessionId) {
            navigate('/voice-interview', {state: {voiceSessionId: item.voiceSessionId}});
            return;
        }
        if (item.sourceType === 'KNOWLEDGE_BASE') {
            navigate(`/knowledgebase-interview/${item.sessionId}`, {
                state: {knowledgeBaseId: item.knowledgeBaseId},
            });
            return;
        }
        onContinueInterview?.(item.sessionId);
    };

    const handleRowClick = (item: UnifiedInterviewItem) => {
        if (item.type === 'text') {
            if (!isCompletedStatus(item.status) && !isEvaluateCompleted(item) && onContinueInterview) {
                handleContinueClick(item);
                return;
            }
            onViewInterview(item.sessionId, item.resumeId);
        } else if (item.voiceSessionId) {
            if (isLiveStatus(item.status)) {
                navigate('/voice-interview', {state: {voiceSessionId: item.voiceSessionId}});
            } else {
                navigate(`/voice-interview/${item.voiceSessionId}/evaluation`);
            }
        }
    };

    const handleDeleteClick = (item: UnifiedInterviewItem, e: React.MouseEvent) => {
        e.stopPropagation();
        setDeleteItem(item);
    };

    const handleDeleteConfirm = async () => {
        if (!deleteItem) return;
        setDeletingSessionId(deleteItem.sessionId);
        try {
            if (deleteItem.type === 'voice' && deleteItem.voiceSessionId) {
                await voiceInterviewApi.deleteSession(deleteItem.voiceSessionId);
            } else {
                await historyApi.deleteInterview(deleteItem.sessionId);
            }
            toast.success('复盘记录已删除');
            await loadAll();
            setDeleteItem(null);
        } catch (err) {
            toast.error(err instanceof Error ? err.message : '删除失败，请稍后重试');
        } finally {
            setDeletingSessionId(null);
        }
    };

    const handleExport = async (sessionId: string, e: React.MouseEvent) => {
        e.stopPropagation();
        setExporting(sessionId);
        try {
            const blob = await historyApi.exportInterviewPdf(sessionId);
            const url = window.URL.createObjectURL(blob);
            const a = document.createElement('a');
            a.href = url;
            a.download = `面试复盘报告_${sessionId.slice(-8)}.pdf`;
            document.body.appendChild(a);
            a.click();
            document.body.removeChild(a);
            window.URL.revokeObjectURL(url);
        } catch {
            toast.error('导出失败，请重试');
        } finally {
            setExporting(null);
        }
    };

    const handleRetryVoiceEvaluation = async (
        item: UnifiedInterviewItem,
        e: React.MouseEvent
    ) => {
        e.stopPropagation();
        if (!item.voiceSessionId) return;

        setRetryingVoiceSessionId(item.voiceSessionId);
        try {
            await voiceInterviewApi.generateEvaluation(item.voiceSessionId);
            toast.success('已重新提交语音评估任务');
            await loadAll({isPolling: true});
        } catch {
            toast.error('重新生成评估失败，请稍后再试');
        } finally {
            setRetryingVoiceSessionId(null);
        }
    };

    // 统一筛选（支持类型、关键词、时间范围、状态；知识库视图额外支持方向）
    const filtered = useMemo(() => {
        const query = searchTerm.trim().toLowerCase();
        const now = Date.now();

        const matched = items.filter((item) => {
            if (!isKnowledgeBaseView && typeFilter !== 'all' && item.type !== typeFilter) {
                return false;
            }
            if (query && !item.title.toLowerCase().includes(query)) {
                return false;
            }
            if (timeFilter !== 'all') {
                const days = timeFilter === '7d' ? 7 : timeFilter === '30d' ? 30 : 90;
                const cutoff = now - days * 86_400_000;
                if (new Date(item.createdAt).getTime() < cutoff) return false;
            }
            if (completionFilter !== 'all') {
                const completed = isEvaluateCompleted(item);
                if (completionFilter === 'completed' && !completed) return false;
                if (completionFilter === 'inProgress' && completed) return false;
            }
            if (isKnowledgeBaseView) {
                if (categoryFilter === ALL_DIRECTIONS_VALUE && item.interviewCategory) return false;
                if (
                    categoryFilter !== 'all'
                    && categoryFilter !== ALL_DIRECTIONS_VALUE
                    && item.interviewCategory !== categoryFilter
                ) {
                    return false;
                }
            }
            return true;
        });

        return sortReviewItems(matched, sort);
    }, [
        items,
        typeFilter,
        searchTerm,
        timeFilter,
        completionFilter,
        isKnowledgeBaseView,
        categoryFilter,
        sort,
    ]);

    const categoryOptions = useMemo(() => {
        const values = new Set<string>();
        let hasUncategorized = false;
        items.forEach((item) => {
            if (item.interviewCategory) values.add(item.interviewCategory);
            else hasUncategorized = true;
        });
        return {
            values: Array.from(values).sort((a, b) => a.localeCompare(b, 'zh-CN')),
            hasUncategorized,
        };
    }, [items]);

    // 统计口径与既有测试保持一致
    const stats = useMemo(
        () => calculateInterviewStats(items, filtered, isKnowledgeBaseView),
        [items, filtered, isKnowledgeBaseView]
    );

    const insights = useMemo(
        () => computeReviewInsights(isKnowledgeBaseView ? filtered : items),
        [items, filtered, isKnowledgeBaseView]
    );

    const trendData = useMemo(() => {
        return [...filtered]
            .filter((item) => isEvaluateCompleted(item) && item.overallScore !== null)
            .sort((a, b) => new Date(a.createdAt).getTime() - new Date(b.createdAt).getTime())
            .map((item) => ({
                name: formatDateOnly(item.createdAt),
                title: item.title,
                score: item.overallScore ?? 0,
            }));
    }, [filtered]);

    const showTrendSection = isKnowledgeBaseView ? trendData.length >= 1 : trendData.length >= 2;
    const totalScoredForTiers =
        insights.tierCounts.excellent + insights.tierCounts.good + insights.tierCounts.needsWork;

    const renderTypeBadge = (item: UnifiedInterviewItem) => {
        if (item.sourceType === 'KNOWLEDGE_BASE') {
            return (
                <Badge variant="info">
                    <BookOpen className="w-3 h-3"/>
                    <span>知识库</span>
                </Badge>
            );
        }
        if (item.type === 'voice') {
            return (
                <Badge variant="ai">
                    <Mic className="w-3 h-3"/>
                    <span>实时语音</span>
                </Badge>
            );
        }
        return (
            <Badge variant="neutral">
                <FileText className="w-3 h-3"/>
                <span>文字模拟</span>
            </Badge>
        );
    };

    const renderStatusBadge = (item: UnifiedInterviewItem) => {
        if (isEvaluateFailed(item)) {
            return (
                <Badge variant="danger">
                    <AlertCircle className="w-3 h-3"/>
                    <span>评估失败</span>
                </Badge>
            );
        }
        if (isVoiceEvaluationRetryable(item)) {
            return (
                <Badge variant="warning">
                    <AlertCircle className="w-3 h-3"/>
                    <span>{getItemEvaluationPresentation(item).label}</span>
                </Badge>
            );
        }
        if (isEvaluating(item)) {
            return (
                <Badge variant="ai">
                    <RefreshCw className="w-3 h-3 animate-spin"/>
                    <span>{item.evaluateStatus === 'PROCESSING' ? '评估中' : '等待评估'}</span>
                </Badge>
            );
        }
        if (isEvaluateCompleted(item)) {
            return (
                <Badge variant="success">
                    <CheckCircle2 className="w-3 h-3"/>
                    <span>已出报告</span>
                </Badge>
            );
        }
        if (item.status === 'IN_PROGRESS') {
            return (
                <Badge variant="info">
                    <Play className="w-3 h-3 fill-current"/>
                    <span>进行中</span>
                </Badge>
            );
        }
        if (item.status === 'PAUSED') {
            return (
                <Badge variant="warning">
                    <Clock className="w-3 h-3"/>
                    <span>已暂停</span>
                </Badge>
            );
        }
        return (
            <Badge variant="neutral">
                <Clock className="w-3 h-3"/>
                <span>{isCompletedStatus(item.status) ? '已提交' : '已创建'}</span>
            </Badge>
        );
    };

    const isItemResumable = (item: UnifiedInterviewItem) =>
        (item.type === 'text'
            && !isCompletedStatus(item.status)
            && !isEvaluateCompleted(item)
            && Boolean(onContinueInterview))
        || (item.type === 'voice' && isLiveStatus(item.status) && Boolean(item.voiceSessionId));

    return (
        <div className="space-y-6 pb-6">
            {/* ==================== 1. 页面顶栏 ==================== */}
            <header className="flex flex-col gap-4 sm:flex-row sm:items-end sm:justify-between">
                <div className="space-y-1.5">
                    {isKnowledgeBaseView && (
                        <button
                            type="button"
                            onClick={onBack}
                            className="inline-flex items-center gap-1.5 text-xs font-medium text-(--text-muted) hover:text-(--text) transition-colors cursor-pointer mb-1"
                        >
                            <ArrowLeft className="w-3.5 h-3.5"/>
                            <span>返回专项题库</span>
                        </button>
                    )}

                    <div className="flex flex-wrap items-center gap-2.5">
                        <h1 className="text-2xl sm:text-[28px] font-bold tracking-tight text-(--text)">
                            {isKnowledgeBaseView ? '专项面试复盘' : '面试复盘'}
                        </h1>
                        <Badge variant="ai">
                            <TrendingUp className="w-3 h-3"/>
                            <span>{isKnowledgeBaseView ? '专项刷题追踪' : '成长趋势与逐题剖析'}</span>
                        </Badge>
                    </div>
                    <p className="text-sm text-(--text-subtle) max-w-2xl leading-relaxed">
                        {isKnowledgeBaseView
                            ? '按知识库方向、时间范围与完成状态回看历次专项面试表现，精准定位待巩固知识点。'
                            : '汇总历次文字与实时语音模拟面试，追踪评分演进曲线、逐题复盘薄弱点并导出 PDF 报告。'}
                    </p>
                </div>

                <div className="flex items-center gap-2.5 shrink-0">
                    <button
                        type="button"
                        onClick={() => void loadAll({isManual: true})}
                        disabled={loading || refreshing}
                        aria-label="刷新复盘列表"
                        title="刷新复盘列表"
                        className="w-10 h-10 rounded-full border border-(--border) bg-(--surface) text-(--text-subtle) hover:text-(--text) hover:bg-(--surface-sunken) inline-flex items-center justify-center transition-colors disabled:opacity-50 cursor-pointer"
                    >
                        <RefreshCw className={`w-4 h-4 ${refreshing ? 'animate-spin' : ''}`}/>
                    </button>

                    <Button
                        variant="ai"
                        onClick={() =>
                            navigate(isKnowledgeBaseView ? '/knowledgebase-interview' : '/interview-hub')
                        }
                    >
                        <Sparkles className="w-4 h-4"/>
                        <span>{isKnowledgeBaseView ? '再练一场专项' : '发起新模拟面试'}</span>
                    </Button>
                </div>
            </header>

            {/* ==================== 2. 异步评估同步条 ==================== */}
            {!loading && insights.evaluatingCount > 0 && (
                <div
                    role="status"
                    className="rounded-2xl px-4 py-3 border border-(--border) flex flex-wrap items-center justify-between gap-3 text-xs sm:text-sm"
                    style={{background: 'var(--gradient-ai-subtle)'}}
                >
                    <div className="flex items-center gap-2.5">
                        <RefreshCw className="w-4 h-4 animate-spin text-(--text) shrink-0"/>
                        <span className="font-medium text-(--text)">
                            正在异步生成 {insights.evaluatingCount} 份面试评估报告
                        </span>
                        <span className="text-(--text-subtle)">
                            · 页面每 3 秒自动同步最新评分与逐题点评
                        </span>
                    </div>
                    <span className="font-mono text-xs text-(--text-muted)">AUTO-SYNC</span>
                </div>
            )}

            {/* ==================== 3. 四维复盘洞察卡 ==================== */}
            {loading ? (
                <div className="grid grid-cols-2 xl:grid-cols-4 gap-4">
                    {[1, 2, 3, 4].map((i) => (
                        <div
                            key={i}
                            className="h-28 rounded-[20px] border border-(--border) bg-(--surface) p-5 space-y-3"
                        >
                            <div className="h-3.5 w-20 rounded bg-(--skeleton-bg) animate-pulse"/>
                            <div className="h-7 w-16 rounded bg-(--skeleton-bg) animate-pulse"/>
                            <div className="h-3 w-28 rounded bg-(--skeleton-bg) animate-pulse"/>
                        </div>
                    ))}
                </div>
            ) : items.length > 0 ? (
                <section aria-label="面试复盘统计概览" className="grid grid-cols-2 xl:grid-cols-4 gap-4">
                    {/* 卡 1：累计场次 */}
                    <Card className="flex flex-col justify-between gap-2.5">
                        <span className="text-xs text-(--text-muted)">
                            {isKnowledgeBaseView ? '筛后场次' : '累计模拟场次'}
                        </span>
                        <div className="flex items-baseline gap-1.5">
                            <span className="text-2xl sm:text-3xl font-bold font-mono tabular-nums text-(--text)">
                                {stats.totalCount}
                            </span>
                            <span className="text-xs text-(--text-muted)">场</span>
                        </div>
                        <p className="text-xs text-(--text-subtle) truncate">
                            {isKnowledgeBaseView
                                ? `全部专项共 ${items.length} 场`
                                : `文字 ${insights.textCount} · 语音 ${insights.voiceCount}`}
                        </p>
                    </Card>

                    {/* 卡 2：已出复盘报告 */}
                    <Card className="flex flex-col justify-between gap-2.5">
                        <span className="text-xs text-(--text-muted)">已出复盘报告</span>
                        <div className="flex items-baseline gap-1.5">
                            <span className="text-2xl sm:text-3xl font-bold font-mono tabular-nums text-(--text)">
                                {stats.completedCount}
                            </span>
                            <span className="text-xs font-mono text-(--text-muted)">
                                / {stats.totalCount}
                            </span>
                        </div>
                        <p className="text-xs text-(--text-subtle) truncate">
                            {insights.resumableCount > 0
                                ? `${insights.resumableCount} 场待继续作答`
                                : insights.evaluatingCount > 0
                                    ? `${insights.evaluatingCount} 份报告生成中`
                                    : '全部已完成复盘评估'}
                        </p>
                    </Card>

                    {/* 卡 3：平均复盘得分 + 最近涨跌 */}
                    <Card className="flex flex-col justify-between gap-2.5">
                        <div className="flex items-center justify-between gap-2">
                            <span className="text-xs text-(--text-muted)">平均复盘得分</span>
                            {insights.latestDelta !== null && insights.latestDelta !== 0 && (
                                <span
                                    className={[
                                        'inline-flex items-center gap-0.5 px-2 py-0.5 rounded-full text-[11px] font-mono font-semibold',
                                        insights.latestDelta > 0
                                            ? 'bg-(--success-soft) text-(--success)'
                                            : 'bg-(--warning-soft) text-(--warning)',
                                    ].join(' ')}
                                >
                                    {insights.latestDelta > 0 ? (
                                        <ArrowUpRight className="w-3 h-3"/>
                                    ) : (
                                        <ArrowDownRight className="w-3 h-3"/>
                                    )}
                                    {insights.latestDelta > 0
                                        ? `+${insights.latestDelta}`
                                        : insights.latestDelta}
                                </span>
                            )}
                        </div>
                        <div className="flex items-baseline gap-1.5">
                            <span
                                className={`text-2xl sm:text-3xl font-bold font-mono tabular-nums ${
                                    totalScoredForTiers > 0
                                        ? getScoreTextColor(stats.averageScore)
                                        : 'text-(--text)'
                                }`}
                            >
                                {totalScoredForTiers > 0 ? stats.averageScore : '—'}
                            </span>
                            {totalScoredForTiers > 0 && (
                                <span className="text-xs font-mono text-(--text-muted)">分</span>
                            )}
                        </div>
                        <p className="text-xs text-(--text-subtle) truncate">
                            {insights.latestDelta !== null
                                ? '右上角为最近一场环比变化'
                                : '多完成几场将展示进步趋势'}
                        </p>
                    </Card>

                    {/* 卡 4：历史最高分 */}
                    <Card className="flex flex-col justify-between gap-2.5">
                        <div className="flex items-center justify-between gap-2">
                            <span className="text-xs text-(--text-muted)">历史最高分</span>
                            {insights.bestScore !== null && (
                                <span
                                    className={`px-2 py-0.5 rounded-full text-[11px] font-semibold ${getScoreColor(
                                        insights.bestScore
                                    )}`}
                                >
                                    {getScoreTierLabel(insights.bestScore)}
                                </span>
                            )}
                        </div>
                        <div className="flex items-baseline gap-1.5">
                            <span
                                className={`text-2xl sm:text-3xl font-bold font-mono tabular-nums ${
                                    insights.bestScore !== null
                                        ? getScoreTextColor(insights.bestScore)
                                        : 'text-(--text)'
                                }`}
                            >
                                {insights.bestScore ?? '—'}
                            </span>
                            {insights.bestScore !== null && (
                                <span className="text-xs font-mono text-(--text-muted)">/ 100</span>
                            )}
                        </div>
                        <p className="text-xs text-(--text-subtle) truncate">
                            优秀 {insights.tierCounts.excellent} · 良好 {insights.tierCounts.good} · 待提升{' '}
                            {insights.tierCounts.needsWork}
                        </p>
                    </Card>
                </section>
            ) : null}

            {/* ==================== 4. 得分演进趋势图 + 档位分布 ==================== */}
            {!loading && showTrendSection && (
                <div className="grid grid-cols-1 lg:grid-cols-12 gap-5">
                    <Card className="lg:col-span-8 space-y-4">
                        <div className="flex flex-wrap items-center justify-between gap-2">
                            <div>
                                <h2 className="text-sm font-semibold text-(--text)">
                                    复盘得分演进曲线
                                </h2>
                                <p className="text-xs text-(--text-muted) mt-0.5">
                                    按时间顺序追踪已评估场次得分变化，虚线为当前均分（{stats.averageScore} 分）
                                </p>
                            </div>
                            <span className="text-xs font-mono text-(--text-muted)">
                                共 {trendData.length} 场已评分
                            </span>
                        </div>

                        <div className="h-52">
                            <ResponsiveContainer width="100%" height="100%">
                                <LineChart
                                    data={trendData}
                                    margin={{top: 10, right: 20, left: -12, bottom: 0}}
                                >
                                    <CartesianGrid
                                        strokeDasharray="3 3"
                                        stroke={CHART_GRID_STROKE}
                                        vertical={false}
                                    />
                                    <XAxis
                                        dataKey="name"
                                        axisLine={false}
                                        tickLine={false}
                                        tick={CHART_AXIS_TICK}
                                    />
                                    <YAxis
                                        domain={[0, 100]}
                                        axisLine={false}
                                        tickLine={false}
                                        tick={CHART_AXIS_TICK}
                                    />
                                    <Tooltip
                                        contentStyle={CHART_TOOLTIP_STYLE}
                                        formatter={(value) => [`${value} 分`, '复盘得分']}
                                        labelFormatter={(label, payload) => {
                                            const title = payload?.[0]?.payload?.title;
                                            return title ? `${label} · ${title}` : String(label);
                                        }}
                                    />
                                    {stats.completedCount > 0 && (
                                        <ReferenceLine
                                            y={stats.averageScore}
                                            stroke="var(--text-muted)"
                                            strokeDasharray="4 4"
                                            strokeOpacity={0.5}
                                        />
                                    )}
                                    <Line
                                        type="monotone"
                                        dataKey="score"
                                        stroke={CHART_COLORS[0]}
                                        strokeWidth={2.5}
                                        dot={{
                                            fill: 'var(--surface)',
                                            stroke: CHART_COLORS[0],
                                            strokeWidth: 2,
                                            r: 4,
                                        }}
                                        activeDot={{r: 6, fill: CHART_COLORS[0]}}
                                    />
                                </LineChart>
                            </ResponsiveContainer>
                        </div>
                    </Card>

                    {/* 右侧：档位分布卡 */}
                    <Card className="lg:col-span-4 flex flex-col justify-between gap-4">
                        <div className="space-y-1">
                            <h2 className="text-sm font-semibold text-(--text)">成绩档位分布</h2>
                            <p className="text-xs text-(--text-muted)">
                                建议优先按「得分从低到高」排序，针对待提升场次逐题复盘
                            </p>
                        </div>

                        <div className="space-y-3.5">
                            {(
                                [
                                    {
                                        label: '优秀（≥ 85 分）',
                                        count: insights.tierCounts.excellent,
                                        barClass: 'bg-(--score-excellent)',
                                    },
                                    {
                                        label: '良好（70 ~ 84 分）',
                                        count: insights.tierCounts.good,
                                        barClass: 'bg-(--score-good)',
                                    },
                                    {
                                        label: '待提升（< 70 分）',
                                        count: insights.tierCounts.needsWork,
                                        barClass: 'bg-(--score-fair)',
                                    },
                                ] as const
                            ).map((tier) => {
                                const pct =
                                    totalScoredForTiers > 0
                                        ? Math.round((tier.count / totalScoredForTiers) * 100)
                                        : 0;
                                return (
                                    <div key={tier.label} className="space-y-1.5">
                                        <div className="flex items-center justify-between text-xs">
                                            <span className="text-(--text-subtle)">{tier.label}</span>
                                            <span className="font-mono font-semibold tabular-nums text-(--text)">
                                                {tier.count} 场 ({pct}%)
                                            </span>
                                        </div>
                                        <div className="h-1.5 rounded-full bg-(--surface-sunken) overflow-hidden">
                                            <div
                                                className={`h-full rounded-full transition-all duration-500 ${tier.barClass}`}
                                                style={{width: `${pct}%`}}
                                            />
                                        </div>
                                    </div>
                                );
                            })}
                        </div>

                        <div
                            className="pt-3 border-t border-(--border-color-subtle) flex items-center justify-between text-xs">
                            <span className="text-(--text-muted)">快速聚焦薄弱场次</span>
                            <button
                                type="button"
                                onClick={() => setSort('score_asc')}
                                className="font-semibold text-(--text) hover:opacity-75 transition-opacity cursor-pointer"
                            >
                                按低分优先排序 →
                            </button>
                        </div>
                    </Card>
                </div>
            )}

            {/* ==================== 5. 筛选 / 搜索 / 排序 / 视图工具栏 ==================== */}
            {!loading && items.length > 0 && (
                <div className="space-y-3">
                    <div className="flex flex-col xl:flex-row xl:items-center justify-between gap-3">
                        {/* 左：类型胶囊或知识库方向筛选 */}
                        <div className="flex flex-wrap items-center gap-2">
                            {!isKnowledgeBaseView ? (
                                <div
                                    role="tablist"
                                    aria-label="面试类型筛选"
                                    className="inline-flex items-center gap-1 p-1 rounded-full bg-(--surface) border border-(--border)"
                                >
                                    {(
                                        [
                                            {key: 'all', label: '全部', count: items.length},
                                            {key: 'text', label: '文字', count: insights.textCount},
                                            {key: 'voice', label: '语音', count: insights.voiceCount},
                                        ] as const
                                    ).map((tab) => {
                                        const active = typeFilter === tab.key;
                                        return (
                                            <button
                                                key={tab.key}
                                                type="button"
                                                role="tab"
                                                aria-selected={active}
                                                onClick={() => setTypeFilter(tab.key)}
                                                className={[
                                                    'inline-flex items-center gap-1.5 px-3 py-1.5 rounded-full text-xs font-medium transition-colors cursor-pointer',
                                                    active
                                                        ? 'bg-(--primary) text-(--on-primary)'
                                                        : 'text-(--text-subtle) hover:text-(--text) hover:bg-(--surface-sunken)',
                                                ].join(' ')}
                                            >
                                                <span>{tab.label}</span>
                                                <span
                                                    className={`font-mono text-[11px] tabular-nums ${
                                                        active ? 'opacity-80' : 'text-(--text-muted)'
                                                    }`}
                                                >
                                                    {tab.count}
                                                </span>
                                            </button>
                                        );
                                    })}
                                </div>
                            ) : (
                                <div className="w-44">
                                    <Select
                                        aria-label="按面试方向筛选"
                                        value={categoryFilter}
                                        onChange={(e) => setCategoryFilter(e.target.value)}
                                    >
                                        <option value="all">全部方向记录</option>
                                        {categoryOptions.values.map((category) => (
                                            <option key={category} value={category}>
                                                {category}
                                            </option>
                                        ))}
                                        {categoryOptions.hasUncategorized && (
                                            <option value={ALL_DIRECTIONS_VALUE}>
                                                {ALL_DIRECTIONS_LABEL}
                                            </option>
                                        )}
                                    </Select>
                                </div>
                            )}

                            <div className="w-32">
                                <Select
                                    aria-label="按时间范围筛选"
                                    value={timeFilter}
                                    onChange={(e) => setTimeFilter(e.target.value as TimeRange)}
                                >
                                    {TIME_RANGE_OPTIONS.map((opt) => (
                                        <option key={opt.value} value={opt.value}>
                                            {opt.label}
                                        </option>
                                    ))}
                                </Select>
                            </div>

                            <div className="w-36">
                                <Select
                                    aria-label="按完成状态筛选"
                                    value={completionFilter}
                                    onChange={(e) =>
                                        setCompletionFilter(e.target.value as CompletionFilter)
                                    }
                                >
                                    {COMPLETION_OPTIONS.map((opt) => (
                                        <option key={opt.value} value={opt.value}>
                                            {opt.label}
                                        </option>
                                    ))}
                                </Select>
                            </div>

                            {hasActiveFilters && (
                                <Button variant="ghost" size="sm" onClick={resetAllFilters}>
                                    <RotateCcw className="w-3.5 h-3.5"/>
                                    <span>重置</span>
                                </Button>
                            )}
                        </div>

                        {/* 右：搜索 + 排序 + 视图模式 */}
                        <div className="flex flex-wrap items-center gap-2.5 w-full xl:w-auto">
                            <div className="relative w-full sm:w-56">
                                <Search
                                    className="w-4 h-4 text-(--text-muted) absolute left-3.5 top-1/2 -translate-y-1/2 pointer-events-none"/>
                                <Input
                                    value={searchTerm}
                                    onChange={(e) => setSearchTerm(e.target.value)}
                                    placeholder="搜索方向或场次名称..."
                                    className="pl-9 pr-8"
                                />
                                {searchTerm && (
                                    <button
                                        type="button"
                                        onClick={() => setSearchTerm('')}
                                        aria-label="清空搜索"
                                        className="absolute right-2.5 top-1/2 -translate-y-1/2 p-1 rounded-full text-(--text-muted) hover:text-(--text) cursor-pointer"
                                    >
                                        <X className="w-3.5 h-3.5"/>
                                    </button>
                                )}
                            </div>

                            <div className="flex-1 sm:flex-initial sm:w-44">
                                <Select
                                    aria-label="排序方式"
                                    value={sort}
                                    onChange={(e) => setSort(e.target.value as ReviewSort)}
                                >
                                    <option value="newest">最新面试优先</option>
                                    <option value="score_desc">得分从高到低</option>
                                    <option value="score_asc">得分从低到高（复盘弱项）</option>
                                </Select>
                            </div>

                            <div
                                role="group"
                                aria-label="视图模式"
                                className="inline-flex p-1 rounded-full bg-(--surface) border border-(--border)"
                            >
                                <button
                                    type="button"
                                    onClick={() => setViewMode('grid')}
                                    aria-pressed={viewMode === 'grid'}
                                    title="复盘卡片视图"
                                    className={[
                                        'w-8 h-8 rounded-full inline-flex items-center justify-center transition-colors cursor-pointer',
                                        viewMode === 'grid'
                                            ? 'bg-(--primary) text-(--on-primary)'
                                            : 'text-(--text-muted) hover:text-(--text)',
                                    ].join(' ')}
                                >
                                    <LayoutGrid className="w-4 h-4"/>
                                </button>
                                <button
                                    type="button"
                                    onClick={() => setViewMode('table')}
                                    aria-pressed={viewMode === 'table'}
                                    title="紧凑列表视图"
                                    className={[
                                        'w-8 h-8 rounded-full inline-flex items-center justify-center transition-colors cursor-pointer',
                                        viewMode === 'table'
                                            ? 'bg-(--primary) text-(--on-primary)'
                                            : 'text-(--text-muted) hover:text-(--text)',
                                    ].join(' ')}
                                >
                                    <List className="w-4 h-4"/>
                                </button>
                            </div>
                        </div>
                    </div>
                </div>
            )}

            {/* ==================== 6. 空状态 / 筛选无结果 / 列表与卡片 ==================== */}
            {loading ? (
                <div className="grid grid-cols-1 md:grid-cols-2 xl:grid-cols-3 gap-4">
                    {[1, 2, 3].map((i) => (
                        <div
                            key={i}
                            className="h-52 rounded-[20px] border border-(--border) bg-(--surface) p-5 space-y-4"
                        >
                            <div className="h-4 w-40 rounded bg-(--skeleton-bg) animate-pulse"/>
                            <div className="h-20 rounded-xl bg-(--skeleton-bg) animate-pulse"/>
                            <div className="h-8 w-full rounded-full bg-(--skeleton-bg) animate-pulse"/>
                        </div>
                    ))}
                </div>
            ) : items.length === 0 ? (
                <Card className="p-10 sm:p-14 text-center relative overflow-hidden">
                    <div
                        aria-hidden="true"
                        className="pointer-events-none absolute -top-20 left-1/2 -translate-x-1/2 w-80 h-44 rounded-full opacity-15 blur-3xl"
                        style={{background: 'var(--gradient-ai)'}}
                    />
                    <div className="relative max-w-lg mx-auto space-y-4">
                        <div
                            className="w-12 h-12 rounded-2xl mx-auto flex items-center justify-center text-white shadow-sm"
                            style={{background: 'var(--gradient-ai)'}}
                        >
                            <ClipboardCheck className="w-6 h-6"/>
                        </div>
                        <div className="space-y-1.5">
                            <h2 className="text-xl font-bold text-(--text)">还没有面试复盘记录</h2>
                            <p className="text-sm text-(--text-subtle) leading-relaxed">
                                {isKnowledgeBaseView
                                    ? '基于当前知识库完成一场专项面试后，逐题评分、参考答案与成长趋势将自动沉淀于此。'
                                    : '完成任意一场文字模拟或实时语音面试后，系统将自动生成逐题评估报告与进步曲线。'}
                            </p>
                        </div>
                        <div className="pt-2">
                            <Button
                                variant="ai"
                                size="lg"
                                onClick={() =>
                                    navigate(
                                        isKnowledgeBaseView
                                            ? '/knowledgebase-interview'
                                            : '/interview-hub'
                                    )
                                }
                            >
                                <Sparkles className="w-4 h-4"/>
                                <span>开启首场模拟面试</span>
                            </Button>
                        </div>
                    </div>
                </Card>
            ) : filtered.length === 0 ? (
                <Card className="py-14 text-center space-y-3">
                    <p className="text-sm text-(--text-muted)">
                        没有符合当前筛选条件的面试复盘记录
                    </p>
                    <div>
                        <Button variant="secondary" size="sm" onClick={resetAllFilters}>
                            <RotateCcw className="w-3.5 h-3.5"/>
                            <span>重置筛选条件</span>
                        </Button>
                    </div>
                </Card>
            ) : viewMode === 'grid' ? (
                /* ---------- 6A. 复盘卡片视图 ---------- */
                <div className="grid grid-cols-1 md:grid-cols-2 xl:grid-cols-3 gap-4">
                    {filtered.map((item) => {
                        const completed = isEvaluateCompleted(item);
                        const evaluating = isEvaluating(item);
                        const failed = isEvaluateFailed(item);
                        const voiceRetryable = isVoiceEvaluationRetryable(item);
                        const resumable = isItemResumable(item);

                        return (
                            <div
                                key={item.id}
                                onClick={() => handleRowClick(item)}
                                className="group ui-card ui-card--surface hover:border-(--border-color-strong) hover:shadow-(--shadow-md) transition-all flex flex-col justify-between gap-4 cursor-pointer"
                            >
                                {/* 顶部元信息 */}
                                <div className="space-y-2.5">
                                    <div className="flex items-center justify-between gap-2">
                                        <div className="flex items-center gap-1.5 flex-wrap">
                                            {renderTypeBadge(item)}
                                            {isKnowledgeBaseView && item.type === 'text' && (
                                                <Badge variant="neutral">
                                                    <Tag className="w-3 h-3"/>
                                                    <span>
                                                        {getKnowledgeBaseInterviewCategoryLabel(
                                                            item.interviewCategory
                                                        )}
                                                    </span>
                                                </Badge>
                                            )}
                                        </div>
                                        {renderStatusBadge(item)}
                                    </div>

                                    <div>
                                        <h3
                                            className="text-sm font-bold text-(--text) truncate group-hover:underline underline-offset-2"
                                            title={item.title}
                                        >
                                            {item.title}
                                        </h3>
                                        <p className="text-xs font-mono text-(--text-muted) mt-0.5 flex items-center gap-2">
                                            <span>#{item.id.slice(-8)}</span>
                                            <span>·</span>
                                            <span>{formatDate(item.createdAt)}</span>
                                        </p>
                                    </div>
                                </div>

                                {/* 中部：复盘得分仪表或实时状态块 */}
                                {completed && item.overallScore !== null ? (
                                    <div
                                        className="rounded-2xl p-4 bg-(--surface-sunken)/65 border border-(--border) space-y-2.5">
                                        <div className="flex items-baseline justify-between gap-2">
                                            <div className="flex items-baseline gap-1.5">
                                                <span
                                                    className={`text-3xl font-bold font-mono tabular-nums leading-none ${getScoreTextColor(
                                                        item.overallScore
                                                    )}`}
                                                >
                                                    {item.overallScore}
                                                </span>
                                                <span className="text-xs font-mono text-(--text-muted)">
                                                    / 100
                                                </span>
                                            </div>
                                            <span
                                                className={`px-2.5 py-0.5 rounded-full text-xs font-semibold ${getScoreColor(
                                                    item.overallScore
                                                )}`}
                                            >
                                                {getScoreTierLabel(item.overallScore)}
                                            </span>
                                        </div>

                                        <div className="h-1.5 rounded-full bg-(--border) overflow-hidden">
                                            <div
                                                className={`h-full rounded-full transition-all duration-500 ${getScoreProgressColor(
                                                    item.overallScore
                                                )}`}
                                                style={{
                                                    width: `${Math.min(
                                                        100,
                                                        Math.max(0, item.overallScore)
                                                    )}%`,
                                                }}
                                            />
                                        </div>

                                        <div
                                            className="flex items-center justify-between text-[11px] text-(--text-muted)">
                                            <span>含逐题点评与参考答案</span>
                                            <span className="font-mono">
                                                {item.type === 'text' && item.totalQuestions != null
                                                    ? `${item.totalQuestions} 题`
                                                    : formatDuration(item.actualDuration)}
                                            </span>
                                        </div>
                                    </div>
                                ) : completed && item.type === 'voice' ? (
                                    <div
                                        className="rounded-2xl p-4 bg-(--surface-sunken)/65 border border-(--border) flex items-center justify-between gap-2 text-xs">
                                        <div className="space-y-0.5">
                                            <div className="font-semibold text-(--text)">
                                                语音面试评估报告已就绪
                                            </div>
                                            <div className="text-(--text-muted)">
                                                点击进入查看综合评分与对话复盘
                                            </div>
                                        </div>
                                        <span className="font-mono text-(--text-subtle) shrink-0">
                                            {formatDuration(item.actualDuration)}
                                        </span>
                                    </div>
                                ) : voiceRetryable ? (
                                    <div
                                        className="rounded-2xl p-4 bg-(--warning-soft) border border-(--warning)/25 space-y-1">
                                        <div className="text-xs font-semibold text-(--warning)">
                                            {getItemEvaluationPresentation(item).title}
                                        </div>
                                        <p className="text-xs text-(--text-subtle) line-clamp-2">
                                            {getItemEvaluationPresentation(item).description}
                                        </p>
                                    </div>
                                ) : evaluating ? (
                                    <div
                                        className="rounded-2xl p-4 border border-(--border) space-y-2"
                                        style={{background: 'var(--gradient-ai-subtle)'}}
                                    >
                                        <div className="flex items-center justify-between text-xs">
                                            <span className="font-semibold text-(--text)">
                                                AI 正在逐题评估作答表现...
                                            </span>
                                            <span className="font-mono text-(--text-muted)">AI</span>
                                        </div>
                                        <div className="h-1.5 rounded-full bg-(--border)/70 overflow-hidden">
                                            <div
                                                className="h-full w-2/3 rounded-full animate-pulse"
                                                style={{background: 'var(--gradient-ai)'}}
                                            />
                                        </div>
                                    </div>
                                ) : failed ? (
                                    <div
                                        className="rounded-2xl p-4 bg-(--danger-soft) border border-(--danger)/25 space-y-1">
                                        <div className="text-xs font-semibold text-(--danger)">
                                            评估生成失败
                                        </div>
                                        <p className="text-xs text-(--text-subtle) line-clamp-2">
                                            {item.evaluateError || '评估服务响应异常，请点击进入或稍后重试。'}
                                        </p>
                                    </div>
                                ) : (
                                    <div
                                        className="rounded-2xl p-4 bg-(--surface-sunken)/55 border border-(--border) flex items-center justify-between gap-2 text-xs">
                                        <span className="text-(--text-subtle)">
                                            {resumable ? '作答进度已保存，随时可断点续答' : '等待交卷评估'}
                                        </span>
                                        <span className="font-mono text-(--text-muted) shrink-0">
                                            {item.type === 'text' && item.totalQuestions != null
                                                ? `${item.totalQuestions} 题`
                                                : formatDuration(item.actualDuration)}
                                        </span>
                                    </div>
                                )}

                                {/* 底部操作条 */}
                                <div
                                    className="pt-3 border-t border-(--border-color-subtle) flex items-center justify-between gap-2">
                                    <div>
                                        {resumable ? (
                                            <Button
                                                size="sm"
                                                variant="ai"
                                                onClick={(e) => handleContinueClick(item, e)}
                                            >
                                                <Play className="w-3.5 h-3.5 fill-current"/>
                                                <span>继续面试</span>
                                            </Button>
                                        ) : voiceRetryable && item.voiceSessionId ? (
                                            <Button
                                                size="sm"
                                                variant="secondary"
                                                loading={retryingVoiceSessionId === item.voiceSessionId}
                                                onClick={(e) => void handleRetryVoiceEvaluation(item, e)}
                                            >
                                                <RefreshCw className="w-3.5 h-3.5"/>
                                                <span>重新生成评估</span>
                                            </Button>
                                        ) : (
                                            <Button
                                                size="sm"
                                                variant="primary"
                                                onClick={(e) => {
                                                    e.stopPropagation();
                                                    handleRowClick(item);
                                                }}
                                            >
                                                <span>复盘报告</span>
                                                <ArrowRight className="w-3.5 h-3.5"/>
                                            </Button>
                                        )}
                                    </div>

                                    <div className="inline-flex items-center gap-0.5">
                                        {completed && item.type === 'text' && (
                                            <button
                                                type="button"
                                                disabled={exporting === item.sessionId}
                                                onClick={(e) => void handleExport(item.sessionId, e)}
                                                title="导出复盘报告 PDF"
                                                aria-label="导出复盘报告 PDF"
                                                className="p-1.5 rounded-full text-(--text-muted) hover:text-(--text) hover:bg-(--surface-sunken) disabled:opacity-40 transition-colors cursor-pointer"
                                            >
                                                {exporting === item.sessionId ? (
                                                    <Loader2 className="w-4 h-4 animate-spin"/>
                                                ) : (
                                                    <FileDown className="w-4 h-4"/>
                                                )}
                                            </button>
                                        )}

                                        {completed
                                            && item.type === 'text'
                                            && item.resumeId
                                            && onRestartInterview && (
                                                <button
                                                    type="button"
                                                    onClick={(e) => {
                                                        e.stopPropagation();
                                                        onRestartInterview(item.resumeId!);
                                                    }}
                                                    title="基于该简历再练一次"
                                                    aria-label="基于该简历再练一次"
                                                    className="p-1.5 rounded-full text-(--text-muted) hover:text-(--text) hover:bg-(--surface-sunken) transition-colors cursor-pointer"
                                                >
                                                    <RotateCcw className="w-4 h-4"/>
                                                </button>
                                            )}

                                        <button
                                            type="button"
                                            disabled={deletingSessionId === item.sessionId}
                                            onClick={(e) => handleDeleteClick(item, e)}
                                            title="删除复盘记录"
                                            aria-label="删除复盘记录"
                                            className="p-1.5 rounded-full text-(--text-muted) hover:text-(--danger) hover:bg-(--danger-soft) disabled:opacity-40 transition-colors cursor-pointer"
                                        >
                                            <Trash2 className="w-4 h-4"/>
                                        </button>
                                    </div>
                                </div>
                            </div>
                        );
                    })}
                </div>
            ) : (
                /* ---------- 6B. 紧凑列表视图 ---------- */
                <Card padded={false} className="overflow-hidden">
                    <div className="overflow-x-auto">
                        <table className="w-full text-left border-collapse">
                            <thead>
                            <tr className="border-b border-(--border) bg-(--surface-sunken) text-xs font-medium text-(--text-muted)">
                                <th className="py-3 px-5">模式</th>
                                <th className="py-3 px-4">岗位方向 / 场次</th>
                                <th className="py-3 px-4">复盘状态</th>
                                <th className="py-3 px-4">得分</th>
                                <th className="py-3 px-4">规模 / 时长</th>
                                <th className="py-3 px-4">时间</th>
                                <th className="py-3 px-5 text-right">快捷操作</th>
                            </tr>
                            </thead>
                            <tbody className="divide-y divide-(--border)">
                            {filtered.map((item) => {
                                const completed = isEvaluateCompleted(item);
                                const resumable = isItemResumable(item);
                                const voiceRetryable = isVoiceEvaluationRetryable(item);

                                return (
                                    <tr
                                        key={item.id}
                                        onClick={() => handleRowClick(item)}
                                        className="hover:bg-(--state-hover-overlay) transition-colors cursor-pointer"
                                    >
                                        <td className="py-3.5 px-5 whitespace-nowrap">
                                            {renderTypeBadge(item)}
                                        </td>
                                        <td className="py-3.5 px-4">
                                            <div className="min-w-0">
                                                <div className="flex items-center gap-2">
                                                        <span
                                                            className="text-sm font-medium text-(--text) truncate max-w-xs">
                                                            {item.title}
                                                        </span>
                                                    {isKnowledgeBaseView && item.type === 'text' && (
                                                        <Badge variant="neutral">
                                                            {getKnowledgeBaseInterviewCategoryLabel(
                                                                item.interviewCategory
                                                            )}
                                                        </Badge>
                                                    )}
                                                </div>
                                                <div className="text-[11px] font-mono text-(--text-muted)">
                                                    #{item.id.slice(-8)}
                                                </div>
                                            </div>
                                        </td>
                                        <td className="py-3.5 px-4 whitespace-nowrap">
                                            {renderStatusBadge(item)}
                                        </td>
                                        <td className="py-3.5 px-4 whitespace-nowrap">
                                            {completed && item.overallScore !== null ? (
                                                <div className="flex items-center gap-2.5 min-w-28">
                                                    <div
                                                        className="w-12 h-1.5 rounded-full bg-(--border) overflow-hidden">
                                                        <div
                                                            className={`h-full rounded-full ${getScoreProgressColor(
                                                                item.overallScore
                                                            )}`}
                                                            style={{
                                                                width: `${Math.min(
                                                                    100,
                                                                    Math.max(0, item.overallScore)
                                                                )}%`,
                                                            }}
                                                        />
                                                    </div>
                                                    <span
                                                        className={`text-sm font-mono font-bold tabular-nums ${getScoreTextColor(
                                                            item.overallScore
                                                        )}`}
                                                    >
                                                            {item.overallScore}
                                                        </span>
                                                </div>
                                            ) : (
                                                <span className="text-xs text-(--text-muted)">—</span>
                                            )}
                                        </td>
                                        <td className="py-3.5 px-4 text-xs font-mono text-(--text-subtle) whitespace-nowrap">
                                            {item.type === 'text' && item.totalQuestions != null
                                                ? `${item.totalQuestions} 题`
                                                : formatDuration(item.actualDuration)}
                                        </td>
                                        <td className="py-3.5 px-4 text-xs font-mono text-(--text-muted) whitespace-nowrap">
                                            {formatDate(item.createdAt)}
                                        </td>
                                        <td className="py-3.5 px-5 text-right whitespace-nowrap">
                                            <div className="inline-flex items-center gap-1">
                                                {resumable && (
                                                    <button
                                                        type="button"
                                                        onClick={(e) => handleContinueClick(item, e)}
                                                        className="px-2.5 py-1 rounded-full text-xs font-medium bg-(--primary) text-(--on-primary) hover:opacity-90 cursor-pointer mr-1"
                                                    >
                                                        继续面试
                                                    </button>
                                                )}
                                                {completed && item.type === 'text' && (
                                                    <button
                                                        type="button"
                                                        disabled={exporting === item.sessionId}
                                                        onClick={(e) =>
                                                            void handleExport(item.sessionId, e)
                                                        }
                                                        title="导出复盘 PDF"
                                                        className="p-1.5 rounded-full text-(--text-muted) hover:text-(--text) hover:bg-(--surface-sunken) disabled:opacity-40 cursor-pointer"
                                                    >
                                                        <FileDown className="w-4 h-4"/>
                                                    </button>
                                                )}
                                                {completed
                                                    && item.type === 'text'
                                                    && item.resumeId
                                                    && onRestartInterview && (
                                                        <button
                                                            type="button"
                                                            onClick={(e) => {
                                                                e.stopPropagation();
                                                                onRestartInterview(item.resumeId!);
                                                            }}
                                                            title="再练一次"
                                                            className="p-1.5 rounded-full text-(--text-muted) hover:text-(--text) hover:bg-(--surface-sunken) cursor-pointer"
                                                        >
                                                            <RotateCcw className="w-4 h-4"/>
                                                        </button>
                                                    )}
                                                {voiceRetryable && item.voiceSessionId && (
                                                    <button
                                                        type="button"
                                                        disabled={
                                                            retryingVoiceSessionId === item.voiceSessionId
                                                        }
                                                        onClick={(e) =>
                                                            void handleRetryVoiceEvaluation(item, e)
                                                        }
                                                        title="重新生成评估"
                                                        className="p-1.5 rounded-full text-(--warning) hover:bg-(--warning-soft) disabled:opacity-40 cursor-pointer"
                                                    >
                                                        <RefreshCw
                                                            className={`w-4 h-4 ${
                                                                retryingVoiceSessionId === item.voiceSessionId
                                                                    ? 'animate-spin'
                                                                    : ''
                                                            }`}
                                                        />
                                                    </button>
                                                )}
                                                <button
                                                    type="button"
                                                    disabled={deletingSessionId === item.sessionId}
                                                    onClick={(e) => handleDeleteClick(item, e)}
                                                    title="删除"
                                                    className="p-1.5 rounded-full text-(--text-muted) hover:text-(--danger) hover:bg-(--danger-soft) disabled:opacity-40 cursor-pointer"
                                                >
                                                    <Trash2 className="w-4 h-4"/>
                                                </button>
                                            </div>
                                        </td>
                                    </tr>
                                );
                            })}
                            </tbody>
                        </table>
                    </div>
                </Card>
            )}

            <DeleteConfirmDialog
                open={deleteItem !== null}
                item={deleteItem ? {id: 0, sessionId: deleteItem.sessionId} : null}
                itemType="面试复盘"
                loading={deletingSessionId !== null}
                onConfirm={() => void handleDeleteConfirm()}
                onCancel={() => setDeleteItem(null)}
            />
        </div>
    );
}
