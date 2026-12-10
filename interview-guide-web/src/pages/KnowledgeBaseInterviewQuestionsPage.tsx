import {type SubmitEvent, useCallback, useEffect, useMemo, useState} from 'react';
import {useLocation, useNavigate, useParams} from 'react-router-dom';
import {
    AlertCircle,
    Archive,
    ArrowLeft,
    BarChart3,
    BookOpen,
    Check,
    ChevronLeft,
    ChevronRight,
    ChevronsLeft,
    ChevronsRight,
    Loader2,
    Play,
    Plus,
    Search,
    Sparkles,
    Trash2,
    X,
} from 'lucide-react';
import {
    knowledgeBaseApi,
    type KnowledgeBaseItem,
    type KnowledgeBaseQuestion,
    type KnowledgeBaseQuestionStatus,
    type QuestionGenStatus,
    type QuestionGenStatusResponse,
} from '../api/knowledgebase';
import {DEFAULT_CATEGORY_LIMIT, DEFAULT_DIFFICULTY, DIFFICULTY_OPTIONS,} from '../constants/knowledgebaseInterview';
import DeleteConfirmDialog from '../components/DeleteConfirmDialog';
import QuestionFormDrawer, {
    buildQuestionPayload,
    emptyQuestionForm,
    formFromQuestion,
    type QuestionFormState,
} from '../components/knowledgebaseInterview/QuestionFormDrawer';
import GenerateKnowledgeBaseQuestionsModal, {
    type GenerateQuestionsConfig,
} from '../components/knowledgebaseInterview/GenerateKnowledgeBaseQuestionsModal';
import StartKnowledgeBaseInterviewModal, {
    type StartInterviewConfig,
} from '../components/knowledgebaseInterview/StartKnowledgeBaseInterviewModal';
import QuestionCard from '../components/knowledgebaseInterview/QuestionCard';
import {Badge, Button, Card, useToast} from '../components/ui';
import {
    getQuestionGenerationNotice,
    isQuestionGenerationActive,
    shouldRefreshGeneratedQuestions,
} from './questionGenerationStatus';

interface QuestionFilters {
    status: KnowledgeBaseQuestionStatus | '';
    category: string;
    difficulty: string;
    keyword: string;
}

const EMPTY_FILTERS: QuestionFilters = {
    status: '',
    category: '',
    difficulty: '',
    keyword: '',
};

const STATUS_TABS: Array<{ value: KnowledgeBaseQuestionStatus | ''; label: string }> = [
    {value: '', label: '全部'},
    {value: 'DRAFT', label: '草稿'},
    {value: 'ACTIVE', label: '已启用'},
    {value: 'ARCHIVED', label: '已归档'},
];

interface LocationState {
    highlightStatus?: KnowledgeBaseQuestionStatus;
    questionGenTaskId?: string | null;
}

function QuestionsPageSkeleton() {
    return (
        <div className="max-w-7xl mx-auto space-y-6 animate-pulse">
            <div className="space-y-2">
                <div className="h-4 w-28 rounded bg-(--skeleton-bg)"/>
                <div className="h-8 w-72 rounded-lg bg-(--skeleton-bg)"/>
                <div className="h-4 w-56 rounded bg-(--skeleton-bg)"/>
            </div>
            <div className="h-28 rounded-(--radius-lg) bg-(--surface) border border-(--border)"/>
            <div className="space-y-3">
                {[0, 1, 2].map((i) => (
                    <div key={i} className="h-32 rounded-(--radius-lg) bg-(--surface) border border-(--border)"/>
                ))}
            </div>
        </div>
    );
}

