import React, {useCallback, useEffect, useMemo, useRef, useState} from 'react';
import {useNavigate} from 'react-router-dom';
import {
    AlertCircle,
    AlertTriangle,
    ArrowUpRight,
    BookOpen,
    Check,
    Database,
    Download,
    Edit3,
    FileText,
    FolderOpen,
    Layers,
    LayoutGrid,
    List,
    Loader2,
    MessageSquare,
    RefreshCw,
    Search,
    SearchX,
    Sparkles,
    Tag,
    Trash2,
    Upload,
    X,
} from 'lucide-react';
import DeleteConfirmDialog from '../components/DeleteConfirmDialog';
import {Badge, Button, Card, useToast} from '../components/ui';
import {
    knowledgeBaseApi,
    type KnowledgeBaseItem,
    type KnowledgeBaseStats,
    type SortOption,
} from '../api/knowledgebase';
import {
    computeKnowledgeBaseSummary,
    filterAndSortKnowledgeBases,
    formatBytes,
    formatCompactDate,
    getFileFormatInfo,
    isProcessingVectorStatus,
    type KnowledgeBaseViewMode,
    QUESTION_GEN_META,
    UNCATEGORIZED_VALUE,
    VECTOR_STATUS_META,
    type VectorStatusFilter,
} from './knowledgeBaseLibrary';

interface KnowledgeBaseManagePageProps {
    onUpload: () => void;
    onChat: () => void;
}

const STATUS_PILLS: { value: VectorStatusFilter; label: string }[] = [
    {value: 'ALL', label: '全部状态'},
    {value: 'COMPLETED', label: '已就绪'},
    {value: 'IN_PROGRESS', label: '向量化中'},
    {value: 'FAILED', label: '失败'},
];

const SORT_OPTIONS: { value: SortOption; label: string }[] = [
    {value: 'time', label: '最新上传'},
    {value: 'question', label: '提问最多'},
    {value: 'access', label: '访问最多'},
    {value: 'size', label: '体积最大'},
];

const FORMAT_TONE_CLASS: Record<string, string> = {
    danger: 'bg-(--danger-soft) text-(--danger) border-[color-mix(in_srgb,var(--danger)_25%,transparent)]',
    info: 'bg-(--info-soft) text-(--info) border-[color-mix(in_srgb,var(--info)_25%,transparent)]',
    success: 'bg-(--success-soft) text-(--success) border-[color-mix(in_srgb,var(--success)_25%,transparent)]',
    warning: 'bg-(--warning-soft) text-(--warning) border-[color-mix(in_srgb,var(--warning)_25%,transparent)]',
    neutral: 'bg-(--surface-sunken) text-(--text-subtle) border-(--border)',
};

function KnowledgeBaseSkeleton() {
    return (
        <div className="max-w-7xl mx-auto space-y-6 animate-pulse">
            <div className="flex flex-col sm:flex-row sm:items-end justify-between gap-4">
                <div className="space-y-2">
                    <div className="h-3.5 w-28 rounded-full bg-(--skeleton-bg)"/>
                    <div className="h-8 w-36 rounded-lg bg-(--skeleton-bg)"/>
                    <div className="h-4 w-80 rounded-md bg-(--skeleton-bg)"/>
                </div>
                <div className="flex gap-2">
                    <div className="h-9 w-28 rounded-full bg-(--skeleton-bg)"/>
                    <div className="h-9 w-32 rounded-full bg-(--skeleton-bg)"/>
                </div>
            </div>
            <div className="grid grid-cols-2 lg:grid-cols-4 gap-3.5">
                {[0, 1, 2, 3].map((i) => (
                    <div key={i} className="h-24 rounded-lg bg-(--surface) border border-(--border) p-4">
                        <div className="h-3 w-20 rounded bg-(--skeleton-bg) mb-3"/>
                        <div className="h-7 w-16 rounded bg-(--skeleton-bg)"/>
                    </div>
                ))}
            </div>
            <div className="h-24 rounded-lg bg-(--surface) border border-(--border)"/>
            <div className="grid grid-cols-1 md:grid-cols-2 xl:grid-cols-3 gap-4">
                {[0, 1, 2, 3, 4, 5].map((i) => (
                    <div key={i} className="h-56 rounded-lg bg-(--surface) border border-(--border)"/>
                ))}
            </div>
        </div>
    );
}

