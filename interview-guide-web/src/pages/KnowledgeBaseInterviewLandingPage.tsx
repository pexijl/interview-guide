import {useCallback, useEffect, useMemo, useState} from 'react';
import {useNavigate} from 'react-router-dom';
import {
    AlertTriangle,
    BookOpen,
    CheckCircle2,
    Database,
    FolderOpen,
    Layers,
    Loader2,
    RefreshCw,
    Search,
    SearchX,
    Sparkles,
    Upload,
    X,
} from 'lucide-react';
import {knowledgeBaseApi, type KnowledgeBaseItem} from '../api/knowledgebase';
import {DEFAULT_CATEGORY_LIMIT, DEFAULT_DIFFICULTY} from '../constants/knowledgebaseInterview';
import StartKnowledgeBaseInterviewModal, {
    type StartInterviewConfig,
} from '../components/knowledgebaseInterview/StartKnowledgeBaseInterviewModal';
import GenerateKnowledgeBaseQuestionsModal, {
    type GenerateQuestionsConfig,
} from '../components/knowledgebaseInterview/GenerateKnowledgeBaseQuestionsModal';
import KnowledgeBaseCard from '../components/knowledgebaseInterview/KnowledgeBaseCard';
import {Badge, Button, Card, useToast} from '../components/ui';
import {isQuestionGenerationActive} from './questionGenerationStatus';
import {
    computeSpecializedOverview,
    filterAndSortSpecializedKbs,
    type QuestionBankStats,
    type SpecializedSortKey,
    type SpecializedStageFilter,
} from './specializedInterview';

const SORT_OPTIONS: Array<{ value: SpecializedSortKey; label: string }> = [
    {value: 'time', label: '最新上传'},
    {value: 'question', label: '启用题数最多'},
    {value: 'chunks', label: '切片最多'},
    {value: 'name', label: '按名称排序'},
];

const STAGE_PILLS: Array<{ value: SpecializedStageFilter; label: string }> = [
    {value: 'ALL', label: '全部'},
    {value: 'READY', label: '可面试'},
    {value: 'NEEDS_GEN', label: '待出题 / 待启用'},
    {value: 'GENERATING', label: '出题中'},
];

function LandingSkeleton() {
    return (
        <div className="max-w-7xl mx-auto space-y-6 animate-pulse">
            <div className="flex flex-col sm:flex-row sm:items-end justify-between gap-4">
                <div className="space-y-2">
                    <div className="h-3.5 w-36 rounded-full bg-(--skeleton-bg)"/>
                    <div className="h-8 w-40 rounded-lg bg-(--skeleton-bg)"/>
                    <div className="h-4 w-80 rounded-md bg-(--skeleton-bg)"/>
                </div>
                <div className="flex gap-2">
                    <div className="h-9 w-28 rounded-full bg-(--skeleton-bg)"/>
                    <div className="h-9 w-28 rounded-full bg-(--skeleton-bg)"/>
                </div>
            </div>
            <div className="grid grid-cols-2 lg:grid-cols-4 gap-3.5">
                {[0, 1, 2, 3].map((i) => (
                    <div key={i} className="h-24 rounded-(--radius-lg) bg-(--surface) border border-(--border) p-4">
                        <div className="h-3 w-20 rounded bg-(--skeleton-bg) mb-3"/>
                        <div className="h-7 w-14 rounded bg-(--skeleton-bg)"/>
                    </div>
                ))}
            </div>
            <div className="grid grid-cols-1 md:grid-cols-2 xl:grid-cols-3 gap-4">
                {[0, 1, 2, 3, 4, 5].map((i) => (
                    <div key={i} className="h-60 rounded-(--radius-lg) bg-(--surface) border border-(--border)"/>
                ))}
            </div>
        </div>
    );
}