export default function KnowledgeBaseInterviewQuestionsPage() {
    const {knowledgeBaseId} = useParams<{ knowledgeBaseId: string }>();
    const navigate = useNavigate();
    const location = useLocation();
    const toast = useToast();
    const routeState = location.state as LocationState | undefined;
    const initialHighlight = routeState?.highlightStatus;

    const knowledgeBaseIdNum = knowledgeBaseId ? parseInt(knowledgeBaseId, 10) : NaN;

    const [knowledgeBase, setKnowledgeBase] = useState<KnowledgeBaseItem | null>(null);
    const [loadingKb, setLoadingKb] = useState(true);

    const [allQuestions, setAllQuestions] = useState<KnowledgeBaseQuestion[]>([]);
    const [questions, setQuestions] = useState<KnowledgeBaseQuestion[]>([]);
    const [loadingQuestions, setLoadingQuestions] = useState(false);
    const [categoryOptions, setCategoryOptions] = useState<string[]>([]);

    const [filters, setFilters] = useState<QuestionFilters>({
        ...EMPTY_FILTERS,
        status: initialHighlight ?? '',
    });

    const [startOpen, setStartOpen] = useState(false);
    const [startingInterview, setStartingInterview] = useState(false);
    const [startError, setStartError] = useState('');

    const [generateOpen, setGenerateOpen] = useState(false);
    const [submitting, setSubmitting] = useState(false);
    const [generateError, setGenerateError] = useState('');
    const [generationStatus, setGenerationStatus] =
        useState<QuestionGenStatusResponse | null>(null);
    const [trackedTaskId, setTrackedTaskId] =
        useState<string | null>(routeState?.questionGenTaskId || null);

    const [formOpen, setFormOpen] = useState(false);
    const [editingQuestion, setEditingQuestion] = useState<KnowledgeBaseQuestion | null>(null);
    const [form, setForm] = useState<QuestionFormState>(emptyQuestionForm());
    const [formError, setFormError] = useState('');
    const [saving, setSaving] = useState(false);

    const [deleteQuestion, setDeleteQuestion] = useState<KnowledgeBaseQuestion | null>(null);
    const [batchDeleteOpen, setBatchDeleteOpen] = useState(false);
    const [deleting, setDeleting] = useState(false);
    const [actionError, setActionError] = useState('');

    const [selectedIds, setSelectedIds] = useState<Set<number>>(new Set());
    const [batchRunning, setBatchRunning] = useState(false);

    const [page, setPage] = useState(0);
    const [pageSize, setPageSize] = useState(10);

    const loadKnowledgeBase = useCallback(async () => {
        if (Number.isNaN(knowledgeBaseIdNum)) {
            setLoadingKb(false);
            return;
        }
        setLoadingKb(true);
        try {
            const detail = await knowledgeBaseApi.getKnowledgeBase(knowledgeBaseIdNum);
            setKnowledgeBase(detail);
        } catch {
            setKnowledgeBase(null);
        } finally {
            setLoadingKb(false);
        }
    }, [knowledgeBaseIdNum]);

    const loadQuestions = useCallback(async () => {
        if (Number.isNaN(knowledgeBaseIdNum)) {
            setAllQuestions([]);
            setQuestions([]);
            setCategoryOptions([]);
            return;
        }
        setLoadingQuestions(true);
        try {
            const [all, filtered] = await Promise.all([
                knowledgeBaseApi.listQuestions(knowledgeBaseIdNum),
                knowledgeBaseApi.listQuestions(knowledgeBaseIdNum, filters),
            ]);
            setAllQuestions(all);
            setQuestions(filtered);
            const categories = new Set<string>();
            all.forEach((q) => {
                if (q.category) categories.add(q.category);
            });
            setCategoryOptions(Array.from(categories).sort((a, b) => a.localeCompare(b)));
        } finally {
            setLoadingQuestions(false);
        }
    }, [filters, knowledgeBaseIdNum]);

    useEffect(() => {
        void loadKnowledgeBase();
    }, [loadKnowledgeBase]);

    useEffect(() => {
        void loadQuestions();
    }, [loadQuestions]);

    useEffect(() => {
        if (Number.isNaN(knowledgeBaseIdNum)) return;
        let cancelled = false;
        let timer: ReturnType<typeof setTimeout> | undefined;
        let previousStatus: QuestionGenStatus | null = null;

        const poll = async () => {
            try {
                const current = await knowledgeBaseApi.getQuestionGenerationStatus(knowledgeBaseIdNum);
                if (cancelled) return;

                const sameTask = trackedTaskId === null
                    || current.questionGenTaskId === trackedTaskId;
                setGenerationStatus(current);
                if (
                    current.questionGenTaskId &&
                    trackedTaskId === null &&
                    isQuestionGenerationActive(current.questionGenStatus)
                ) {
                    setTrackedTaskId(current.questionGenTaskId);
                }

                if (
                    shouldRefreshGeneratedQuestions(
                        previousStatus,
                        current.questionGenStatus,
                        sameTask
                    )
                ) {
                    setFilters({
                        status: 'DRAFT',
                        category: '',
                        difficulty: current.questionGenConfig?.difficulty || '',
                        keyword: '',
                    });
                    void loadKnowledgeBase();
                }
                previousStatus = current.questionGenStatus;

                if (isQuestionGenerationActive(current.questionGenStatus)) {
                    timer = setTimeout(poll, 3000);
                }
            } catch {
                if (!cancelled && trackedTaskId !== null) {
                    timer = setTimeout(poll, 3000);
                }
            }
        };

        void poll();
        return () => {
            cancelled = true;
            if (timer) clearTimeout(timer);
        };
    }, [knowledgeBaseIdNum, trackedTaskId, loadKnowledgeBase]);

    useEffect(() => {
        setSelectedIds(new Set());
        setPage(0);
    }, [filters]);

    const statusCounts = useMemo(() => {
        return allQuestions.reduce<Record<KnowledgeBaseQuestionStatus, number>>(
            (counts, q) => {
                counts[q.status] += 1;
                return counts;
            },
            {DRAFT: 0, ACTIVE: 0, ARCHIVED: 0, STALE: 0}
        );
    }, [allQuestions]);

    const totalPages = Math.max(1, Math.ceil(questions.length / pageSize));
    const safePage = Math.min(page, totalPages - 1);
    const pagedQuestions = useMemo(
        () => questions.slice(safePage * pageSize, safePage * pageSize + pageSize),
        [questions, safePage, pageSize]
    );
    const allOnPageSelected =
        pagedQuestions.length > 0 && pagedQuestions.every((q) => selectedIds.has(q.id));

    const hasActiveFilters = Boolean(
        filters.status || filters.category || filters.difficulty || filters.keyword.trim()
    );

    const toggleSelectAll = () => {
        setSelectedIds((prev) => {
            const next = new Set(prev);
            pagedQuestions.forEach((q) => {
                if (allOnPageSelected) next.delete(q.id);
                else next.add(q.id);
            });
            return next;
        });
    };

    const toggleSelectOne = (id: number) => {
        setSelectedIds((prev) => {
            const next = new Set(prev);
            if (next.has(id)) next.delete(id);
            else next.add(id);
            return next;
        });
    };

    const clearSelection = () => setSelectedIds(new Set());

    const openCreateForm = () => {
        setEditingQuestion(null);
        setForm(
            emptyQuestionForm({
                category: filters.category,
                difficulty: filters.difficulty || DEFAULT_DIFFICULTY,
            })
        );
        setFormError('');
        setFormOpen(true);
    };

    const openEditForm = (question: KnowledgeBaseQuestion) => {
        setEditingQuestion(question);
        setForm(formFromQuestion(question));
        setFormError('');
        setFormOpen(true);
    };

    const handleStartSubmit = async (config: StartInterviewConfig) => {
        if (!knowledgeBase) return;
        setStartingInterview(true);
        setStartError('');
        try {
            const session = await knowledgeBaseApi.createInterviewSession({
                aiProvider: config.aiProvider || undefined,
                knowledgeBaseId: knowledgeBase.id,
                category: config.category.trim() || undefined,
                difficulty: config.difficulty,
                mainQuestionCount: config.mainQuestionCount,
                followUpCount: config.followUpCount,
            });
            setStartOpen(false);
            navigate(`/knowledgebase-interview/${session.sessionId}`, {
                state: {knowledgeBaseId: knowledgeBase.id},
            });
        } catch (error) {
            setStartError(error instanceof Error ? error.message : '创建专项面试失败');
        } finally {
            setStartingInterview(false);
        }
    };

    const handleGenerate = async (config: GenerateQuestionsConfig) => {
        if (Number.isNaN(knowledgeBaseIdNum)) return;
        setSubmitting(true);
        setGenerateError('');
        try {
            const result = await knowledgeBaseApi.generateQuestions(knowledgeBaseIdNum, {
                aiProvider: config.aiProvider || undefined,
                difficulty: config.difficulty,
                questionCount: config.questionCount,
                followUpCount: config.followUpCount,
                categoryLimit: config.categoryLimit,
            });
            setGenerateOpen(false);
            setGenerationStatus(result);
            setTrackedTaskId(result.questionGenTaskId);
            toast.success('已提交 AI 生成题目任务');
        } catch (error) {
            setGenerateError(error instanceof Error ? error.message : '生成失败，请稍后重试');
        } finally {
            setSubmitting(false);
        }
    };

    const generationNotice = generationStatus
        ? getQuestionGenerationNotice(generationStatus)
        : null;
    const generationActive = isQuestionGenerationActive(generationStatus?.questionGenStatus);
    const retryConfig = generationStatus?.questionGenConfig
        ? {
            aiProvider: generationStatus.questionGenConfig.aiProvider ?? undefined,
            difficulty: generationStatus.questionGenConfig.difficulty,
            questionCount: generationStatus.questionGenConfig.questionCount,
            followUpCount: generationStatus.questionGenConfig.followUpCount,
            categoryLimit: generationStatus.questionGenConfig.categoryLimit,
        }
        : null;

    const handleSaveQuestion = async (event: SubmitEvent) => {
        event.preventDefault();
        if (Number.isNaN(knowledgeBaseIdNum)) return;
        const payload = buildQuestionPayload(form);
        if (!payload.question) {
            setFormError('题干不能为空');
            return;
        }
        if (!payload.category) {
            setFormError('考核方向不能为空');
            return;
        }
        setSaving(true);
        try {
            if (editingQuestion) {
                await knowledgeBaseApi.updateQuestion(editingQuestion.id, payload);
                toast.success('题目已更新');
            } else {
                await knowledgeBaseApi.createQuestion(knowledgeBaseIdNum, payload);
                toast.success('已新增专项题目');
            }
            setFormOpen(false);
            await loadQuestions();
        } catch (error) {
            setFormError(error instanceof Error ? error.message : '保存失败');
        } finally {
            setSaving(false);
        }
    };

    const handleDeleteQuestion = async () => {
        if (!deleteQuestion) return;
        setDeleting(true);
        setActionError('');
        try {
            await knowledgeBaseApi.deleteQuestion(deleteQuestion.id);
            setDeleteQuestion(null);
            toast.success('题目已删除');
            await loadQuestions();
        } catch (error) {
            setActionError(error instanceof Error ? error.message : '删除失败');
        } finally {
            setDeleting(false);
        }
    };

    const handleUpdateStatus = async (questionId: number, status: KnowledgeBaseQuestionStatus) => {
        setActionError('');
        try {
            await knowledgeBaseApi.updateQuestionStatus(questionId, status);
            toast.success(status === 'ACTIVE' ? '题目已启用，可用于专项面试' : '题目已归档');
            await loadQuestions();
        } catch (error) {
            setActionError(error instanceof Error ? error.message : '更新状态失败');
        }
    };

    const handleBatchUpdateStatus = async (status: KnowledgeBaseQuestionStatus) => {
        if (selectedIds.size === 0) return;
        setBatchRunning(true);
        setActionError('');
        const ids = Array.from(selectedIds);
        let failed = 0;
        await Promise.all(
            ids.map((id) =>
                knowledgeBaseApi.updateQuestionStatus(id, status).catch(() => {
                    failed += 1;
                })
            )
        );
        setBatchRunning(false);
        if (failed > 0) {
            setActionError(`${failed} 道题目更新失败，请重试`);
        } else {
            toast.success(
                status === 'ACTIVE'
                    ? `已批量启用 ${ids.length} 道题目`
                    : `已批量归档 ${ids.length} 道题目`
            );
        }
        setSelectedIds(new Set());
        await loadQuestions();
    };

    const handleBatchDelete = async () => {
        if (selectedIds.size === 0) return;
        setBatchRunning(true);
        setActionError('');
        const ids = Array.from(selectedIds);
        let failed = 0;
        await Promise.all(
            ids.map((id) =>
                knowledgeBaseApi.deleteQuestion(id).catch(() => {
                    failed += 1;
                })
            )
        );
        setBatchRunning(false);
        setBatchDeleteOpen(false);
        if (failed > 0) {
            setActionError(`${failed} 道题目删除失败，请重试`);
        } else {
            toast.success(`已批量删除 ${ids.length} 道题目`);
        }
        setSelectedIds(new Set());
        await loadQuestions();
    };

    if (loadingKb) {
        return <QuestionsPageSkeleton/>;
    }

    if (Number.isNaN(knowledgeBaseIdNum) || !knowledgeBase) {
        return (
            <div className="max-w-3xl mx-auto">
                <Card className="py-14 text-center space-y-4">
                    <p className="text-sm text-(--text-muted)">知识库不存在或已被删除</p>
                    <div>
                        <Button variant="primary" size="sm" onClick={() => navigate('/knowledgebase-interview')}>
                            返回专项面试
                        </Button>
                    </div>
                </Card>
            </div>
        );
    }

    return (
        <div className="max-w-7xl mx-auto space-y-6 pb-8">
            {/* 顶部页头 */}
            <header className="flex flex-col lg:flex-row lg:items-end justify-between gap-4">
                <div className="min-w-0 space-y-1.5">
                    <button
                        type="button"
                        onClick={() => navigate('/knowledgebase-interview')}
                        className="inline-flex items-center gap-1.5 text-xs font-medium text-(--text-muted) hover:text-(--text) transition-colors cursor-pointer"
                    >
                        <ArrowLeft className="w-3.5 h-3.5"/>
                        返回专项面试
                    </button>

                    <div className="flex flex-wrap items-center gap-2.5">
                        <h1 className="text-2xl sm:text-[28px] font-bold tracking-tight text-(--text) truncate">
                            {knowledgeBase.name}
                        </h1>
                        <Badge variant="neutral">
                            <BookOpen className="w-3 h-3"/>
                            专项题库
                        </Badge>
                    </div>
                    <p className="text-sm text-(--text-subtle)">
                        共 {allQuestions.length} 道题（已启用 {statusCounts.ACTIVE} · 草稿 {statusCounts.DRAFT} ·
                        已归档 {statusCounts.ARCHIVED}），审核启用后可直接用于专项面试
                    </p>
                </div>

                <div className="flex flex-wrap items-center gap-2 shrink-0">
                    <Button
                        variant="secondary"
                        size="sm"
                        onClick={() => navigate(`/knowledgebase-interview/${knowledgeBaseIdNum}/interviews`)}
                    >
                        <BarChart3 className="w-4 h-4"/>
                        专项复盘
                    </Button>
                    <Button
                        variant="secondary"
                        size="sm"
                        onClick={openCreateForm}
                    >
                        <Plus className="w-4 h-4"/>
                        手动新增
                    </Button>
                    <Button
                        variant="ai"
                        size="sm"
                        disabled={generationActive}
                        onClick={() => setGenerateOpen(true)}
                    >
                        {generationActive ? (
                            <Loader2 className="w-4 h-4 animate-spin"/>
                        ) : (
                            <Sparkles className="w-4 h-4"/>
                        )}
                        {generationActive ? 'AI 生成中' : 'AI 生成题目'}
                    </Button>
                    <Button
                        variant="primary"
                        size="sm"
                        disabled={statusCounts.ACTIVE === 0}
                        title={statusCounts.ACTIVE === 0 ? '请先启用至少 1 道题目' : '开始专项面试'}
                        onClick={() => {
                            setStartError('');
                            setStartOpen(true);
                        }}
                    >
                        <Play className="w-4 h-4"/>
                        开始专项面试
                    </Button>
                </div>
            </header>

            {/* 出题状态提示条 */}
            {generationNotice && (
                <div
                    className={`rounded-(--radius-lg) border px-4 py-3 text-xs sm:text-sm flex flex-wrap items-center justify-between gap-3 ${
                        generationNotice.tone === 'error'
                            ? 'border-[color-mix(in_srgb,var(--danger)_30%,transparent)] bg-(--danger-soft) text-(--danger)'
                            : generationNotice.tone === 'warning'
                                ? 'border-[color-mix(in_srgb,var(--warning)_30%,transparent)] bg-(--warning-soft) text-(--warning)'
                                : generationNotice.tone === 'success'
                                    ? 'border-[color-mix(in_srgb,var(--success)_30%,transparent)] bg-(--success-soft) text-(--success)'
                                    : 'border-[color-mix(in_srgb,var(--info)_30%,transparent)] bg-(--info-soft) text-(--info)'
                    }`}
                >
                    <span className="inline-flex items-center gap-2">
                        {generationActive && <Loader2 className="w-4 h-4 animate-spin shrink-0"/>}
                        {generationNotice.text}
                    </span>
                    {generationStatus?.questionGenStatus === 'FAILED' && (
                        <Button
                            variant="secondary"
                            size="sm"
                            onClick={() => {
                                setGenerateError('');
                                setGenerateOpen(true);
                            }}
                        >
                            重新生成
                        </Button>
                    )}
                </div>
            )}

            {/* 筛选与题库主卡片 */}
            <Card className="p-4 sm:p-5 space-y-4">
                {/* 状态 Tabs + 搜索 + 方向/难度筛选 */}
                <div className="flex flex-wrap items-center justify-between gap-3">
                    <div className="flex items-center gap-1.5 overflow-x-auto pb-0.5 max-w-full">
                        {STATUS_TABS.map((tab) => {
                            const count =
                                tab.value === '' ? allQuestions.length : statusCounts[tab.value] ?? 0;
                            const active = filters.status === tab.value;
                            return (
                                <button
                                    key={tab.value || 'all'}
                                    type="button"
                                    onClick={() => setFilters((prev) => ({...prev, status: tab.value}))}
                                    className={`inline-flex items-center gap-1.5 px-3 py-1.5 rounded-full text-xs font-medium border transition-colors whitespace-nowrap shrink-0 cursor-pointer ${
                                        active
                                            ? 'bg-(--primary) text-(--on-primary) border-(--primary)'
                                            : 'bg-(--surface) text-(--text-subtle) border-(--border) hover:text-(--text) hover:bg-(--surface-sunken)'
                                    }`}
                                >
                                    <span>{tab.label}</span>
                                    <span
                                        className={`font-mono text-[11px] tabular-nums ${
                                            active ? 'opacity-80' : 'text-(--text-muted)'
                                        }`}
                                    >
                                        {count}
                                    </span>
                                </button>
                            );
                        })}
                    </div>

                    <div className="flex flex-wrap items-center gap-2 w-full lg:w-auto">
                        <div className="relative w-full sm:w-56">
                            <Search
                                className="w-3.5 h-3.5 text-(--text-muted) absolute left-3 top-1/2 -translate-y-1/2 pointer-events-none"/>
                            <input
                                value={filters.keyword}
                                onChange={(event) =>
                                    setFilters((prev) => ({...prev, keyword: event.target.value}))
                                }
                                placeholder="搜索题干 / 参考答案..."
                                aria-label="搜索专项题目"
                                className="w-full h-8 pl-8 pr-7 rounded-full text-xs bg-(--surface) border border-(--border) text-(--text) placeholder:text-(--text-muted) focus:outline-none focus:border-(--text) transition-colors"
                            />
                            {filters.keyword && (
                                <button
                                    type="button"
                                    onClick={() => setFilters((prev) => ({...prev, keyword: ''}))}
                                    aria-label="清空搜索"
                                    className="absolute right-2 top-1/2 -translate-y-1/2 p-0.5 rounded-full text-(--text-muted) hover:text-(--text) cursor-pointer"
                                >
                                    <X className="w-3 h-3"/>
                                </button>
                            )}
                        </div>

                        <select
                            value={filters.category}
                            onChange={(event) =>
                                setFilters((prev) => ({...prev, category: event.target.value}))
                            }
                            aria-label="按方向筛选"
                            className="h-8 px-3 rounded-full text-xs font-medium bg-(--surface) border border-(--border) text-(--text-subtle) focus:outline-none focus:border-(--text) cursor-pointer"
                        >
                            <option value="">全部方向</option>
                            {categoryOptions.map((category) => (
                                <option key={category} value={category}>
                                    {category}
                                </option>
                            ))}
                        </select>

                        <select
                            value={filters.difficulty}
                            onChange={(event) =>
                                setFilters((prev) => ({...prev, difficulty: event.target.value}))
                            }
                            aria-label="按难度筛选"
                            className="h-8 px-3 rounded-full text-xs font-medium bg-(--surface) border border-(--border) text-(--text-subtle) focus:outline-none focus:border-(--text) cursor-pointer"
                        >
                            <option value="">全部难度</option>
                            {DIFFICULTY_OPTIONS.map((option) => (
                                <option key={option.value} value={option.value}>
                                    {option.label}
                                </option>
                            ))}
                        </select>

                        {hasActiveFilters && (
                            <Button
                                variant="ghost"
                                size="sm"
                                onClick={() => setFilters(EMPTY_FILTERS)}
                            >
                                重置
                            </Button>
                        )}
                    </div>
                </div>

                {/* 批量选择工具条 */}
                {questions.length > 0 && (
                    <div className="flex flex-wrap items-center justify-between gap-3 pt-3 border-t border-(--border)">
                        <div className="flex flex-wrap items-center gap-3">
                            <label
                                className="inline-flex items-center gap-2 text-xs font-medium text-(--text-subtle) cursor-pointer">
                                <input
                                    type="checkbox"
                                    checked={allOnPageSelected}
                                    onChange={toggleSelectAll}
                                    className="w-4 h-4 rounded border-(--border) accent-(--primary) cursor-pointer"
                                />
                                {allOnPageSelected ? '取消本页全选' : '选择本页全部'}
                            </label>

                            {selectedIds.size > 0 && (
                                <span className="text-xs text-(--text-muted)">
                                    已选{' '}
                                    <strong className="font-mono tabular-nums text-(--text)">
                                        {selectedIds.size}
                                    </strong>{' '}
                                    道
                                </span>
                            )}
                        </div>

                        {selectedIds.size > 0 && (
                            <div className="flex flex-wrap items-center gap-1.5">
                                <button
                                    type="button"
                                    onClick={() => void handleBatchUpdateStatus('ACTIVE')}
                                    disabled={batchRunning}
                                    className="inline-flex items-center gap-1 px-2.5 py-1 rounded-full text-xs font-medium bg-(--success-soft) text-(--success) hover:opacity-85 disabled:opacity-50 whitespace-nowrap cursor-pointer"
                                >
                                    <Check className="w-3.5 h-3.5"/>
                                    批量启用
                                </button>
                                <button
                                    type="button"
                                    onClick={() => void handleBatchUpdateStatus('ARCHIVED')}
                                    disabled={batchRunning}
                                    className="inline-flex items-center gap-1 px-2.5 py-1 rounded-full text-xs font-medium bg-(--surface-sunken) text-(--text-subtle) border border-(--border) hover:text-(--text) disabled:opacity-50 whitespace-nowrap cursor-pointer"
                                >
                                    <Archive className="w-3.5 h-3.5"/>
                                    批量归档
                                </button>
                                <button
                                    type="button"
                                    onClick={() => setBatchDeleteOpen(true)}
                                    disabled={batchRunning}
                                    className="inline-flex items-center gap-1 px-2.5 py-1 rounded-full text-xs font-medium bg-(--danger-soft) text-(--danger) hover:opacity-85 disabled:opacity-50 whitespace-nowrap cursor-pointer"
                                >
                                    <Trash2 className="w-3.5 h-3.5"/>
                                    批量删除
                                </button>
                                <button
                                    type="button"
                                    onClick={clearSelection}
                                    disabled={batchRunning}
                                    className="inline-flex items-center gap-1 px-2 py-1 rounded-full text-xs text-(--text-muted) hover:text-(--text) whitespace-nowrap cursor-pointer"
                                >
                                    <X className="w-3.5 h-3.5"/>
                                    清空
                                </button>
                                {batchRunning && (
                                    <Loader2 className="w-4 h-4 animate-spin text-(--text-muted)"/>
                                )}
                            </div>
                        )}
                    </div>
                )}

                {actionError && (
                    <div
                        className="p-3 rounded-xl bg-(--danger-soft) border border-[color-mix(in_srgb,var(--danger)_28%,transparent)] flex items-center gap-2 text-xs text-(--danger)">
                        <AlertCircle className="w-4 h-4 shrink-0"/>
                        <span>{actionError}</span>
                    </div>
                )}

                {/* 题目列表 */}
                <div className="space-y-3">
                    {loadingQuestions ? (
                        <div className="space-y-3 animate-pulse">
                            {[0, 1, 2].map((i) => (
                                <div key={i} className="h-28 rounded-(--radius-lg) bg-(--surface-sunken)"/>
                            ))}
                        </div>
                    ) : questions.length === 0 ? (
                        <div className="py-14 text-center space-y-3">
                            <p className="text-sm text-(--text-muted)">当前条件下暂无题目</p>
                            <div className="flex flex-wrap items-center justify-center gap-2.5">
                                <Button
                                    variant="ai"
                                    size="sm"
                                    disabled={generationActive}
                                    onClick={() => setGenerateOpen(true)}
                                >
                                    <Sparkles className="w-4 h-4"/>
                                    AI 生成第一批题目
                                </Button>
                                {hasActiveFilters && (
                                    <Button
                                        variant="secondary"
                                        size="sm"
                                        onClick={() => setFilters(EMPTY_FILTERS)}
                                    >
                                        查看全部题目
                                    </Button>
                                )}
                            </div>
                        </div>
                    ) : (
                        <>
                            {pagedQuestions.map((question) => (
                                <QuestionCard
                                    key={question.id}
                                    question={question}
                                    targetFollowUpCount={generationStatus?.questionGenConfig?.followUpCount}
                                    selected={selectedIds.has(question.id)}
                                    onSelect={toggleSelectOne}
                                    onEdit={openEditForm}
                                    onUpdateStatus={handleUpdateStatus}
                                    onDelete={(q) => setDeleteQuestion(q)}
                                />
                            ))}
                            <Pagination
                                page={safePage}
                                pageSize={pageSize}
                                total={questions.length}
                                totalPages={totalPages}
                                onPageChange={setPage}
                                onPageSizeChange={(size) => {
                                    setPageSize(size);
                                    setPage(0);
                                }}
                            />
                        </>
                    )}
                </div>
            </Card>

            {formOpen && (
                <QuestionFormDrawer
                    form={form}
                    editing={editingQuestion !== null}
                    saving={saving}
                    error={formError}
                    categoryOptions={categoryOptions}
                    onChange={setForm}
                    onClose={() => setFormOpen(false)}
                    onSubmit={handleSaveQuestion}
                />
            )}

            <StartKnowledgeBaseInterviewModal
                open={startOpen}
                knowledgeBase={knowledgeBase}
                defaultDifficulty={DEFAULT_DIFFICULTY}
                starting={startingInterview}
                error={startError}
                onClose={() => {
                    if (!startingInterview) {
                        setStartOpen(false);
                        setStartError('');
                    }
                }}
                onStart={handleStartSubmit}
            />

            <GenerateKnowledgeBaseQuestionsModal
                open={generateOpen}
                knowledgeBaseName={knowledgeBase.name}
                defaultDifficulty={DEFAULT_DIFFICULTY}
                defaultCategoryLimit={DEFAULT_CATEGORY_LIMIT}
                initialConfig={retryConfig}
                submitting={submitting}
                error={generateError}
                onClose={() => {
                    if (!submitting) {
                        setGenerateOpen(false);
                        setGenerateError('');
                    }
                }}
                onSubmit={handleGenerate}
            />

            <DeleteConfirmDialog
                open={deleteQuestion !== null}
                item={deleteQuestion ? {id: deleteQuestion.id, title: deleteQuestion.question} : null}
                itemType="题目"
                loading={deleting}
                onConfirm={handleDeleteQuestion}
                onCancel={() => {
                    if (!deleting) setDeleteQuestion(null);
                }}
            />

            <DeleteConfirmDialog
                open={batchDeleteOpen}
                item={null}
                itemType="题目"
                loading={batchRunning}
                customMessage={
                    <span>
                        确定要删除已选的 <strong>{selectedIds.size}</strong> 道题目吗？删除后无法恢复。
                    </span>
                }
                onConfirm={handleBatchDelete}
                onCancel={() => {
                    if (!batchRunning) setBatchDeleteOpen(false);
                }}
            />
        </div>
    );
}

