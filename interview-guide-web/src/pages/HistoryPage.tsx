import {useCallback, useEffect, useMemo, useState} from 'react';
import {useNavigate} from 'react-router-dom';
import {
    AlertCircle,
    ArrowRight,
    CheckCircle2,
    Clock,
    Download,
    FileCheck2,
    FileDown,
    FileText,
    LayoutGrid,
    List,
    RefreshCw,
    Search,
    Sparkles,
    Trash2,
    Upload,
    X,
} from 'lucide-react';
import {historyApi, type ResumeListItem} from '../api/history';
import {getErrorMessage} from '../api/request';
import DeleteConfirmDialog from '../components/DeleteConfirmDialog';
import {Badge, Button, Card, Input, Select, useToast} from '../components/ui';
import {ROUTES} from '../constants/routes';
import {formatDateOnly} from '../utils/date';
import {getScoreColor, getScoreProgressColor, getScoreTextColor, getScoreTierLabel,} from '../utils/score';
import {
    computeDiagnosisSummary,
    type DiagnosisFilter,
    type DiagnosisSort,
    type DiagnosisViewMode,
    extractFileExtension,
    filterAndSortResumes,
    formatFileSize,
    getNormalizedDiagnosisState,
} from './resumeDiagnosis';

interface HistoryListProps {
    onSelectResume: (id: number) => void;
    onStartInterview?: (id: number) => void;
}

const FIVE_DIMENSIONS = [
    {label: '项目经验深度', weight: '40 分'},
    {label: '岗位技能匹配', weight: '20 分'},
    {label: '内容完整性', weight: '15 分'},
    {label: '结构清晰度', weight: '15 分'},
    {label: '表达专业性', weight: '10 分'},
] as const;

function isAnalyzing(status?: string): boolean {
    return status === 'PENDING' || status === 'PROCESSING';
}

function resumesEqual(a: ResumeListItem[], b: ResumeListItem[]): boolean {
    if (a.length !== b.length) return false;
    for (let i = 0; i < a.length; i++) {
        if (
            a[i].id !== b[i].id
            || a[i].analyzeStatus !== b[i].analyzeStatus
            || a[i].latestScore !== b[i].latestScore
            || a[i].interviewCount !== b[i].interviewCount
        ) {
            return false;
        }
    }
    return true;
}

function triggerBlobDownload(blob: Blob, filename: string) {
    const url = window.URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    link.download = filename;
    document.body.appendChild(link);
    link.click();
    document.body.removeChild(link);
    window.URL.revokeObjectURL(url);
}