export default function KnowledgeBaseInterviewLandingPage() {
    const navigate = useNavigate();
    const toast = useToast();

    const [knowledgeBases, setKnowledgeBases] = useState<KnowledgeBaseItem[]>([]);
    const [statsMap, setStatsMap] = useState<Record<number, QuestionBankStats>>({});
    const [loading, setLoading] = useState(true);
    const [refreshing, setRefreshing] = useState(false);
    const [loadError, setLoadError] = useState<string | null>(null);

    const [keyword, setKeyword] = useState('');
    const [selectedCategory, setSelectedCategory] = useState<string | null>(null);
    const [stageFilter, setStageFilter] = useState<SpecializedStageFilter>('ALL');
    const [sortKey, setSortKey] = useState<SpecializedSortKey>('time');

    const [startTarget, setStartTarget] = useState<KnowledgeBaseItem | null>(null);
    const [starting, setStarting] = useState(false);
    const [startError, setStartError] = useState('');

    const [generateTarget, setGenerateTarget] = useState<KnowledgeBaseItem | null>(null);
    const [submitting, setSubmitting] = useState(false);
    const [generateError, setGenerateError] = useState('');

    const loadKnowledgeBases = useCallback(async (mode: 'initial' | 'refresh' | 'silent' = 'initial') => {
        if (mode === 'initial') setLoading(true);
        if (mode === 'refresh') setRefreshing(true);
        try {
            const list = await knowledgeBaseApi.getAllKnowledgeBases('time', 'COMPLETED');
            setKnowledgeBases(list);
            setLoadError(null);
        } catch (err) {
            const msg = err instanceof Error ? err.message : '加载专项面试题库失败，请稍后重试';
            console.error('加载专项面试列表失败:', err);
            if (mode !== 'silent') setLoadError(msg);
        } finally {
            if (mode === 'initial') setLoading(false);
            if (mode === 'refresh') setRefreshing(false);
        }
    }, []);

    useEffect(() => {
        void loadKnowledgeBases('initial');
    }, [loadKnowledgeBases]);

    const hasActiveGeneration = knowledgeBases.some((kb) =>
        isQuestionGenerationActive(kb.questionGenStatus)
    );

    useEffect(() => {
        if (!hasActiveGeneration) return;
        let cancelled = false;
        let timer: ReturnType<typeof setTimeout> | undefined;

        const poll = async () => {
            try {
                const list = await knowledgeBaseApi.getAllKnowledgeBases('time', 'COMPLETED');
                if (!cancelled) setKnowledgeBases(list);
            } finally {
                if (!cancelled) timer = setTimeout(poll, 5000);
            }
        };

        timer = setTimeout(poll, 5000);
        return () => {
            cancelled = true;
            if (timer) clearTimeout(timer);
        };
    }, [hasActiveGeneration]);

    const handleCardStatsLoaded = useCallback((kbId: number, stats: QuestionBankStats) => {
        setStatsMap((prev) => {
            const existing = prev[kbId];
            if (
                existing &&
                existing.total === stats.total &&
                existing.draft === stats.draft &&
                existing.active === stats.active &&
                existing.archived === stats.archived &&
                existing.stale === stats.stale
            ) {
                return prev;
            }
            return {...prev, [kbId]: stats};
        });
    }, []);

    const overview = useMemo(
        () => computeSpecializedOverview(knowledgeBases, statsMap),
        [knowledgeBases, statsMap]
    );

    const filteredAndSorted = useMemo(
        () =>
            filterAndSortSpecializedKbs(
                knowledgeBases,
                {
                    keyword,
                    category: selectedCategory,
                    stage: stageFilter,
                    sortKey,
                },
                statsMap
            ),
        [knowledgeBases, keyword, selectedCategory, stageFilter, sortKey, statsMap]
    );

    const hasActiveFilters = Boolean(
        keyword.trim() || selectedCategory !== null || stageFilter !== 'ALL'
    );

    const handleResetFilters = () => {
        setKeyword('');
        setSelectedCategory(null);
        setStageFilter('ALL');
    };

    const handleStart = (kb: KnowledgeBaseItem) => {
        setStartTarget(kb);
        setStartError('');
    };

    const handleGenerate = (kb: KnowledgeBaseItem) => {
        if (isQuestionGenerationActive(kb.questionGenStatus)) return;
        setGenerateTarget(kb);
        setGenerateError('');
    };

    const handleManage = (kb: KnowledgeBaseItem) => {
        navigate(`/knowledgebase-interview/${kb.id}/questions`);
    };

    const handleViewHistory = (kb: KnowledgeBaseItem) => {
        navigate(`/knowledgebase-interview/${kb.id}/interviews`);
    };

    const handleStartSubmit = async (config: StartInterviewConfig) => {
        if (!startTarget) return;
        setStarting(true);
        setStartError('');
        try {
            const session = await knowledgeBaseApi.createInterviewSession({
                aiProvider: config.aiProvider || undefined,
                knowledgeBaseId: startTarget.id,
                category: config.category.trim() || undefined,
                difficulty: config.difficulty,
                mainQuestionCount: config.mainQuestionCount,
                followUpCount: config.followUpCount,
            });
            const kbId = startTarget.id;
            setStartTarget(null);
            navigate(`/knowledgebase-interview/${session.sessionId}`, {
                state: {knowledgeBaseId: kbId},
            });
        } catch (error) {
            setStartError(error instanceof Error ? error.message : '创建专项面试失败');
        } finally {
            setStarting(false);
        }
    };

    const handleGenerateSubmit = async (config: GenerateQuestionsConfig) => {
        if (!generateTarget) return;
        setSubmitting(true);
        setGenerateError('');
        try {
            const result = await knowledgeBaseApi.generateQuestions(generateTarget.id, {
                aiProvider: config.aiProvider || undefined,
                difficulty: config.difficulty,
                questionCount: config.questionCount,
                followUpCount: config.followUpCount,
                categoryLimit: config.categoryLimit,
            });
            const targetId = generateTarget.id;
            setGenerateTarget(null);
            toast.success('已提交 AI 出题任务，正在跳转专项题库');
            navigate(`/knowledgebase-interview/${targetId}/questions`, {
                state: {
                    highlightStatus: 'DRAFT',
                    questionGenTaskId: result.questionGenTaskId,
                },
            });
        } catch (error) {
            setGenerateError(error instanceof Error ? error.message : '生成失败，请稍后重试');
        } finally {
            setSubmitting(false);
        }
    };

    const getStagePillCount = (stage: SpecializedStageFilter): number => {
        if (stage === 'ALL') return overview.totalKbs;
        if (stage === 'READY') return overview.readyForInterviewCount;
        if (stage === 'GENERATING') return overview.generatingCount;
        return overview.needsGenerationCount;
    };

    if (loading && knowledgeBases.length === 0) {
        return <LandingSkeleton/>;
    }

    if (loadError && knowledgeBases.length === 0) {
        return (
            <div className="max-w-7xl mx-auto">
                <Card className="py-14 text-center">
                    <div
                        className="w-12 h-12 mx-auto mb-4 rounded-2xl bg-(--danger-soft) text-(--danger) flex items-center justify-center">
                        <AlertTriangle className="w-6 h-6"/>
                    </div>
                    <h2 className="text-base font-semibold text-(--text)">加载专项面试失败</h2>
                    <p className="text-sm text-(--text-muted) mt-1.5 mb-5">{loadError}</p>
                    <Button variant="primary" size="sm" onClick={() => void loadKnowledgeBases('initial')}>
                        <RefreshCw className="w-4 h-4"/>
                        重新加载
                    </Button>
                </Card>
            </div>
        );
    }

    const subtitleText = overview.totalKbs > 0
        ? `${overview.totalKbs} 份知识库资料已就绪 · 其中 ${overview.readyForInterviewCount} 份可直接开考，支持 AI 出题、题库维护与逐题深度追问`
        : '基于你的个人知识库自动生成结构化题库，定向演练核心知识点并按评分规则评估';

    return (
        <div className="max-w-7xl mx-auto space-y-6 pb-8">
            {/* 顶部页头 */}
            <header className="flex flex-col md:flex-row md:items-end justify-between gap-4">
                <div className="space-y-1 min-w-0">
                    <div
                        className="inline-flex items-center gap-2 text-[11px] font-mono font-semibold uppercase tracking-[0.14em] text-(--text-muted)">
                        <BookOpen className="w-3.5 h-3.5"/>
                        <span>Specialized Interview</span>
                    </div>
                    <h1 className="text-2xl sm:text-3xl font-bold tracking-tight text-(--text)">
                        专项面试
                    </h1>
                    <p className="text-sm text-(--text-subtle) leading-relaxed">
                        {subtitleText}
                    </p>
                </div>

                <div className="flex flex-wrap items-center gap-2.5 shrink-0">
                    <button
                        type="button"
                        onClick={() => void loadKnowledgeBases('refresh')}
                        disabled={refreshing}
                        aria-label="刷新专项面试列表"
                        title="刷新专项面试列表"
                        className="w-9 h-9 rounded-full border border-(--border) bg-(--surface) text-(--text-subtle) hover:text-(--text) hover:bg-(--surface-sunken) inline-flex items-center justify-center transition-colors disabled:opacity-50 cursor-pointer"
                    >
                        <RefreshCw className={`w-4 h-4 ${refreshing ? 'animate-spin' : ''}`}/>
                    </button>
                    <Button variant="secondary" onClick={() => navigate('/knowledgebase')}>
                        <Database className="w-4 h-4"/>
                        管理知识库
                    </Button>
                    <Button variant="primary" onClick={() => navigate('/knowledgebase/upload')}>
                        <Upload className="w-4 h-4"/>
                        上传资料
                    </Button>
                </div>
            </header>

            {/* 异步出题 AUTO-SYNC 提示条 */}
            {hasActiveGeneration && (
                <div
                    role="status"
                    className="rounded-(--radius-lg) border border-[color-mix(in_srgb,var(--info)_30%,transparent)] bg-(--info-soft) px-4 py-3 flex flex-wrap items-center justify-between gap-3"
                >
                    <div className="flex items-center gap-2.5 text-xs sm:text-sm text-(--text)">
                        <Loader2 className="w-4 h-4 text-(--info) animate-spin shrink-0"/>
                        <span>
                            当前有 <strong className="font-mono tabular-nums">{overview.generatingCount}</strong> 个知识库正在 AI 生成专项题目，完成后将自动刷新状态。
                        </span>
                    </div>
                    <Badge variant="info">AUTO-SYNC · 5s</Badge>
                </div>
            )}

            {/* 4 格 KPI 概览 */}
            <section className="grid grid-cols-2 lg:grid-cols-4 gap-3.5">
                <Card className="p-4 sm:p-5">
                    <div className="flex items-center justify-between text-xs text-(--text-muted) mb-2">
                        <span>就绪知识库</span>
                        <Database className="w-4 h-4 text-(--text-subtle)"/>
                    </div>
                    <div className="flex items-baseline gap-2">
                        <span className="font-mono text-2xl sm:text-3xl font-bold text-(--text) tabular-nums">
                            {overview.totalKbs}
                        </span>
                        <span className="text-xs text-(--text-muted)">份</span>
                    </div>
                    <p className="text-xs text-(--text-muted) mt-1.5">
                        已完成向量化索引
                    </p>
                </Card>

                <Card className="p-4 sm:p-5">
                    <div className="flex items-center justify-between text-xs text-(--text-muted) mb-2">
                        <span>可开考题库</span>
                        <CheckCircle2 className="w-4 h-4 text-(--success)"/>
                    </div>
                    <div className="flex items-baseline gap-2">
                        <span className="font-mono text-2xl sm:text-3xl font-bold text-(--text) tabular-nums">
                            {overview.readyForInterviewCount}
                        </span>
                        <span className="text-xs text-(--text-muted)">份</span>
                    </div>
                    <p className="text-xs text-(--text-muted) mt-1.5">
                        已含启用题目，随时可练
                    </p>
                </Card>

                <Card className="p-4 sm:p-5">
                    <div className="flex items-center justify-between text-xs text-(--text-muted) mb-2">
                        <span>AI 出题任务</span>
                        <Sparkles className="w-4 h-4 text-(--info)"/>
                    </div>
                    <div className="flex items-baseline gap-2">
                        <span className="font-mono text-2xl sm:text-3xl font-bold text-(--text) tabular-nums">
                            {overview.generatingCount}
                        </span>
                        <span className="text-xs text-(--text-muted)">进行中</span>
                    </div>
                    <p className="text-xs text-(--text-muted) mt-1.5">
                        {overview.needsGenerationCount > 0
                            ? `另有 ${overview.needsGenerationCount} 份待出题或待启用`
                            : '全部题库均已就绪'}
                    </p>
                </Card>

                <Card className="p-4 sm:p-5">
                    <div className="flex items-center justify-between text-xs text-(--text-muted) mb-2">
                        <span>知识切片底座</span>
                        <Layers className="w-4 h-4 text-(--text-subtle)"/>
                    </div>
                    <div className="flex items-baseline gap-2">
                        <span className="font-mono text-2xl sm:text-3xl font-bold text-(--text) tabular-nums">
                            {overview.totalChunks.toLocaleString()}
                        </span>
                        <span className="text-xs text-(--text-muted)">片</span>
                    </div>
                    <p className="text-xs text-(--text-muted) mt-1.5">
                        支持细粒度原文溯源出题
                    </p>
                </Card>
            </section>

            {/* 零知识库引导画布 */}
            {knowledgeBases.length === 0 ? (
                <Card variant="ai-highlight" className="p-6 sm:p-10">
                    <div className="max-w-3xl mx-auto text-center space-y-6">
                        <div className="space-y-2">
                            <Badge variant="ai">
                                <Sparkles className="w-3.5 h-3.5"/>
                                专项突破闭环
                            </Badge>
                            <h2 className="text-xl sm:text-2xl font-bold text-(--text) tracking-tight">
                                还没有可用于专项面试的知识库资料
                            </h2>
                            <p className="text-sm text-(--text-subtle) max-w-xl mx-auto leading-relaxed">
                                先上传你的技术笔记、八股文或架构文档并等待向量化完成，系统即可基于原文提炼专属题库并开启高强度追问面试。
                            </p>
                        </div>

                        <div className="grid grid-cols-1 sm:grid-cols-3 gap-3.5 text-left">
                            {[
                                {
                                    step: '01',
                                    title: '导入个人学习资料',
                                    desc: '在知识库上传 PDF / Markdown / Word 文档，自动完成解析与向量切片。',
                                },
                                {
                                    step: '02',
                                    title: 'AI 生成专项题库',
                                    desc: '按难度、方向与追问深度批量产出草稿题，人工审校启用高质量题。',
                                },
                                {
                                    step: '03',
                                    title: '定点抽题与复盘',
                                    desc: '从已启用题库精准抽题演练，按评分规则自动评估并沉淀错题复盘。',
                                },
                            ].map((item) => (
                                <div
                                    key={item.step}
                                    className="p-4 rounded-xl bg-(--surface) border border-(--border) space-y-1.5"
                                >
                                    <span className="font-mono text-xs font-semibold text-(--text-muted)">
                                        STEP {item.step}
                                    </span>
                                    <h3 className="text-sm font-semibold text-(--text)">{item.title}</h3>
                                    <p className="text-xs text-(--text-subtle) leading-relaxed">{item.desc}</p>
                                </div>
                            ))}
                        </div>

                        <div className="flex flex-wrap items-center justify-center gap-3 pt-2">
                            <Button variant="ai" size="lg" onClick={() => navigate('/knowledgebase/upload')}>
                                <Upload className="w-4 h-4"/>
                                上传第一份资料
                            </Button>
                            <Button variant="secondary" size="lg" onClick={() => navigate('/knowledgebase')}>
                                <Database className="w-4 h-4"/>
                                查看知识库进度
                            </Button>
                        </div>
                    </div>
                </Card>
            ) : (
                <Card className="p-4 sm:p-5 space-y-4">
                    {/* 分类胶囊（存在分类时展示） */}
                    {overview.categories.length > 0 && (
                        <div className="flex items-center gap-2 overflow-x-auto pb-1">
                            <span
                                className="inline-flex items-center gap-1 text-xs font-medium text-(--text-muted) shrink-0 mr-1">
                                <FolderOpen className="w-3.5 h-3.5"/>
                                分类
                            </span>
                            <button
                                type="button"
                                onClick={() => setSelectedCategory(null)}
                                className={`inline-flex items-center gap-1.5 px-3 py-1.5 rounded-full text-xs font-medium border transition-colors whitespace-nowrap shrink-0 cursor-pointer ${
                                    selectedCategory === null
                                        ? 'bg-(--primary) text-(--on-primary) border-(--primary)'
                                        : 'bg-(--surface) text-(--text-subtle) border-(--border) hover:text-(--text) hover:bg-(--surface-sunken)'
                                }`}
                            >
                                <span>全部</span>
                                <span
                                    className={`font-mono text-[11px] tabular-nums ${selectedCategory === null ? 'opacity-80' : 'text-(--text-muted)'}`}>
                                    {knowledgeBases.length}
                                </span>
                            </button>
                            {overview.categories.map((cat) => {
                                const active = selectedCategory === cat.name;
                                return (
                                    <button
                                        key={cat.name}
                                        type="button"
                                        onClick={() => setSelectedCategory(active ? null : cat.name)}
                                        className={`inline-flex items-center gap-1.5 px-3 py-1.5 rounded-full text-xs font-medium border transition-colors whitespace-nowrap shrink-0 cursor-pointer ${
                                            active
                                                ? 'bg-(--primary) text-(--on-primary) border-(--primary)'
                                                : 'bg-(--surface) text-(--text-subtle) border-(--border) hover:text-(--text) hover:bg-(--surface-sunken)'
                                        }`}
                                    >
                                        <span>{cat.name}</span>
                                        <span
                                            className={`font-mono text-[11px] tabular-nums ${active ? 'opacity-80' : 'text-(--text-muted)'}`}>
                                            {cat.count}
                                        </span>
                                    </button>
                                );
                            })}
                        </div>
                    )}

                    {/* 阶段筛选 + 搜索 + 排序 */}
                    <div
                        className={`flex flex-wrap items-center justify-between gap-2.5 ${
                            overview.categories.length > 0 ? 'pt-3 border-t border-(--border)' : ''
                        }`}
                    >
                        <div className="flex items-center gap-1.5 overflow-x-auto pb-0.5 max-w-full">
                            {STAGE_PILLS.map((pill) => {
                                const active = stageFilter === pill.value;
                                const count = getStagePillCount(pill.value);
                                return (
                                    <button
                                        key={pill.value}
                                        type="button"
                                        onClick={() => setStageFilter(pill.value)}
                                        className={`inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full text-xs font-medium border transition-colors whitespace-nowrap shrink-0 cursor-pointer ${
                                            active
                                                ? 'bg-(--primary) text-(--on-primary) border-(--primary)'
                                                : 'bg-(--surface) text-(--text-subtle) border-(--border) hover:text-(--text) hover:bg-(--surface-sunken)'
                                        }`}
                                    >
                                        <span>{pill.label}</span>
                                        <span
                                            className={`font-mono text-[11px] tabular-nums ${active ? 'opacity-80' : 'text-(--text-muted)'}`}>
                                            {count}
                                        </span>
                                    </button>
                                );
                            })}
                        </div>

                        <div className="flex flex-wrap items-center gap-2 w-full sm:w-auto">
                            <div className="relative w-full sm:w-56">
                                <Search
                                    className="w-3.5 h-3.5 text-(--text-muted) absolute left-3 top-1/2 -translate-y-1/2 pointer-events-none"/>
                                <input
                                    type="text"
                                    value={keyword}
                                    onChange={(event) => setKeyword(event.target.value)}
                                    placeholder="搜索知识库名称或文件名..."
                                    aria-label="搜索专项面试知识库"
                                    className="w-full h-8 pl-8 pr-7 rounded-full text-xs bg-(--surface) border border-(--border) text-(--text) placeholder:text-(--text-muted) focus:outline-none focus:border-(--text) transition-colors"
                                />
                                {keyword && (
                                    <button
                                        type="button"
                                        onClick={() => setKeyword('')}
                                        aria-label="清空搜索"
                                        className="absolute right-2 top-1/2 -translate-y-1/2 p-0.5 rounded-full text-(--text-muted) hover:text-(--text) hover:bg-(--surface-sunken) cursor-pointer"
                                    >
                                        <X className="w-3 h-3"/>
                                    </button>
                                )}
                            </div>

                            <select
                                value={sortKey}
                                onChange={(event) => setSortKey(event.target.value as SpecializedSortKey)}
                                aria-label="排序方式"
                                className="h-8 px-3 rounded-full text-xs font-medium bg-(--surface) border border-(--border) text-(--text-subtle) focus:outline-none focus:border-(--text) cursor-pointer shrink-0"
                            >
                                {SORT_OPTIONS.map((option) => (
                                    <option key={option.value} value={option.value}>
                                        {option.label}
                                    </option>
                                ))}
                            </select>

                            {hasActiveFilters && (
                                <Button variant="ghost" size="sm" onClick={handleResetFilters}>
                                    重置
                                </Button>
                            )}
                        </div>
                    </div>

                    {/* 列表网格或筛选空态 */}
                    {filteredAndSorted.length === 0 ? (
                        <div className="py-14 text-center space-y-2">
                            <div
                                className="w-11 h-11 mx-auto rounded-2xl bg-(--surface-sunken) border border-(--border) flex items-center justify-center text-(--text-muted)">
                                <SearchX className="w-5 h-5"/>
                            </div>
                            <h3 className="text-sm font-semibold text-(--text)">没有匹配的专项题库</h3>
                            <p className="text-xs text-(--text-muted)">
                                尝试修改搜索词或切换分类与题库状态筛选。
                            </p>
                            {hasActiveFilters && (
                                <div className="pt-2">
                                    <Button variant="secondary" size="sm" onClick={handleResetFilters}>
                                        清空全部筛选
                                    </Button>
                                </div>
                            )}
                        </div>
                    ) : (
                        <div className="grid grid-cols-1 md:grid-cols-2 xl:grid-cols-3 gap-4">
                            {filteredAndSorted.map((kb) => (
                                <KnowledgeBaseCard
                                    key={kb.id}
                                    kb={kb}
                                    onStart={handleStart}
                                    onGenerate={handleGenerate}
                                    onManage={handleManage}
                                    onViewHistory={handleViewHistory}
                                    onStatsLoaded={handleCardStatsLoaded}
                                />
                            ))}
                        </div>
                    )}
                </Card>
            )}

            <StartKnowledgeBaseInterviewModal
                open={startTarget !== null}
                knowledgeBase={startTarget}
                defaultDifficulty={DEFAULT_DIFFICULTY}
                starting={starting}
                error={startError}
                onClose={() => {
                    if (!starting) {
                        setStartTarget(null);
                        setStartError('');
                    }
                }}
                onStart={handleStartSubmit}
            />

            <GenerateKnowledgeBaseQuestionsModal
                open={generateTarget !== null}
                knowledgeBaseName={generateTarget?.name || ''}
                defaultDifficulty={DEFAULT_DIFFICULTY}
                defaultCategoryLimit={DEFAULT_CATEGORY_LIMIT}
                submitting={submitting}
                error={generateError}
                onClose={() => {
                    if (!submitting) {
                        setGenerateTarget(null);
                        setGenerateError('');
                    }
                }}
                onSubmit={handleGenerateSubmit}
            />
        </div>
    );
}