const PAGE_SIZE_OPTIONS = [10, 20, 50];

interface PaginationProps {
    page: number;
    pageSize: number;
    total: number;
    totalPages: number;
    onPageChange: (page: number) => void;
    onPageSizeChange: (size: number) => void;
}

function Pagination({
                        page,
                        pageSize,
                        total,
                        totalPages,
                        onPageChange,
                        onPageSizeChange,
                    }: PaginationProps) {
    if (total === 0) return null;
    const from = page * pageSize + 1;
    const to = Math.min((page + 1) * pageSize, total);

    return (
        <div className="flex flex-wrap items-center justify-between gap-3 pt-4 border-t border-(--border) text-xs">
            <div className="flex items-center gap-2 text-(--text-muted)">
                <span className="font-mono tabular-nums">
                    第 <strong className="text-(--text)">{from}-{to}</strong> / 共{' '}
                    <strong className="text-(--text)">{total}</strong> 道
                </span>
                <span className="text-(--border)">|</span>
                <span>每页</span>
                <select
                    value={pageSize}
                    onChange={(event) => onPageSizeChange(parseInt(event.target.value, 10))}
                    className="h-7 px-2 rounded-lg border border-(--border) bg-(--surface) text-xs text-(--text) focus:outline-none cursor-pointer"
                >
                    {PAGE_SIZE_OPTIONS.map((size) => (
                        <option key={size} value={size}>
                            {size}
                        </option>
                    ))}
                </select>
            </div>
            <div className="flex items-center gap-1">
                <PaginationButton disabled={page === 0} onClick={() => onPageChange(0)} title="第一页">
                    <ChevronsLeft className="w-3.5 h-3.5"/>
                </PaginationButton>
                <PaginationButton
                    disabled={page === 0}
                    onClick={() => onPageChange(page - 1)}
                    title="上一页"
                >
                    <ChevronLeft className="w-3.5 h-3.5"/>
                </PaginationButton>
                <span className="px-2.5 font-mono tabular-nums text-(--text)">
                    {page + 1} / {totalPages}
                </span>
                <PaginationButton
                    disabled={page >= totalPages - 1}
                    onClick={() => onPageChange(page + 1)}
                    title="下一页"
                >
                    <ChevronRight className="w-3.5 h-3.5"/>
                </PaginationButton>
                <PaginationButton
                    disabled={page >= totalPages - 1}
                    onClick={() => onPageChange(totalPages - 1)}
                    title="最后一页"
                >
                    <ChevronsRight className="w-3.5 h-3.5"/>
                </PaginationButton>
            </div>
        </div>
    );
}

function PaginationButton({
                              disabled,
                              onClick,
                              title,
                              children,
                          }: {
    disabled: boolean;
    onClick: () => void;
    title: string;
    children: React.ReactNode;
}) {
    return (
        <button
            type="button"
            disabled={disabled}
            onClick={onClick}
            title={title}
            aria-label={title}
            className="w-7 h-7 rounded-full border border-(--border) bg-(--surface) text-(--text-subtle) hover:text-(--text) hover:bg-(--surface-sunken) inline-flex items-center justify-center disabled:opacity-40 disabled:cursor-not-allowed transition-colors cursor-pointer"
        >
            {children}
        </button>
    );
}