export default function KnowledgeBaseManagePage({onUpload, onChat}: KnowledgeBaseManagePageProps) {
    const navigate = useNavigate();
    const toast = useToast();

    // 远端数据
    const [stats, setStats] = useState<KnowledgeBaseStats | null>(null);
    const [knowledgeBases, setKnowledgeBases] = useState<KnowledgeBaseItem[]>([]);
    const [categories, setCategories] = useState<string[]>([]);
    const [loading, setLoading] = useState(true);
    const [refreshing, setRefreshing] = useState(false);
    const [loadError, setLoadError] = useState<string | null>(null);

    // 筛选与视图
    const [searchKeyword, setSearchKeyword] = useState('');
    const [selectedCategory, setSelectedCategory] = useState<string | null>(null);
    const [selectedVectorStatus, setSelectedVectorStatus] = useState<VectorStatusFilter>('ALL');
    const [sortBy, setSortBy] = useState<SortOption>('time');
    const [viewMode, setViewMode] = useState<KnowledgeBaseViewMode>('grid');

    // 交互状态
    const [deleteItem, setDeleteItem] = useState<KnowledgeBaseItem | null>(null);
    const [deleting, setDeleting] = useState(false);
    const [revectorizingId, setRevectorizingId] = useState<number | null>(null);
    const [downloadingId, setDownloadingId] = useState<number | null>(null);

    // 行内分类编辑状态
    const [editingCategoryId, setEditingCategoryId] = useState<number | null>(null);
    const [editingCategoryValue, setEditingCategoryValue] = useState('');
    const [savingCategory, setSavingCategory] = useState(false);
    const categoryInputRef = useRef<HTMLInputElement>(null);

    const fetchAll = useCallback(async (mode: 'initial' | 'refresh' | 'silent') => {
        if (mode === 'initial') setLoading(true);
        if (mode === 'refresh') setRefreshing(true);
        try {
            const [statsData, kbList, categoryList] = await Promise.all([
                knowledgeBaseApi.getStatistics(),
                knowledgeBaseApi.getAllKnowledgeBases('time'),
                knowledgeBaseApi.getAllCategories(),
            ]);
            setStats(statsData);
            setKnowledgeBases(kbList);
            setCategories(categoryList);
            setLoadError(null);
        } catch (err) {
            const msg = err instanceof Error ? err.message : '加载知识库数据失败，请稍后重试';
            console.error('加载知识库数据失败:', err);
            if (mode !== 'silent') {
                setLoadError(msg);
            }
        } finally {
            if (mode === 'initial') setLoading(false);
            if (mode === 'refresh') setRefreshing(false);
        }
    }, []);

    useEffect(() => {
        void fetchAll('initial');
    }, [fetchAll]);

    // 存在向量化排队/处理中文档时，每 5 秒自动静默同步
    useEffect(() => {
        const hasPending = knowledgeBases.some((kb) => isProcessingVectorStatus(kb.vectorStatus));
        if (!hasPending || loading) return;

        const timer = window.setInterval(() => {
            void fetchAll('silent');
        }, 5000);
        return () => window.clearInterval(timer);
    }, [knowledgeBases, loading, fetchAll]);

    const summary = useMemo(
        () => computeKnowledgeBaseSummary(knowledgeBases, stats, categories),
        [knowledgeBases, stats, categories]
    );

    const visibleItems = useMemo(
        () =>
            filterAndSortKnowledgeBases(knowledgeBases, {
                query: searchKeyword,
                category: selectedCategory,
                vectorStatus: selectedVectorStatus,
                sortBy,
            }),
        [knowledgeBases, searchKeyword, selectedCategory, selectedVectorStatus, sortBy]
    );

    const hasActiveFilters = Boolean(
        searchKeyword.trim() || selectedCategory !== null || selectedVectorStatus !== 'ALL'
    );

    const handleResetFilters = () => {
        setSearchKeyword('');
        setSelectedCategory(null);
        setSelectedVectorStatus('ALL');
    };

    const handleRevectorize = async (kb: KnowledgeBaseItem) => {
        try {
            setRevectorizingId(kb.id);
            await knowledgeBaseApi.revectorize(kb.id);
            toast.success(`已提交「${kb.name}」重新向量化任务`);
            await fetchAll('silent');
        } catch (err) {
            console.error('重新向量化失败:', err);
            toast.error('提交重新向量化失败，请稍后重试');
        } finally {
            setRevectorizingId(null);
        }
    };

    const handleDownload = async (kb: KnowledgeBaseItem) => {
        try {
            setDownloadingId(kb.id);
            const blob = await knowledgeBaseApi.downloadKnowledgeBase(kb.id);
            const url = window.URL.createObjectURL(blob);
            const link = document.createElement('a');
            link.href = url;
            link.download = kb.originalFilename || kb.name;
            document.body.appendChild(link);
            link.click();
            document.body.removeChild(link);
            window.URL.revokeObjectURL(url);
            toast.success(`开始下载「${kb.originalFilename || kb.name}」`);
        } catch (err) {
            console.error('下载失败:', err);
            toast.error('下载文档失败，请稍后重试');
        } finally {
            setDownloadingId(null);
        }
    };

    const handleDelete = async () => {
        if (!deleteItem) return;
        try {
            setDeleting(true);
            await knowledgeBaseApi.deleteKnowledgeBase(deleteItem.id);
            toast.success(`已删除「${deleteItem.name}」`);
            setDeleteItem(null);
            await fetchAll('silent');
        } catch (err) {
            console.error('删除失败:', err);
            toast.error('删除知识库失败，请稍后重试');
        } finally {
            setDeleting(false);
        }
    };

    const handleStartEditCategory = (kb: KnowledgeBaseItem) => {
        setEditingCategoryId(kb.id);
        setEditingCategoryValue(kb.category || '');
        window.setTimeout(() => {
            categoryInputRef.current?.focus();
            categoryInputRef.current?.select();
        }, 30);
    };

    const handleCancelEditCategory = () => {
        setEditingCategoryId(null);
        setEditingCategoryValue('');
    };

    const handleSaveCategory = async (id: number) => {
        try {
            setSavingCategory(true);
            const categoryToSave = editingCategoryValue.trim() || null;
            await knowledgeBaseApi.updateCategory(id, categoryToSave);
            setEditingCategoryId(null);
            setEditingCategoryValue('');
            toast.success(categoryToSave ? `分类已更新为「${categoryToSave}」` : '已清除分类标签');
            await fetchAll('silent');
        } catch (err) {
            console.error('更新分类失败:', err);
            toast.error('更新分类失败，请稍后重试');
        } finally {
            setSavingCategory(false);
        }
    };

    const handleCategoryKeyDown = (e: React.KeyboardEvent, id: number) => {
        if (e.key === 'Enter') {
            e.preventDefault();
            void handleSaveCategory(id);
        } else if (e.key === 'Escape') {
            handleCancelEditCategory();
        }
    };

    const getStatusPillCount = (status: VectorStatusFilter): number => {
        if (status === 'ALL') return summary.totalCount;
        if (status === 'COMPLETED') return summary.completedCount;
        if (status === 'IN_PROGRESS') return summary.processingCount;
        return summary.failedCount;
    };

    if (loading && knowledgeBases.length === 0) {
        return <KnowledgeBaseSkeleton/>;
    }

    if (loadError && knowledgeBases.length === 0) {
        return (
            <div className="max-w-7xl mx-auto">
                <Card className="py-14 text-center">
                    <div
                        className="w-12 h-12 mx-auto mb-4 rounded-2xl bg-(--danger-soft) text-(--danger) flex items-center justify-center">
                        <AlertTriangle className="w-6 h-6"/>
                    </div>
                    <h2 className="text-base font-semibold text-(--text)">加载知识库失败</h2>
                    <p className="text-sm text-(--text-muted) mt-1.5 mb-5">{loadError}</p>
                    <Button variant="primary" size="sm" onClick={() => void fetchAll('initial')}>
                        <RefreshCw className="w-4 h-4"/>
                        重新加载
                    </Button>
                </Card>
            </div>
        );
    }

    const subtitleText = summary.totalCount > 0
        ? `已沉淀 ${summary.totalCount} 份学习资料 · ${summary.totalChunks.toLocaleString()} 个向量切片就绪，支持 RAG 精准问答与专项出题`
        : '上传技术文档、面试笔记与八股文，自动构建向量检索索引与专属题库';

    return (
        <div className="max-w-7xl mx-auto space-y-6 pb-8">
            {/* 已有分类建议列表（用于行内分类编辑） */}
            <datalist id="kb-category-suggestions">
                {categories.map((cat) => (
                    <option key={cat} value={cat}/>
                ))}
            </datalist>

            {/* 顶部页头 */}
            <header className="flex flex-col md:flex-row md:items-end justify-between gap-4">
                <div className="space-y-1 min-w-0">
                    <div
                        className="inline-flex items-center gap-2 text-[11px] font-mono font-semibold uppercase tracking-[0.14em] text-(--text-muted)">
                        <Database className="w-3.5 h-3.5"/>
                        <span>Knowledge Base</span>
                    </div>
                    <h1 className="text-2xl sm:text-3xl font-bold tracking-tight text-(--text)">
                        知识库
                    </h1>
                    <p className="text-sm text-(--text-subtle) leading-relaxed">
                        {subtitleText}
                    </p>
                </div>

                <div className="flex flex-wrap items-center gap-2.5 shrink-0">
                    <button
                        type="button"
                        onClick={() => void fetchAll('refresh')}
                        disabled={refreshing}
                        aria-label="刷新知识库列表"
                        title="刷新知识库列表"
                        className="w-9 h-9 rounded-full border border-(--border) bg-(--surface) text-(--text-subtle) hover:text-(--text) hover:bg-(--surface-sunken) inline-flex items-center justify-center transition-colors disabled:opacity-50 cursor-pointer"
                    >
                        <RefreshCw className={`w-4 h-4 ${refreshing ? 'animate-spin' : ''}`}/>
                    </button>
                    <Button variant="secondary" onClick={onChat}>
                        <MessageSquare className="w-4 h-4"/>
                        问答助手
                    </Button>
                    <Button variant="primary" onClick={onUpload}>
                        <Upload className="w-4 h-4"/>
                        上传文档
                    </Button>
                </div>
            </header>

            {/* 异步向量化自动同步提示条 */}
            {summary.processingCount > 0 && (
                <div
                    role="status"
                    className="rounded-lg border border-[color-mix(in_srgb,var(--info)_30%,transparent)] bg-(--info-soft) px-4 py-3 flex flex-wrap items-center justify-between gap-3"
                >
                    <div className="flex items-center gap-2.5 text-xs sm:text-sm text-(--text)">
                        <Loader2 className="w-4 h-4 text-(--info) animate-spin shrink-0"/>
                        <span>
                            当前有 <strong className="font-mono tabular-nums">{summary.processingCount}</strong> 份文档正在切分与向量化入库，完成后将自动解锁 RAG 问答与出题。
                        </span>
                    </div>
                    <Badge variant="info">AUTO-SYNC · 5s</Badge>
                </div>
            )}

            {/* 向量化失败提醒条 */}
            {summary.failedCount > 0 && selectedVectorStatus !== 'FAILED' && (
                <div
                    className="rounded-lg border border-[color-mix(in_srgb,var(--danger)_30%,transparent)] bg-(--danger-soft) px-4 py-3 flex flex-wrap items-center justify-between gap-3">
                    <div className="flex items-center gap-2.5 text-xs sm:text-sm text-(--text)">
                        <AlertCircle className="w-4 h-4 text-(--danger) shrink-0"/>
                        <span>
                            有 <strong className="font-mono tabular-nums text-(--danger)">{summary.failedCount}</strong> 份文档向量化失败，可查看原因并一键重试向量化。
                        </span>
                    </div>
                    <Button
                        variant="secondary"
                        size="sm"
                        onClick={() => {
                            setSelectedVectorStatus('FAILED');
                            setSelectedCategory(null);
                        }}
                    >
                        仅看失败项
                    </Button>
                </div>
            )}

            {/* 4 格精简 KPI 概览 */}
            <section className="grid grid-cols-2 lg:grid-cols-4 gap-3.5">
                <Card className="p-4 sm:p-5">
                    <div className="flex items-center justify-between text-xs text-(--text-muted) mb-2">
                        <span>知识库文档</span>
                        <Database className="w-4 h-4 text-(--text-subtle)"/>
                    </div>
                    <div className="flex items-baseline gap-2">
                        <span className="font-mono text-2xl sm:text-3xl font-bold text-(--text) tabular-nums">
                            {summary.totalCount}
                        </span>
                        <span className="text-xs text-(--text-muted)">份</span>
                    </div>
                    <p className="text-xs text-(--text-muted) mt-1.5 tabular-nums">
                        已就绪 {summary.completedCount} 份 · 就绪率 {summary.readyRate}%
                    </p>
                </Card>

                <Card className="p-4 sm:p-5">
                    <div className="flex items-center justify-between text-xs text-(--text-muted) mb-2">
                        <span>向量切片总量</span>
                        <Layers className="w-4 h-4 text-(--info)"/>
                    </div>
                    <div className="flex items-baseline gap-2">
                        <span className="font-mono text-2xl sm:text-3xl font-bold text-(--text) tabular-nums">
                            {summary.totalChunks.toLocaleString()}
                        </span>
                        <span className="text-xs text-(--text-muted)">片</span>
                    </div>
                    <p className="text-xs text-(--text-muted) mt-1.5 tabular-nums">
                        累计文档体积 {formatBytes(summary.totalBytes)}
                    </p>
                </Card>

                <Card className="p-4 sm:p-5">
                    <div className="flex items-center justify-between text-xs text-(--text-muted) mb-2">
                        <span>RAG 问答调用</span>
                        <MessageSquare className="w-4 h-4 text-(--success)"/>
                    </div>
                    <div className="flex items-baseline gap-2">
                        <span className="font-mono text-2xl sm:text-3xl font-bold text-(--text) tabular-nums">
                            {summary.totalQuestionCount.toLocaleString()}
                        </span>
                        <span className="text-xs text-(--text-muted)">次</span>
                    </div>
                    <p className="text-xs text-(--text-muted) mt-1.5 tabular-nums">
                        累计检索访问 {summary.totalAccessCount.toLocaleString()} 次
                    </p>
                </Card>

                <Card className="p-4 sm:p-5">
                    <div className="flex items-center justify-between text-xs text-(--text-muted) mb-2">
                        <span>已建专项题库</span>
                        <BookOpen className="w-4 h-4 text-(--text-subtle)"/>
                    </div>
                    <div className="flex items-baseline gap-2">
                        <span className="font-mono text-2xl sm:text-3xl font-bold text-(--text) tabular-nums">
                            {summary.questionReadyCount}
                        </span>
                        <span className="text-xs text-(--text-muted)">份</span>
                    </div>
                    <p className="text-xs text-(--text-muted) mt-1.5">
                        {summary.questionReadyCount > 0
                            ? '可直接进入知识库专项面试'
                            : '就绪文档可一键 AI 生成题库'}
                    </p>
                </Card>
            </section>

            {/* 零文档引导画布 */}
            {knowledgeBases.length === 0 ? (
                <Card variant="ai-highlight" className="p-6 sm:p-10">
                    <div className="max-w-3xl mx-auto text-center space-y-6">
                        <div className="space-y-2">
                            <Badge variant="ai">
                                <Sparkles className="w-3.5 h-3.5"/>
                                个人面试知识中枢
                            </Badge>
                            <h2 className="text-xl sm:text-2xl font-bold text-(--text) tracking-tight">
                                上传你的第一份学习资料，开启 RAG 问答与专属出题
                            </h2>
                            <p className="text-sm text-(--text-subtle) max-w-xl mx-auto leading-relaxed">
                                支持批量导入 PDF、Markdown、Word 与 TXT 文档，自动切片向量化，沉淀属于你自己的可检索面试知识库。
                            </p>
                        </div>

                        <div className="grid grid-cols-1 sm:grid-cols-3 gap-3.5 text-left">
                            {[
                                {
                                    step: '01',
                                    title: '批量导入资料',
                                    desc: '上传八股文、架构设计笔记、项目复盘文档，并按方向打上分类标签。',
                                },
                                {
                                    step: '02',
                                    title: '自动向量化切片',
                                    desc: '后台异步解析正文并建立语义向量索引，实时同步处理状态。',
                                },
                                {
                                    step: '03',
                                    title: '问答与专项考核',
                                    desc: '基于原文精准问答溯源，或由 AI 抽取高频考点生成专属面试题库。',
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
                            <Button variant="ai" size="lg" onClick={onUpload}>
                                <Upload className="w-4 h-4"/>
                                上传第一份知识库
                            </Button>
                            <Button variant="secondary" size="lg" onClick={() => navigate('/knowledgebase-interview')}>
                                <BookOpen className="w-4 h-4"/>
                                了解知识库面试
                            </Button>
                        </div>
                    </div>
                </Card>
            ) : (
                /* 主工作区卡片：分类胶囊 + 筛选工具条 + 双视图内容 */
                <Card className="p-4 sm:p-5 space-y-4">
                    {/* 分类快捷胶囊栏 */}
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

                        {summary.categories.map((cat) => {
                            const active = selectedCategory === cat.value;
                            return (
                                <button
                                    key={cat.value}
                                    type="button"
                                    onClick={() => setSelectedCategory(active ? null : cat.value)}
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

                        {summary.uncategorizedCount > 0 && (
                            <button
                                type="button"
                                onClick={() =>
                                    setSelectedCategory(
                                        selectedCategory === UNCATEGORIZED_VALUE ? null : UNCATEGORIZED_VALUE
                                    )
                                }
                                className={`inline-flex items-center gap-1.5 px-3 py-1.5 rounded-full text-xs font-medium border transition-colors whitespace-nowrap shrink-0 cursor-pointer ${
                                    selectedCategory === UNCATEGORIZED_VALUE
                                        ? 'bg-(--primary) text-(--on-primary) border-(--primary)'
                                        : 'bg-(--surface) text-(--text-subtle) border-(--border) hover:text-(--text) hover:bg-(--surface-sunken)'
                                }`}
                            >
                                <span>未分类</span>
                                <span
                                    className={`font-mono text-[11px] tabular-nums ${
                                        selectedCategory === UNCATEGORIZED_VALUE ? 'opacity-80' : 'text-(--text-muted)'
                                    }`}
                                >
                                    {summary.uncategorizedCount}
                                </span>
                            </button>
                        )}
                    </div>

                    {/* 第二行：状态筛选 + 搜索 + 排序 + 视图切换 */}
                    <div
                        className="flex flex-wrap items-center justify-between gap-2.5 pt-3 border-t border-(--border)">
                        {/* 状态 Pills */}
                        <div className="flex items-center gap-1.5 overflow-x-auto pb-0.5 max-w-full">
                            {STATUS_PILLS.map((pill) => {
                                const active = selectedVectorStatus === pill.value;
                                const count = getStatusPillCount(pill.value);
                                return (
                                    <button
                                        key={pill.value}
                                        type="button"
                                        onClick={() => setSelectedVectorStatus(pill.value)}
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

                        {/* 搜索、排序与视图切换 */}
                        <div className="flex flex-wrap items-center gap-2 w-full sm:w-auto">
                            <div className="relative w-full sm:w-56">
                                <Search
                                    className="w-3.5 h-3.5 text-(--text-muted) absolute left-3 top-1/2 -translate-y-1/2 pointer-events-none"/>
                                <input
                                    type="text"
                                    value={searchKeyword}
                                    onChange={(e) => setSearchKeyword(e.target.value)}
                                    placeholder="搜索名称、文件名、分类..."
                                    aria-label="搜索知识库"
                                    className="w-full h-8 pl-8 pr-7 rounded-full text-xs bg-(--surface) border border-(--border) text-(--text) placeholder:text-(--text-muted) focus:outline-none focus:border-(--text) transition-colors"
                                />
                                {searchKeyword && (
                                    <button
                                        type="button"
                                        onClick={() => setSearchKeyword('')}
                                        aria-label="清空搜索"
                                        className="absolute right-2 top-1/2 -translate-y-1/2 p-0.5 rounded-full text-(--text-muted) hover:text-(--text) hover:bg-(--surface-sunken) cursor-pointer"
                                    >
                                        <X className="w-3 h-3"/>
                                    </button>
                                )}
                            </div>

                            <select
                                value={sortBy}
                                onChange={(e) => setSortBy(e.target.value as SortOption)}
                                aria-label="排序方式"
                                className="h-8 px-3 rounded-full text-xs font-medium bg-(--surface) border border-(--border) text-(--text-subtle) focus:outline-none focus:border-(--text) cursor-pointer shrink-0"
                            >
                                {SORT_OPTIONS.map((opt) => (
                                    <option key={opt.value} value={opt.value}>
                                        {opt.label}
                                    </option>
                                ))}
                            </select>

                            {/* 网格 / 表格切换 */}
                            <div
                                role="tablist"
                                aria-label="列表视图切换"
                                className="inline-flex items-center p-0.5 rounded-full bg-(--surface-sunken) border border-(--border) shrink-0"
                            >
                                <button
                                    type="button"
                                    role="tab"
                                    aria-selected={viewMode === 'grid'}
                                    aria-label="卡片视图"
                                    title="卡片视图"
                                    onClick={() => setViewMode('grid')}
                                    className={`p-1.5 rounded-full transition-colors cursor-pointer ${
                                        viewMode === 'grid'
                                            ? 'bg-(--surface) text-(--text) shadow-(--shadow-xs)'
                                            : 'text-(--text-muted) hover:text-(--text)'
                                    }`}
                                >
                                    <LayoutGrid className="w-3.5 h-3.5"/>
                                </button>
                                <button
                                    type="button"
                                    role="tab"
                                    aria-selected={viewMode === 'table'}
                                    aria-label="表格视图"
                                    title="表格视图"
                                    onClick={() => setViewMode('table')}
                                    className={`p-1.5 rounded-full transition-colors cursor-pointer ${
                                        viewMode === 'table'
                                            ? 'bg-(--surface) text-(--text) shadow-(--shadow-xs)'
                                            : 'text-(--text-muted) hover:text-(--text)'
                                    }`}
                                >
                                    <List className="w-3.5 h-3.5"/>
                                </button>
                            </div>

                            {hasActiveFilters && (
                                <Button variant="ghost" size="sm" onClick={handleResetFilters}>
                                    重置
                                </Button>
                            )}
                        </div>
                    </div>

                    {/* 筛选无结果空态 */}
                    {visibleItems.length === 0 ? (
                        <div className="py-14 text-center space-y-2">
                            <div
                                className="w-11 h-11 mx-auto rounded-2xl bg-(--surface-sunken) border border-(--border) flex items-center justify-center text-(--text-muted)">
                                <SearchX className="w-5 h-5"/>
                            </div>
                            <h3 className="text-sm font-semibold text-(--text)">没有匹配的知识库文档</h3>
                            <p className="text-xs text-(--text-muted)">
                                尝试修改搜索关键词、切换分类或重置向量化状态筛选。
                            </p>
                            {hasActiveFilters && (
                                <div className="pt-2">
                                    <Button variant="secondary" size="sm" onClick={handleResetFilters}>
                                        清空全部筛选
                                    </Button>
                                </div>
                            )}
                        </div>
                    ) : viewMode === 'grid' ? (
                        /* 网格卡片视图 */
                        <div className="grid grid-cols-1 md:grid-cols-2 xl:grid-cols-3 gap-4">
                            {visibleItems.map((kb) => {
                                const formatInfo = getFileFormatInfo(kb.originalFilename, kb.contentType);
                                const vectorMeta = VECTOR_STATUS_META[kb.vectorStatus] ?? VECTOR_STATUS_META.COMPLETED;
                                const questionMeta = QUESTION_GEN_META[kb.questionGenStatus] ?? QUESTION_GEN_META.NONE;
                                const isReady = kb.vectorStatus === 'COMPLETED';
                                const isEditing = editingCategoryId === kb.id;

                                return (
                                    <article
                                        key={kb.id}
                                        className="group rounded-lg border border-(--border) bg-(--surface) p-4 sm:p-5 flex flex-col justify-between gap-4 hover:border-(--border-color-strong) hover:shadow-(--shadow-sm) transition-all"
                                    >
                                        <div className="space-y-3">
                                            {/* 顶部：文件格式徽标 + 状态 */}
                                            <div className="flex items-start justify-between gap-2">
                                                <div className="flex items-start gap-3 min-w-0">
                                                    <span
                                                        className={`w-10 h-10 rounded-xl border font-mono text-[11px] font-bold flex items-center justify-center shrink-0 ${FORMAT_TONE_CLASS[formatInfo.tone]}`}
                                                    >
                                                        {formatInfo.ext}
                                                    </span>
                                                    <div className="min-w-0">
                                                        <h3
                                                            className="text-sm font-semibold text-(--text) truncate leading-snug"
                                                            title={kb.name}
                                                        >
                                                            {kb.name}
                                                        </h3>
                                                        <p
                                                            className="text-xs text-(--text-muted) truncate mt-0.5"
                                                            title={kb.originalFilename}
                                                        >
                                                            {kb.originalFilename}
                                                        </p>
                                                    </div>
                                                </div>

                                                <Badge variant={vectorMeta.badgeVariant} className="shrink-0">
                                                    {isProcessingVectorStatus(kb.vectorStatus) ? (
                                                        <Loader2 className="w-3 h-3 animate-spin"/>
                                                    ) : (
                                                        <span
                                                            className={`w-1.5 h-1.5 rounded-full ${vectorMeta.dotClass}`}/>
                                                    )}
                                                    {vectorMeta.label}
                                                </Badge>
                                            </div>

                                            {/* 向量化失败原因 */}
                                            {kb.vectorStatus === 'FAILED' && kb.vectorError && (
                                                <div
                                                    className="p-2.5 rounded-xl bg-(--danger-soft) border border-[color-mix(in_srgb,var(--danger)_25%,transparent)] text-xs text-(--danger) flex items-start gap-2">
                                                    <AlertCircle className="w-3.5 h-3.5 shrink-0 mt-0.5"/>
                                                    <span
                                                        className="line-clamp-2 leading-relaxed">{kb.vectorError}</span>
                                                </div>
                                            )}

                                            {/* 分类编辑 + 题库状态 */}
                                            <div
                                                className="flex flex-wrap items-center justify-between gap-2 min-h-7">
                                                {isEditing ? (
                                                    <div className="flex items-center gap-1.5 flex-1">
                                                        <input
                                                            ref={categoryInputRef}
                                                            type="text"
                                                            value={editingCategoryValue}
                                                            onChange={(e) => setEditingCategoryValue(e.target.value)}
                                                            onKeyDown={(e) => handleCategoryKeyDown(e, kb.id)}
                                                            placeholder="输入或选择分类"
                                                            list="kb-category-suggestions"
                                                            disabled={savingCategory}
                                                            className="h-7 px-2.5 text-xs rounded-lg border border-(--text) bg-(--surface) text-(--text) flex-1 min-w-0 focus:outline-none"
                                                        />
                                                        <button
                                                            type="button"
                                                            onClick={() => void handleSaveCategory(kb.id)}
                                                            disabled={savingCategory}
                                                            aria-label="保存分类"
                                                            className="p-1.5 rounded-lg bg-(--primary) text-(--on-primary) hover:opacity-90 disabled:opacity-50 cursor-pointer"
                                                        >
                                                            {savingCategory ? (
                                                                <Loader2 className="w-3 h-3 animate-spin"/>
                                                            ) : (
                                                                <Check className="w-3 h-3"/>
                                                            )}
                                                        </button>
                                                        <button
                                                            type="button"
                                                            onClick={handleCancelEditCategory}
                                                            disabled={savingCategory}
                                                            aria-label="取消编辑分类"
                                                            className="p-1.5 rounded-lg bg-(--surface-sunken) text-(--text-muted) hover:text-(--text) cursor-pointer"
                                                        >
                                                            <X className="w-3 h-3"/>
                                                        </button>
                                                    </div>
                                                ) : (
                                                    <>
                                                        <button
                                                            type="button"
                                                            onClick={() => handleStartEditCategory(kb)}
                                                            title="点击编辑分类"
                                                            className="inline-flex items-center gap-1 px-2.5 py-1 rounded-full text-xs bg-(--surface-sunken) text-(--text-subtle) border border-(--border) hover:border-(--border-color-strong) hover:text-(--text) transition-colors cursor-pointer"
                                                        >
                                                            <Tag className="w-3 h-3 text-(--text-muted)"/>
                                                            <span>{kb.category || '未分类'}</span>
                                                            <Edit3 className="w-3 h-3 opacity-60 ml-0.5"/>
                                                        </button>
                                                        <span
                                                            className={`text-[11px] font-medium ${questionMeta.toneClass}`}>
                                                            {questionMeta.label}
                                                        </span>
                                                    </>
                                                )}
                                            </div>

                                            {/* 3 项等宽微指标 */}
                                            <div
                                                className="grid grid-cols-3 gap-2 p-2.5 rounded-xl bg-(--surface-sunken) border border-(--border)">
                                                <div>
                                                    <div className="text-[10px] text-(--text-muted)">向量切片</div>
                                                    <div
                                                        className="font-mono text-xs font-semibold text-(--text) tabular-nums mt-0.5">
                                                        {kb.chunkCount > 0 ? `${kb.chunkCount} 片` : '--'}
                                                    </div>
                                                </div>
                                                <div>
                                                    <div className="text-[10px] text-(--text-muted)">文件体积</div>
                                                    <div
                                                        className="font-mono text-xs font-semibold text-(--text) tabular-nums mt-0.5">
                                                        {formatBytes(kb.fileSize)}
                                                    </div>
                                                </div>
                                                <div>
                                                    <div className="text-[10px] text-(--text-muted)">提问 / 访问</div>
                                                    <div
                                                        className="font-mono text-xs font-semibold text-(--text) tabular-nums mt-0.5">
                                                        {kb.questionCount} / {kb.accessCount}
                                                    </div>
                                                </div>
                                            </div>
                                        </div>

                                        {/* 底部操作区 */}
                                        <div className="pt-3 border-t border-(--border) space-y-2.5">
                                            <div
                                                className="flex items-center justify-between gap-2 text-[11px] text-(--text-muted) font-mono tabular-nums">
                                                <span>上传于 {formatCompactDate(kb.uploadedAt)}</span>
                                            </div>

                                            <div className="flex items-center justify-between gap-2">
                                                <div className="flex items-center gap-1.5 min-w-0">
                                                    {isReady ? (
                                                        <>
                                                            <Button
                                                                variant="secondary"
                                                                size="sm"
                                                                onClick={() => navigate(`/knowledgebase-interview/${kb.id}/questions`)}
                                                            >
                                                                <BookOpen className="w-3.5 h-3.5"/>
                                                                题库面试
                                                            </Button>
                                                            <button
                                                                type="button"
                                                                onClick={onChat}
                                                                className="inline-flex items-center gap-1 px-2.5 h-8 rounded-full text-xs font-medium text-(--text-subtle) hover:text-(--text) hover:bg-(--surface-sunken) transition-colors whitespace-nowrap cursor-pointer"
                                                            >
                                                                问答
                                                                <ArrowUpRight className="w-3 h-3"/>
                                                            </button>
                                                        </>
                                                    ) : kb.vectorStatus === 'FAILED' ? (
                                                        <Button
                                                            variant="primary"
                                                            size="sm"
                                                            loading={revectorizingId === kb.id}
                                                            onClick={() => void handleRevectorize(kb)}
                                                        >
                                                            {revectorizingId !== kb.id &&
                                                                <RefreshCw className="w-3.5 h-3.5"/>}
                                                            重试向量化
                                                        </Button>
                                                    ) : (
                                                        <span
                                                            className="text-xs text-(--text-muted) inline-flex items-center gap-1.5">
                                                            <Loader2 className="w-3.5 h-3.5 animate-spin"/>
                                                            正在建索引...
                                                        </span>
                                                    )}
                                                </div>

                                                <div className="flex items-center gap-0.5 shrink-0">
                                                    <button
                                                        type="button"
                                                        onClick={() => void handleDownload(kb)}
                                                        disabled={downloadingId === kb.id}
                                                        aria-label="下载原文件"
                                                        title="下载原文件"
                                                        className="p-2 rounded-full text-(--text-muted) hover:text-(--text) hover:bg-(--surface-sunken) transition-colors disabled:opacity-50 cursor-pointer"
                                                    >
                                                        {downloadingId === kb.id ? (
                                                            <Loader2 className="w-4 h-4 animate-spin"/>
                                                        ) : (
                                                            <Download className="w-4 h-4"/>
                                                        )}
                                                    </button>
                                                    {isReady && (
                                                        <button
                                                            type="button"
                                                            onClick={() => void handleRevectorize(kb)}
                                                            disabled={revectorizingId === kb.id}
                                                            aria-label="重新向量化"
                                                            title="重新向量化"
                                                            className="p-2 rounded-full text-(--text-muted) hover:text-(--text) hover:bg-(--surface-sunken) transition-colors disabled:opacity-50 cursor-pointer"
                                                        >
                                                            <RefreshCw
                                                                className={`w-4 h-4 ${revectorizingId === kb.id ? 'animate-spin' : ''}`}
                                                            />
                                                        </button>
                                                    )}
                                                    <button
                                                        type="button"
                                                        onClick={() => setDeleteItem(kb)}
                                                        aria-label="删除知识库"
                                                        title="删除知识库"
                                                        className="p-2 rounded-full text-(--text-muted) hover:text-(--danger) hover:bg-(--danger-soft) transition-colors cursor-pointer"
                                                    >
                                                        <Trash2 className="w-4 h-4"/>
                                                    </button>
                                                </div>
                                            </div>
                                        </div>
                                    </article>
                                );
                            })}
                        </div>
                    ) : (
                        /* 明细表格视图 */
                        <div className="overflow-x-auto -mx-4 sm:-mx-5 px-4 sm:px-5">
                            <table className="w-full min-w-190 text-left border-collapse">
                                <thead>
                                <tr className="border-b border-(--border) text-xs font-semibold text-(--text-muted) whitespace-nowrap">
                                    <th className="py-3 pr-4">文档名称</th>
                                    <th className="py-3 px-3">分类</th>
                                    <th className="py-3 px-3">切片 / 体积</th>
                                    <th className="py-3 px-3">状态</th>
                                    <th className="py-3 px-3">提问 / 访问</th>
                                    <th className="py-3 px-3">上传时间</th>
                                    <th className="py-3 pl-3 text-right">操作</th>
                                </tr>
                                </thead>
                                <tbody className="divide-y divide-(--border)">
                                {visibleItems.map((kb) => {
                                    const formatInfo = getFileFormatInfo(kb.originalFilename, kb.contentType);
                                    const vectorMeta = VECTOR_STATUS_META[kb.vectorStatus] ?? VECTOR_STATUS_META.COMPLETED;
                                    const questionMeta = QUESTION_GEN_META[kb.questionGenStatus] ?? QUESTION_GEN_META.NONE;
                                    const isReady = kb.vectorStatus === 'COMPLETED';
                                    const isEditing = editingCategoryId === kb.id;

                                    return (
                                        <tr
                                            key={kb.id}
                                            className="hover:bg-(--surface-sunken) transition-colors"
                                        >
                                            <td className="py-3.5 pr-4">
                                                <div className="flex items-center gap-3 min-w-0 max-w-xs">
                                                    <span
                                                        className={`w-8 h-8 rounded-lg border font-mono text-[10px] font-bold flex items-center justify-center shrink-0 ${FORMAT_TONE_CLASS[formatInfo.tone]}`}
                                                    >
                                                        {formatInfo.ext}
                                                    </span>
                                                    <div className="min-w-0">
                                                        <div className="text-sm font-semibold text-(--text) truncate">
                                                            {kb.name}
                                                        </div>
                                                        <div
                                                            className="text-xs text-(--text-muted) truncate flex items-center gap-1">
                                                            <FileText className="w-3 h-3 shrink-0"/>
                                                            <span className="truncate">{kb.originalFilename}</span>
                                                        </div>
                                                    </div>
                                                </div>
                                            </td>

                                            <td className="py-3.5 px-3 whitespace-nowrap">
                                                {isEditing ? (
                                                    <div className="flex items-center gap-1">
                                                        <input
                                                            ref={categoryInputRef}
                                                            type="text"
                                                            value={editingCategoryValue}
                                                            onChange={(e) => setEditingCategoryValue(e.target.value)}
                                                            onKeyDown={(e) => handleCategoryKeyDown(e, kb.id)}
                                                            placeholder="分类名"
                                                            list="kb-category-suggestions"
                                                            disabled={savingCategory}
                                                            className="w-24 h-7 px-2 text-xs rounded-lg border border-(--text) bg-(--surface) text-(--text) focus:outline-none"
                                                        />
                                                        <button
                                                            type="button"
                                                            onClick={() => void handleSaveCategory(kb.id)}
                                                            disabled={savingCategory}
                                                            aria-label="保存分类"
                                                            className="p-1 rounded-md bg-(--primary) text-(--on-primary) cursor-pointer"
                                                        >
                                                            <Check className="w-3 h-3"/>
                                                        </button>
                                                        <button
                                                            type="button"
                                                            onClick={handleCancelEditCategory}
                                                            aria-label="取消编辑分类"
                                                            className="p-1 rounded-md text-(--text-muted) hover:text-(--text) cursor-pointer"
                                                        >
                                                            <X className="w-3 h-3"/>
                                                        </button>
                                                    </div>
                                                ) : (
                                                    <button
                                                        type="button"
                                                        onClick={() => handleStartEditCategory(kb)}
                                                        title="点击编辑分类"
                                                        className="inline-flex items-center gap-1 px-2.5 py-0.5 rounded-full text-xs whitespace-nowrap bg-(--surface-sunken) text-(--text-subtle) border border-(--border) hover:border-(--border-color-strong) hover:text-(--text) transition-colors cursor-pointer"
                                                    >
                                                        <span>{kb.category || '未分类'}</span>
                                                        <Edit3 className="w-3 h-3 opacity-60"/>
                                                    </button>
                                                )}
                                            </td>

                                            <td className="py-3.5 px-3 font-mono text-xs tabular-nums whitespace-nowrap">
                                                <div className="text-(--text) font-medium">
                                                    {kb.chunkCount > 0 ? `${kb.chunkCount} 片` : '--'}
                                                </div>
                                                <div className="text-(--text-muted)">{formatBytes(kb.fileSize)}</div>
                                            </td>

                                            <td className="py-3.5 px-3 max-w-57.5">
                                                <div className="space-y-1">
                                                    <Badge variant={vectorMeta.badgeVariant}>
                                                        {isProcessingVectorStatus(kb.vectorStatus) ? (
                                                            <Loader2 className="w-3 h-3 animate-spin"/>
                                                        ) : (
                                                            <span
                                                                className={`w-1.5 h-1.5 rounded-full ${vectorMeta.dotClass}`}/>
                                                        )}
                                                        {vectorMeta.label}
                                                    </Badge>
                                                    <div
                                                        className={`text-[11px] line-clamp-2 ${
                                                            kb.vectorStatus === 'FAILED' && kb.vectorError
                                                                ? 'text-(--danger)'
                                                                : questionMeta.toneClass
                                                        }`}
                                                        title={kb.vectorError || questionMeta.label}
                                                    >
                                                        {kb.vectorStatus === 'FAILED' && kb.vectorError
                                                            ? kb.vectorError
                                                            : questionMeta.label}
                                                    </div>
                                                </div>
                                            </td>

                                            <td className="py-3.5 px-3 font-mono text-xs tabular-nums text-(--text-subtle) whitespace-nowrap">
                                                {kb.questionCount} / {kb.accessCount}
                                            </td>

                                            <td className="py-3.5 px-3 font-mono text-xs tabular-nums text-(--text-muted) whitespace-nowrap">
                                                {formatCompactDate(kb.uploadedAt)}
                                            </td>

                                            <td className="py-3.5 pl-3 text-right">
                                                <div className="inline-flex items-center justify-end gap-1">
                                                    {isReady && (
                                                        <Button
                                                            variant="secondary"
                                                            size="sm"
                                                            onClick={() => navigate(`/knowledgebase-interview/${kb.id}/questions`)}
                                                        >
                                                            题库
                                                        </Button>
                                                    )}
                                                    <button
                                                        type="button"
                                                        onClick={() => void handleDownload(kb)}
                                                        disabled={downloadingId === kb.id}
                                                        aria-label="下载"
                                                        title="下载原文件"
                                                        className="p-2 rounded-full text-(--text-muted) hover:text-(--text) hover:bg-(--surface) transition-colors cursor-pointer"
                                                    >
                                                        <Download className="w-4 h-4"/>
                                                    </button>
                                                    {(kb.vectorStatus === 'FAILED' || kb.vectorStatus === 'COMPLETED') && (
                                                        <button
                                                            type="button"
                                                            onClick={() => void handleRevectorize(kb)}
                                                            disabled={revectorizingId === kb.id}
                                                            aria-label="重新向量化"
                                                            title="重新向量化"
                                                            className="p-2 rounded-full text-(--text-muted) hover:text-(--text) hover:bg-(--surface) transition-colors cursor-pointer"
                                                        >
                                                            <RefreshCw
                                                                className={`w-4 h-4 ${revectorizingId === kb.id ? 'animate-spin' : ''}`}
                                                            />
                                                        </button>
                                                    )}
                                                    <button
                                                        type="button"
                                                        onClick={() => setDeleteItem(kb)}
                                                        aria-label="删除"
                                                        title="删除知识库"
                                                        className="p-2 rounded-full text-(--text-muted) hover:text-(--danger) hover:bg-(--danger-soft) transition-colors cursor-pointer"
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
                    )}
                </Card>
            )}

            {/* 删除确认对话框 */}
            <DeleteConfirmDialog
                open={deleteItem !== null}
                item={deleteItem}
                itemType="知识库"
                loading={deleting}
                onConfirm={handleDelete}
                onCancel={() => {
                    if (!deleting) setDeleteItem(null);
                }}
            />
        </div>
    );
}
