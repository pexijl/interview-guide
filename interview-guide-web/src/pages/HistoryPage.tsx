import {useCallback, useEffect, useMemo, useState} from 'react';
import {useNavigate} from 'react-router-dom';
import {AlertCircle, CheckCircle2, Clock, Download, FileText, RefreshCw, Search, Trash2, Upload,} from 'lucide-react';
import {historyApi, type ResumeListItem} from '../api/history';
import {getErrorMessage} from '../api/request';
import DeleteConfirmDialog from '../components/DeleteConfirmDialog';
import {Badge, Button, Card, Input, useToast} from '../components/ui';
import {ROUTES} from '../constants/routes';
import {formatDateOnly} from '../utils/date';
import {computeResumeStats} from '../utils/resumeStats';
import {getScoreProgressColor, getScoreTextColor} from '../utils/score';

interface HistoryListProps {
    onSelectResume: (id: number) => void;
}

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

export default function HistoryList({onSelectResume}: HistoryListProps) {
    const toast = useToast();
    const navigate = useNavigate();
    const [resumes, setResumes] = useState<ResumeListItem[]>([]);
    const [loading, setLoading] = useState(true);
    const [searchTerm, setSearchTerm] = useState('');
    const [downloadingId, setDownloadingId] = useState<number | null>(null);
    const [reanalyzingId, setReanalyzingId] = useState<number | null>(null);
    const [deletingId, setDeletingId] = useState<number | null>(null);
    const [deleteConfirm, setDeleteConfirm] = useState<{ id: number; filename: string } | null>(null);

    const stats = useMemo(() => computeResumeStats(resumes), [resumes]);
    const analyzedCount = useMemo(
        () => resumes.filter((r) => r.analyzeStatus === 'COMPLETED' || r.latestScore != null).length,
        [resumes]
    );

    const loadResumes = useCallback(
        async (isPolling = false) => {
            if (!isPolling) setLoading(true);
            try {
                const data = await historyApi.getResumes();
                setResumes((prev) => (isPolling && resumesEqual(prev, data) ? prev : data));
            } catch (err) {
                if (!isPolling) toast.error(getErrorMessage(err));
            } finally {
                if (!isPolling) setLoading(false);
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
        const id = window.setInterval(() => void loadResumes(true), 4000);
        return () => clearInterval(id);
    }, [hasAnalyzing, loadResumes]);

    const handleDownload = async (resume: ResumeListItem, e: React.MouseEvent) => {
        e.stopPropagation();
        if (downloadingId === resume.id) return;
        setDownloadingId(resume.id);
        try {
            const blob = await historyApi.downloadResume(resume.id);
            const url = window.URL.createObjectURL(blob);
            const link = document.createElement('a');
            link.href = url;
            link.download = resume.filename;
            document.body.appendChild(link);
            link.click();
            document.body.removeChild(link);
            window.URL.revokeObjectURL(url);
        } catch (err) {
            toast.error(getErrorMessage(err));
        } finally {
            setDownloadingId(null);
        }
    };

    const handleReanalyze = async (id: number, e: React.MouseEvent) => {
        e.stopPropagation();
        setReanalyzingId(id);
        try {
            await historyApi.reanalyze(id);
            toast.success('已重新提交 AI 分析');
            await loadResumes(true);
        } catch (err) {
            toast.error(getErrorMessage(err));
        } finally {
            setReanalyzingId(null);
        }
    };

    const handleDeleteConfirm = async () => {
        if (!deleteConfirm) return;
        setDeletingId(deleteConfirm.id);
        try {
            await historyApi.deleteResume(deleteConfirm.id);
            setDeleteConfirm(null);
            toast.success('简历已删除');
            await loadResumes();
        } catch (err) {
            toast.error(getErrorMessage(err));
        } finally {
            setDeletingId(null);
        }
    };

    const filteredResumes = useMemo(() => {
        const q = searchTerm.trim().toLowerCase();
        return q ? resumes.filter((r) => r.filename.toLowerCase().includes(q)) : resumes;
    }, [resumes, searchTerm]);

    return (
        <div className="space-y-6">
            <header className="flex flex-wrap items-end justify-between gap-4">
                <div>
                    <h1 className="text-2xl font-bold text-(--text)">简历管理</h1>
                    <p className="text-sm text-(--text-muted) mt-1">
                        上传简历获取多维度 AI 评估，直接发起针对性模拟面试
                    </p>
                </div>
                <Button onClick={() => navigate(ROUTES.resumeUpload)}>
                    <Upload className="w-4 h-4"/>
                    上传简历
                </Button>
            </header>

            {/* KPI 摘要条 */}
            <div className="grid grid-cols-1 sm:grid-cols-3 gap-3">
                {[
                    {label: '简历总数', value: stats.totalCount},
                    {label: '已完成分析', value: analyzedCount},
                    {label: '累计模拟面试', value: stats.totalInterviewCount},
                ].map((kpi) => (
                    <Card key={kpi.label} className="py-4 px-5">
                        <p className="text-xs text-(--text-muted)">{kpi.label}</p>
                        <p className="text-2xl font-bold tabular-nums text-(--text) mt-1">
                            {kpi.value.toLocaleString()}
                        </p>
                    </Card>
                ))}
            </div>

            {/* 列表容器 */}
            <Card padded={false} className="overflow-hidden">
                <div
                    className="px-5 py-3.5 border-b border-(--border) flex flex-wrap items-center justify-between gap-3">
                    <div className="relative w-full sm:w-72">
                        <Search
                            className="w-4 h-4 text-(--text-muted) absolute left-3.5 top-1/2 -translate-y-1/2 pointer-events-none"/>
                        <Input
                            value={searchTerm}
                            onChange={(e) => setSearchTerm(e.target.value)}
                            placeholder="搜索简历文件名..."
                            className="pl-9"
                        />
                    </div>
                    <span className="text-xs text-(--text-muted) tabular-nums">
                        共 {filteredResumes.length} 份
                    </span>
                </div>

                {loading ? (
                    <div className="p-6 space-y-3">
                        {[1, 2, 3].map((i) => (
                            <div key={i}
                                 className="h-12 rounded-md bg-(--skeleton-bg) animate-pulse"/>
                        ))}
                    </div>
                ) : filteredResumes.length === 0 ? (
                    <div className="py-16 px-6 text-center">
                        <p className="text-sm text-(--text-muted)">
                            {searchTerm ? '没有匹配的简历' : '还没有上传过简历，上传第一份开始 AI 评估吧'}
                        </p>
                        {!searchTerm && (
                            <Button className="mt-4" size="sm" onClick={() => navigate(ROUTES.resumeUpload)}>
                                <Upload className="w-4 h-4"/>
                                上传简历
                            </Button>
                        )}
                    </div>
                ) : (
                    <div className="overflow-x-auto">
                        <table className="w-full text-left border-collapse">
                            <thead>
                            <tr className="border-b border-(--border) bg-(--surface-sunken) text-xs font-medium text-(--text-muted)">
                                <th className="py-3 px-5">简历名称</th>
                                <th className="py-3 px-4">AI 评分</th>
                                <th className="py-3 px-4">状态</th>
                                <th className="py-3 px-4">面试次数</th>
                                <th className="py-3 px-4">上传日期</th>
                                <th className="py-3 px-5 text-right">操作</th>
                            </tr>
                            </thead>
                            <tbody className="divide-y divide-(--border)">
                            {filteredResumes.map((resume) => {
                                const analyzing = isAnalyzing(resume.analyzeStatus);
                                const failed = resume.analyzeStatus === 'FAILED';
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
                                                <span
                                                    className="text-sm font-medium text-(--text) truncate max-w-xs sm:max-w-sm">
                                                    {resume.filename}
                                                </span>
                                            </div>
                                        </td>
                                        <td className="py-3.5 px-4">
                                            {score != null ? (
                                                <div className="flex items-center gap-2.5 min-w-27.5">
                                                    <div
                                                        className="w-14 h-1.5 rounded-full bg-(--border) overflow-hidden">
                                                        <div
                                                            className={`h-full rounded-full ${getScoreProgressColor(score)}`}
                                                            style={{width: `${Math.min(100, Math.max(0, score))}%`}}
                                                        />
                                                    </div>
                                                    <span
                                                        className={`text-sm font-mono font-semibold tabular-nums ${getScoreTextColor(score)}`}>
                                                        {score}
                                                    </span>
                                                </div>
                                            ) : (
                                                <span className="text-xs text-(--text-muted)">—</span>
                                            )}
                                        </td>
                                        <td className="py-3.5 px-4">
                                            {failed ? (
                                                <Badge variant="danger">
                                                    <AlertCircle className="w-3 h-3"/>
                                                    分析失败
                                                </Badge>
                                            ) : analyzing ? (
                                                <Badge variant="ai">
                                                    <RefreshCw className="w-3 h-3 animate-spin"/>
                                                    分析中
                                                </Badge>
                                            ) : resume.analyzeStatus === 'COMPLETED' || score != null ? (
                                                <Badge variant="success">
                                                    <CheckCircle2 className="w-3 h-3"/>
                                                    已完成
                                                </Badge>
                                            ) : (
                                                <Badge variant="neutral">
                                                    <Clock className="w-3 h-3"/>
                                                    待分析
                                                </Badge>
                                            )}
                                        </td>
                                        <td className="py-3.5 px-4 text-sm tabular-nums text-(--text-subtle)">
                                            {resume.interviewCount > 0 ? `${resume.interviewCount} 次` : '未开始'}
                                        </td>
                                        <td className="py-3.5 px-4 text-xs font-mono text-(--text-muted) whitespace-nowrap">
                                            {formatDateOnly(resume.uploadedAt)}
                                        </td>
                                        <td className="py-3.5 px-5 text-right whitespace-nowrap">
                                            <div className="inline-flex items-center gap-1">
                                                <button
                                                    type="button"
                                                    disabled={downloadingId === resume.id}
                                                    onClick={(e) => void handleDownload(resume, e)}
                                                    title="下载原文件"
                                                    className="p-1.5 rounded-full text-(--text-muted) hover:text-(--text) hover:bg-(--surface-sunken) disabled:opacity-40 cursor-pointer"
                                                >
                                                    <Download className="w-4 h-4"/>
                                                </button>
                                                {failed && (
                                                    <button
                                                        type="button"
                                                        disabled={reanalyzingId === resume.id}
                                                        onClick={(e) => void handleReanalyze(resume.id, e)}
                                                        title="重新分析"
                                                        className="p-1.5 rounded-full text-(--text-muted) hover:text-(--text) hover:bg-(--surface-sunken) disabled:opacity-40 cursor-pointer"
                                                    >
                                                        <RefreshCw
                                                            className={`w-4 h-4 ${reanalyzingId === resume.id ? 'animate-spin' : ''}`}
                                                        />
                                                    </button>
                                                )}
                                                <button
                                                    type="button"
                                                    disabled={deletingId === resume.id}
                                                    onClick={(e) => {
                                                        e.stopPropagation();
                                                        setDeleteConfirm({id: resume.id, filename: resume.filename});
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
                )}
            </Card>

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