export default function HistoryList({onSelectResume, onStartInterview}: HistoryListProps) {
    const toast = useToast();
    const navigate = useNavigate();

    const [resumes, setResumes] = useState<ResumeListItem[]>([]);
    const [loading, setLoading] = useState(true);
    const [refreshing, setRefreshing] = useState(false);

    const [searchTerm, setSearchTerm] = useState('');
    const [filter, setFilter] = useState<DiagnosisFilter>('all');
    const [sort, setSort] = useState<DiagnosisSort>('newest');
    const [viewMode, setViewMode] = useState<DiagnosisViewMode>('grid');

    const [downloadingId, setDownloadingId] = useState<number | null>(null);
    const [exportingPdfId, setExportingPdfId] = useState<number | null>(null);
    const [reanalyzingId, setReanalyzingId] = useState<number | null>(null);
    const [deletingId, setDeletingId] = useState<number | null>(null);
    const [deleteConfirm, setDeleteConfirm] = useState<{ id: number; filename: string } | null>(null);

    const summary = useMemo(() => computeDiagnosisSummary(resumes), [resumes]);

    const loadResumes = useCallback(
        async (options?: { isPolling?: boolean; isManual?: boolean }) => {
            const isPolling = Boolean(options?.isPolling);
            const isManual = Boolean(options?.isManual);

            if (isManual) setRefreshing(true);
            else if (!isPolling) setLoading(true);

            try {
                const data = await historyApi.getResumes();
                setResumes((prev) => (isPolling && resumesEqual(prev, data) ? prev : data));
            } catch (err) {
                if (!isPolling) toast.error(getErrorMessage(err));
            } finally {
                if (isManual) setRefreshing(false);
                else if (!isPolling) setLoading(false);
            }
        },
        [toast]
    );

    useEffect(() => {
        void loadResumes();
    }, [loadResumes]);

    const hasAnalyzing = resumes.some((r) => isAnalyzing(r.analyzeStatus));

    useEffect(() => {
        if (!hasAnalyzing) return;
        const id = window.setInterval(() => void loadResumes({isPolling: true}), 4000);
        return () => clearInterval(id);
    }, [hasAnalyzing, loadResumes]);

    const handleDownloadOriginal = async (resume: ResumeListItem, e: React.MouseEvent) => {
        e.stopPropagation();
        if (downloadingId === resume.id) return;
        setDownloadingId(resume.id);
        try {
            const blob = await historyApi.downloadResume(resume.id);
            triggerBlobDownload(blob, resume.filename);
        } catch (err) {
            toast.error(getErrorMessage(err));
        } finally {
            setDownloadingId(null);
        }
    };

    const handleExportReportPdf = async (resume: ResumeListItem, e: React.MouseEvent) => {
        e.stopPropagation();
        if (exportingPdfId === resume.id) return;
        setExportingPdfId(resume.id);
        try {
            const blob = await historyApi.exportAnalysisPdf(resume.id);
            triggerBlobDownload(blob, `简历诊断报告_${resume.filename}.pdf`);
        } catch (err) {
            toast.error(getErrorMessage(err));
        } finally {
            setExportingPdfId(null);
        }
    };

    const handleReanalyze = async (id: number, e: React.MouseEvent) => {
        e.stopPropagation();
        if (reanalyzingId === id) return;
        setReanalyzingId(id);
        try {
            await historyApi.reanalyze(id);
            toast.success('已重新提交 AI 简历诊断');
            await loadResumes({isPolling: true});
        } catch (err) {
            toast.error(getErrorMessage(err));
        } finally {
            setReanalyzingId(null);
        }
    };

    const handleStartInterviewClick = (id: number, e: React.MouseEvent) => {
        e.stopPropagation();
        if (onStartInterview) {
            onStartInterview(id);
        } else {
            navigate('/interview-hub');
        }
    };

    const handleDeleteConfirm = async () => {
        if (!deleteConfirm) return;
        setDeletingId(deleteConfirm.id);
        try {
            await historyApi.deleteResume(deleteConfirm.id);
            setDeleteConfirm(null);
            toast.success('简历及诊断记录已删除');
            await loadResumes();
        } catch (err) {
            toast.error(getErrorMessage(err));
        } finally {
            setDeletingId(null);
        }
    };

    const filteredResumes = useMemo(
        () => filterAndSortResumes(resumes, {searchTerm, filter, sort}),
        [resumes, searchTerm, filter, sort]
    );

    const filterTabs: Array<{ id: DiagnosisFilter; label: string; count: number }> = [
        {id: 'all', label: '全部', count: summary.totalCount},
        {id: 'completed', label: '已诊断', count: summary.completedCount},
        {
            id: 'analyzing',
            label: '诊断中',
            count: summary.analyzingCount + summary.pendingCount,
        },
        {id: 'failed', label: '诊断失败', count: summary.failedCount},
    ];

    const renderStatusBadge = (resume: ResumeListItem) => {
        const state = getNormalizedDiagnosisState(resume);
        if (state === 'FAILED') {
            return (
                <Badge variant="danger">
                    <AlertCircle className="w-3 h-3"/>
                    <span>诊断失败</span>
                </Badge>
            );
        }
        if (state === 'ANALYZING') {
            return (
                <Badge variant="ai">
                    <RefreshCw className="w-3 h-3 animate-spin"/>
                    <span>AI 诊断中</span>
                </Badge>
            );
        }
        if (state === 'COMPLETED') {
            return (
                <Badge variant="success">
                    <CheckCircle2 className="w-3 h-3"/>
                    <span>已诊断</span>
                </Badge>
            );
        }
        return (
            <Badge variant="neutral">
                <Clock className="w-3 h-3"/>
                <span>待诊断</span>
            </Badge>
        );
    };

    return (
        <div className="space-y-6 pb-4">
            {/* ==================== 1. 页面顶栏 ==================== */}
            <header className="flex flex-col gap-4 sm:flex-row sm:items-end sm:justify-between">
                <div className="space-y-1.5">
                    <div className="flex flex-wrap items-center gap-2.5">
                        <h1 className="text-2xl sm:text-[28px] font-bold tracking-tight text-(--text)">
                            简历诊断
                        </h1>
                        <Badge variant="ai">
                            <Sparkles className="w-3 h-3"/>
                            <span>AI 五维评估</span>
                        </Badge>
                    </div>
                    <p className="text-sm text-(--text-subtle) max-w-2xl leading-relaxed">
                        自动解析简历正文，围绕项目深度、技能匹配与表达结构输出量化评分及优先级改写建议，并支持一键进入针对性模拟面试。
                    </p>
                </div>

                <div className="flex items-center gap-2.5 shrink-0">
                    <button
                        type="button"
                        onClick={() => void loadResumes({isManual: true})}
                        disabled={loading || refreshing}
                        aria-label="刷新诊断列表"
                        title="刷新诊断列表"
                        className="w-10 h-10 rounded-full border border-(--border) bg-(--surface) text-(--text-subtle) hover:text-(--text) hover:bg-(--surface-sunken) inline-flex items-center justify-center transition-colors disabled:opacity-50 cursor-pointer"
                    >
                        <RefreshCw className={`w-4 h-4 ${refreshing ? 'animate-spin' : ''}`}/>
                    </button>

                    <Button variant="ai" onClick={() => navigate(ROUTES.resumeUpload)}>
                        <Upload className="w-4 h-4"/>
                        <span>上传并诊断简历</span>
                    </Button>
                </div>
            </header>

            {/* ==================== 2. 异步诊断实时状态条 ==================== */}
            {!loading && summary.analyzingCount > 0 && (
                <div
                    role="status"
                    className="rounded-2xl px-4 py-3 border border-(--border) flex flex-wrap items-center justify-between gap-3 text-xs sm:text-sm"
                    style={{background: 'var(--gradient-ai-subtle)'}}
                >
                    <div className="flex items-center gap-2.5">
                        <RefreshCw className="w-4 h-4 animate-spin text-(--text) shrink-0"/>
                        <span className="font-medium text-(--text)">
                            正在异步诊断 {summary.analyzingCount} 份简历
                        </span>
                        <span className="text-(--text-subtle)">
                            · 页面每 4 秒自动同步最新评分与报告
                        </span>
                    </div>
                    <span className="font-mono text-xs text-(--text-muted)">AUTO-SYNC</span>
                </div>
            )}

            {/* ==================== 3. 诊断全局指标 4 卡矩阵 ==================== */}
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
            ) : resumes.length > 0 ? (
                <section aria-label="简历诊断概览" className="grid grid-cols-2 xl:grid-cols-4 gap-4">
                    {/* 卡 1：诊断完成度 */}
                    <Card className="flex flex-col justify-between gap-2.5">
                        <span className="text-xs text-(--text-muted)">已诊断简历</span>
                        <div className="flex items-baseline gap-1.5">
                            <span className="text-2xl sm:text-3xl font-bold font-mono tabular-nums text-(--text)">
                                {summary.completedCount}
                            </span>
                            <span className="text-xs font-mono text-(--text-muted)">
                                / {summary.totalCount} 份
                            </span>
                        </div>
                        <p className="text-xs text-(--text-subtle) truncate">
                            {summary.analyzingCount > 0
                                ? `${summary.analyzingCount} 份诊断中`
                                : summary.failedCount > 0
                                    ? `${summary.failedCount} 份待重试`
                                    : '全部简历已完成评估'}
                        </p>
                    </Card>

                    {/* 卡 2：最高竞争力评分 */}
                    <Card className="flex flex-col justify-between gap-2.5">
                        <div className="flex items-center justify-between gap-2">
                            <span className="text-xs text-(--text-muted)">最高诊断评分</span>
                            {summary.bestScore !== null && (
                                <span
                                    className={`px-2 py-0.5 rounded-full text-[11px] font-semibold ${getScoreColor(
                                        summary.bestScore
                                    )}`}
                                >
                                    {getScoreTierLabel(summary.bestScore)}
                                </span>
                            )}
                        </div>
                        <div className="flex items-baseline gap-1.5">
                            <span
                                className={`text-2xl sm:text-3xl font-bold font-mono tabular-nums ${
                                    summary.bestScore !== null
                                        ? getScoreTextColor(summary.bestScore)
                                        : 'text-(--text)'
                                }`}
                            >
                                {summary.bestScore ?? '—'}
                            </span>
                            {summary.bestScore !== null && (
                                <span className="text-xs font-mono text-(--text-muted)">/ 100</span>
                            )}
                        </div>
                        <p className="text-xs text-(--text-subtle) truncate"
                           title={summary.bestResumeName ?? undefined}>
                            {summary.bestResumeName ? `来自 ${summary.bestResumeName}` : '等待诊断结果生成'}
                        </p>
                    </Card>

                    {/* 卡 3：平均诊断得分与分布 */}
                    <Card className="flex flex-col justify-between gap-2.5">
                        <span className="text-xs text-(--text-muted)">平均诊断得分</span>
                        <div className="flex items-baseline gap-1.5">
                            <span className="text-2xl sm:text-3xl font-bold font-mono tabular-nums text-(--text)">
                                {summary.averageScore ?? '—'}
                            </span>
                            {summary.averageScore !== null && (
                                <span className="text-xs font-mono text-(--text-muted)">分</span>
                            )}
                        </div>
                        <p className="text-xs text-(--text-subtle) truncate">
                            优秀 {summary.tierCounts.excellent} · 良好 {summary.tierCounts.good} · 待提升{' '}
                            {summary.tierCounts.needsWork}
                        </p>
                    </Card>

                    {/* 卡 4：关联模拟面试 */}
                    <Card className="flex flex-col justify-between gap-2.5">
                        <span className="text-xs text-(--text-muted)">关联模拟面试</span>
                        <div className="flex items-baseline gap-1.5">
                            <span className="text-2xl sm:text-3xl font-bold font-mono tabular-nums text-(--text)">
                                {summary.totalInterviewCount}
                            </span>
                            <span className="text-xs text-(--text-muted)">场</span>
                        </div>
                        <p className="text-xs text-(--text-subtle) truncate">
                            围绕简历项目经历定向追问
                        </p>
                    </Card>
                </section>
            ) : null}

            {/* ==================== 4. 空状态（零简历时的五维诊断引导画布） ==================== */}
            {!loading && resumes.length === 0 ? (
                <Card className="p-8 sm:p-12 relative overflow-hidden">
                    <div
                        aria-hidden="true"
                        className="pointer-events-none absolute -top-24 right-0 w-96 h-56 rounded-full opacity-15 blur-3xl"
                        style={{background: 'var(--gradient-ai)'}}
                    />

                    <div className="relative max-w-2xl mx-auto text-center space-y-6">
                        <div
                            className="w-12 h-12 rounded-2xl mx-auto flex items-center justify-center text-white shadow-sm"
                            style={{background: 'var(--gradient-ai)'}}
                        >
                            <FileCheck2 className="w-6 h-6"/>
                        </div>

                        <div className="space-y-2">
                            <h2 className="text-xl sm:text-2xl font-bold text-(--text)">
                                上传首份简历，开启 AI 五维深度诊断
                            </h2>
                            <p className="text-sm text-(--text-subtle) leading-relaxed">
                                支持 PDF、DOCX、DOC、TXT 格式（单批最多 10 份并发上传，基于内容哈希自动防重）。诊断完成后可导出结构化
                                PDF 报告，或直接绑定该简历进入 1v1 模拟面试。
                            </p>
                        </div>

                        <div className="flex flex-wrap items-center justify-center gap-2">
                            {FIVE_DIMENSIONS.map((dim) => (
                                <span
                                    key={dim.label}
                                    className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-full text-xs bg-(--surface-sunken) border border-(--border) text-(--text)"
                                >
                                    <span className="font-medium">{dim.label}</span>
                                    <span className="font-mono text-(--text-muted)">{dim.weight}</span>
                                </span>
                            ))}
                        </div>

                        <div className="pt-2">
                            <Button
                                variant="ai"
                                size="lg"
                                onClick={() => navigate(ROUTES.resumeUpload)}
                            >
                                <Upload className="w-4 h-4"/>
                                <span>上传第一份简历开始诊断</span>
                            </Button>
                        </div>
                    </div>
                </Card>
            ) : !loading ? (
                /* ==================== 5. 筛选 / 搜索 / 排序 / 视图工具栏 + 诊断结果区 ==================== */
                <div className="space-y-4">
                    {/* 工具栏 */}
                    <div className="flex flex-col lg:flex-row lg:items-center justify-between gap-3">
                        {/* 状态筛选胶囊 */}
                        <div
                            role="tablist"
                            aria-label="诊断状态筛选"
                            className="inline-flex flex-wrap items-center gap-1 p-1 rounded-full bg-(--surface) border border-(--border) self-start"
                        >
                            {filterTabs.map((tab) => {
                                if (tab.id === 'failed' && tab.count === 0 && filter !== 'failed') {
                                    return null;
                                }
                                const active = filter === tab.id;
                                return (
                                    <button
                                        key={tab.id}
                                        type="button"
                                        role="tab"
                                        aria-selected={active}
                                        onClick={() => setFilter(tab.id)}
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

                        {/* 搜索 + 排序 + 视图切换 */}
                        <div className="flex flex-wrap items-center gap-2.5 w-full lg:w-auto">
                            <div className="relative w-full sm:w-64">
                                <Search
                                    className="w-4 h-4 text-(--text-muted) absolute left-3.5 top-1/2 -translate-y-1/2 pointer-events-none"/>
                                <Input
                                    value={searchTerm}
                                    onChange={(e) => setSearchTerm(e.target.value)}
                                    placeholder="搜索简历文件名..."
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
                                    onChange={(e) => setSort(e.target.value as DiagnosisSort)}
                                >
                                    <option value="newest">最新上传优先</option>
                                    <option value="score_desc">诊断分从高到低</option>
                                    <option value="score_asc">诊断分从低到高</option>
                                    <option value="interviews_desc">模拟面试最多</option>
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
                                    title="诊断卡片视图"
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

                    {/* 筛选结果为空 */}
                    {filteredResumes.length === 0 ? (
                        <Card className="py-14 text-center space-y-3">
                            <p className="text-sm text-(--text-muted)">
                                没有找到符合当前筛选条件的简历
                            </p>
                            <div>
                                <Button
                                    variant="secondary"
                                    size="sm"
                                    onClick={() => {
                                        setSearchTerm('');
                                        setFilter('all');
                                    }}
                                >
                                    重置筛选条件
                                </Button>
                            </div>
                        </Card>
                    ) : viewMode === 'grid' ? (
                        /* ==================== 6A. 诊断卡片视图 ==================== */
                        <div className="grid grid-cols-1 md:grid-cols-2 xl:grid-cols-3 gap-4">
                            {filteredResumes.map((resume) => {
                                const state = getNormalizedDiagnosisState(resume);
                                const score = resume.latestScore;
                                const ext = extractFileExtension(resume.filename);

                                return (
                                    <div
                                        key={resume.id}
                                        onClick={() => onSelectResume(resume.id)}
                                        className="group ui-card ui-card--surface hover:border-(--border-color-strong) hover:shadow-(--shadow-md) transition-all flex flex-col justify-between gap-4 cursor-pointer"
                                    >
                                        {/* 卡片头部：格式图标 + 文件名 + 状态 */}
                                        <div className="flex items-start justify-between gap-3">
                                            <div className="flex items-start gap-3 min-w-0">
                                                <span
                                                    className="w-10 h-10 rounded-xl bg-(--surface-sunken) border border-(--border) text-[11px] font-mono font-bold text-(--text) inline-flex items-center justify-center shrink-0">
                                                    {ext}
                                                </span>
                                                <div className="min-w-0">
                                                    <h3
                                                        className="text-sm font-semibold text-(--text) truncate group-hover:underline underline-offset-2"
                                                        title={resume.filename}
                                                    >
                                                        {resume.filename}
                                                    </h3>
                                                    <p className="text-xs font-mono text-(--text-muted) mt-0.5">
                                                        {formatDateOnly(resume.uploadedAt)} · {formatFileSize(resume.fileSize)}
                                                    </p>
                                                </div>
                                            </div>
                                            <div className="shrink-0">{renderStatusBadge(resume)}</div>
                                        </div>

                                        {/* 卡片中部：诊断得分仪表或状态反馈 */}
                                        {state === 'COMPLETED' && typeof score === 'number' ? (
                                            <div
                                                className="rounded-2xl p-4 bg-(--surface-sunken)/65 border border-(--border) space-y-2.5">
                                                <div className="flex items-baseline justify-between gap-2">
                                                    <div className="flex items-baseline gap-1.5">
                                                        <span
                                                            className={`text-3xl font-bold font-mono tabular-nums leading-none ${getScoreTextColor(
                                                                score
                                                            )}`}
                                                        >
                                                            {score}
                                                        </span>
                                                        <span className="text-xs font-mono text-(--text-muted)">
                                                            / 100
                                                        </span>
                                                    </div>
                                                    <span
                                                        className={`px-2.5 py-0.5 rounded-full text-xs font-semibold ${getScoreColor(
                                                            score
                                                        )}`}
                                                    >
                                                        {getScoreTierLabel(score)}
                                                    </span>
                                                </div>

                                                <div className="h-1.5 rounded-full bg-(--border) overflow-hidden">
                                                    <div
                                                        className={`h-full rounded-full transition-all duration-500 ${getScoreProgressColor(
                                                            score
                                                        )}`}
                                                        style={{width: `${Math.min(100, Math.max(0, score))}%`}}
                                                    />
                                                </div>

                                                <div
                                                    className="flex items-center justify-between text-[11px] text-(--text-muted)">
                                                    <span>五维评分与改进建议已就绪</span>
                                                    <span className="font-mono">
                                                        面试 {resume.interviewCount} 次
                                                    </span>
                                                </div>
                                            </div>
                                        ) : state === 'ANALYZING' ? (
                                            <div
                                                className="rounded-2xl p-4 border border-(--border) space-y-2.5"
                                                style={{background: 'var(--gradient-ai-subtle)'}}
                                            >
                                                <div className="flex items-center justify-between text-xs">
                                                    <span className="font-semibold text-(--text)">
                                                        正在生成五维诊断报告...
                                                    </span>
                                                    <span className="font-mono text-(--text-muted)">AI</span>
                                                </div>
                                                <div className="h-1.5 rounded-full bg-(--border)/70 overflow-hidden">
                                                    <div
                                                        className="h-full w-2/3 rounded-full animate-pulse"
                                                        style={{background: 'var(--gradient-ai)'}}
                                                    />
                                                </div>
                                                <p className="text-[11px] text-(--text-subtle)">
                                                    正在评估项目经验、技能匹配度与逐条优化项
                                                </p>
                                            </div>
                                        ) : state === 'FAILED' ? (
                                            <div
                                                className="rounded-2xl p-4 bg-(--danger-soft) border border-(--danger)/25 space-y-1.5">
                                                <p className="text-xs font-semibold text-(--danger)">
                                                    AI 诊断未能完成
                                                </p>
                                                <p className="text-xs text-(--text-subtle) line-clamp-2">
                                                    {resume.analyzeError || '模型服务响应超时或文件解析异常，可点击重新诊断。'}
                                                </p>
                                            </div>
                                        ) : (
                                            <div
                                                className="rounded-2xl p-4 bg-(--surface-sunken)/50 border border-(--border) text-xs text-(--text-muted)">
                                                点击查看简历详情或触发 AI 诊断分析
                                            </div>
                                        )}

                                        {/* 卡片底部操作栏 */}
                                        <div
                                            className="pt-3 border-t border-(--border-color-subtle) flex items-center justify-between gap-2">
                                            <div className="flex items-center gap-1.5">
                                                <Button
                                                    size="sm"
                                                    variant="primary"
                                                    onClick={(e) => {
                                                        e.stopPropagation();
                                                        onSelectResume(resume.id);
                                                    }}
                                                >
                                                    <span>诊断报告</span>
                                                    <ArrowRight className="w-3.5 h-3.5"/>
                                                </Button>

                                                <Button
                                                    size="sm"
                                                    variant="secondary"
                                                    onClick={(e) => handleStartInterviewClick(resume.id, e)}
                                                    title="基于此简历发起模拟面试"
                                                >
                                                    <Sparkles className="w-3.5 h-3.5"/>
                                                    <span>模拟面试</span>
                                                </Button>
                                            </div>

                                            <div className="inline-flex items-center gap-0.5">
                                                {state === 'COMPLETED' && (
                                                    <button
                                                        type="button"
                                                        disabled={exportingPdfId === resume.id}
                                                        onClick={(e) => void handleExportReportPdf(resume, e)}
                                                        title="导出诊断报告 PDF"
                                                        aria-label="导出诊断报告 PDF"
                                                        className="p-1.5 rounded-full text-(--text-muted) hover:text-(--text) hover:bg-(--surface-sunken) disabled:opacity-40 transition-colors cursor-pointer"
                                                    >
                                                        <FileDown className="w-4 h-4"/>
                                                    </button>
                                                )}

                                                <button
                                                    type="button"
                                                    disabled={reanalyzingId === resume.id || state === 'ANALYZING'}
                                                    onClick={(e) => void handleReanalyze(resume.id, e)}
                                                    title="重新进行 AI 诊断"
                                                    aria-label="重新进行 AI 诊断"
                                                    className="p-1.5 rounded-full text-(--text-muted) hover:text-(--text) hover:bg-(--surface-sunken) disabled:opacity-40 transition-colors cursor-pointer"
                                                >
                                                    <RefreshCw
                                                        className={`w-4 h-4 ${
                                                            reanalyzingId === resume.id ? 'animate-spin' : ''
                                                        }`}
                                                    />
                                                </button>

                                                <button
                                                    type="button"
                                                    disabled={downloadingId === resume.id}
                                                    onClick={(e) => void handleDownloadOriginal(resume, e)}
                                                    title="下载简历原文件"
                                                    aria-label="下载简历原文件"
                                                    className="p-1.5 rounded-full text-(--text-muted) hover:text-(--text) hover:bg-(--surface-sunken) disabled:opacity-40 transition-colors cursor-pointer"
                                                >
                                                    <Download className="w-4 h-4"/>
                                                </button>

                                                <button
                                                    type="button"
                                                    disabled={deletingId === resume.id}
                                                    onClick={(e) => {
                                                        e.stopPropagation();
                                                        setDeleteConfirm({
                                                            id: resume.id,
                                                            filename: resume.filename,
                                                        });
                                                    }}
                                                    title="删除简历"
                                                    aria-label="删除简历"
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
                        /* ==================== 6B. 紧凑列表视图 ==================== */
                        <Card padded={false} className="overflow-hidden">
                            <div className="overflow-x-auto">
                                <table className="w-full text-left border-collapse">
                                    <thead>
                                    <tr className="border-b border-(--border) bg-(--surface-sunken) text-xs font-medium text-(--text-muted)">
                                        <th className="py-3 px-5">简历文件</th>
                                        <th className="py-3 px-4">诊断评分</th>
                                        <th className="py-3 px-4">诊断状态</th>
                                        <th className="py-3 px-4">模拟面试</th>
                                        <th className="py-3 px-4">上传时间</th>
                                        <th className="py-3 px-5 text-right">快捷操作</th>
                                    </tr>
                                    </thead>
                                    <tbody className="divide-y divide-(--border)">
                                    {filteredResumes.map((resume) => {
                                        const state = getNormalizedDiagnosisState(resume);
                                        const score = resume.latestScore;
                                        return (
                                            <tr
                                                key={resume.id}
                                                onClick={() => onSelectResume(resume.id)}
                                                className="hover:bg-(--state-hover-overlay) transition-colors cursor-pointer"
                                            >
                                                <td className="py-3.5 px-5">
                                                    <div className="flex items-center gap-2.5 min-w-0">
                                                        <FileText className="w-4 h-4 text-(--text-muted) shrink-0"/>
                                                        <div className="min-w-0">
                                                            <div
                                                                className="text-sm font-medium text-(--text) truncate max-w-xs sm:max-w-sm">
                                                                {resume.filename}
                                                            </div>
                                                            <div className="text-[11px] font-mono text-(--text-muted)">
                                                                {formatFileSize(resume.fileSize)}
                                                            </div>
                                                        </div>
                                                    </div>
                                                </td>
                                                <td className="py-3.5 px-4">
                                                    {typeof score === 'number' ? (
                                                        <div className="flex items-center gap-2.5 min-w-32">
                                                            <div
                                                                className="w-14 h-1.5 rounded-full bg-(--border) overflow-hidden">
                                                                <div
                                                                    className={`h-full rounded-full ${getScoreProgressColor(
                                                                        score
                                                                    )}`}
                                                                    style={{
                                                                        width: `${Math.min(
                                                                            100,
                                                                            Math.max(0, score)
                                                                        )}%`,
                                                                    }}
                                                                />
                                                            </div>
                                                            <span
                                                                className={`text-sm font-mono font-bold tabular-nums ${getScoreTextColor(
                                                                    score
                                                                )}`}
                                                            >
                                                                    {score}
                                                                </span>
                                                            <span className="text-[11px] text-(--text-muted)">
                                                                    {getScoreTierLabel(score)}
                                                                </span>
                                                        </div>
                                                    ) : (
                                                        <span className="text-xs text-(--text-muted)">—</span>
                                                    )}
                                                </td>
                                                <td className="py-3.5 px-4">{renderStatusBadge(resume)}</td>
                                                <td className="py-3.5 px-4 text-sm font-mono tabular-nums text-(--text-subtle)">
                                                    {resume.interviewCount > 0
                                                        ? `${resume.interviewCount} 次`
                                                        : '—'}
                                                </td>
                                                <td className="py-3.5 px-4 text-xs font-mono text-(--text-muted) whitespace-nowrap">
                                                    {formatDateOnly(resume.uploadedAt)}
                                                </td>
                                                <td className="py-3.5 px-5 text-right whitespace-nowrap">
                                                    <div className="inline-flex items-center gap-1">
                                                        <button
                                                            type="button"
                                                            onClick={(e) =>
                                                                handleStartInterviewClick(resume.id, e)
                                                            }
                                                            title="发起模拟面试"
                                                            className="px-2.5 py-1 rounded-full text-xs font-medium bg-(--surface-sunken) border border-(--border) text-(--text) hover:border-(--border-color-strong) cursor-pointer mr-1"
                                                        >
                                                            模拟面试
                                                        </button>
                                                        {state === 'COMPLETED' && (
                                                            <button
                                                                type="button"
                                                                disabled={exportingPdfId === resume.id}
                                                                onClick={(e) =>
                                                                    void handleExportReportPdf(resume, e)
                                                                }
                                                                title="导出诊断 PDF"
                                                                className="p-1.5 rounded-full text-(--text-muted) hover:text-(--text) hover:bg-(--surface-sunken) disabled:opacity-40 cursor-pointer"
                                                            >
                                                                <FileDown className="w-4 h-4"/>
                                                            </button>
                                                        )}
                                                        <button
                                                            type="button"
                                                            disabled={
                                                                reanalyzingId === resume.id
                                                                || state === 'ANALYZING'
                                                            }
                                                            onClick={(e) => void handleReanalyze(resume.id, e)}
                                                            title="重新诊断"
                                                            className="p-1.5 rounded-full text-(--text-muted) hover:text-(--text) hover:bg-(--surface-sunken) disabled:opacity-40 cursor-pointer"
                                                        >
                                                            <RefreshCw
                                                                className={`w-4 h-4 ${
                                                                    reanalyzingId === resume.id
                                                                        ? 'animate-spin'
                                                                        : ''
                                                                }`}
                                                            />
                                                        </button>
                                                        <button
                                                            type="button"
                                                            disabled={downloadingId === resume.id}
                                                            onClick={(e) =>
                                                                void handleDownloadOriginal(resume, e)
                                                            }
                                                            title="下载原文件"
                                                            className="p-1.5 rounded-full text-(--text-muted) hover:text-(--text) hover:bg-(--surface-sunken) disabled:opacity-40 cursor-pointer"
                                                        >
                                                            <Download className="w-4 h-4"/>
                                                        </button>
                                                        <button
                                                            type="button"
                                                            disabled={deletingId === resume.id}
                                                            onClick={(e) => {
                                                                e.stopPropagation();
                                                                setDeleteConfirm({
                                                                    id: resume.id,
                                                                    filename: resume.filename,
                                                                });
                                                            }}
                                                            title="删除简历"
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
                </div>
            ) : null}

            <DeleteConfirmDialog
                open={deleteConfirm !== null}
                item={deleteConfirm}
                itemType="简历"
                loading={deletingId !== null}
                onConfirm={() => void handleDeleteConfirm()}
                onCancel={() => setDeleteConfirm(null)}
            />
        </div>
    );
}
