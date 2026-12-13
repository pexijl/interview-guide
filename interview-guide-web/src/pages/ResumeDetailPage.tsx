import {useCallback, useEffect, useState} from 'react';
import {useLocation} from 'react-router-dom';
import {Check, ChevronLeft, Clock, Copy, Download, FileDown, FileText, Sparkles,} from 'lucide-react';
import {historyApi, type InterviewDetail, type ResumeDetail} from '../api/history';
import {getErrorMessage} from '../api/request';
import AnalysisPanel from '../components/AnalysisPanel';
import InterviewDetailPanel from '../components/InterviewDetailPanel';
import InterviewPanel from '../components/InterviewPanel';
import {Badge, Button, Card, SegmentedControl, useToast} from '../components/ui';
import {formatDateOnly} from '../utils/date';
import {extractFileExtension, formatFileSize} from './resumeDiagnosis';

interface ResumeDetailPageProps {
    resumeId: number;
    onBack: () => void;
    onStartInterview: (resumeId: number) => void;
}

type TabType = 'analysis' | 'rawText' | 'interview';
type DetailViewType = 'list' | 'interviewDetail';

function triggerBlobDownload(blob: Blob, filename: string) {
    const url = window.URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = filename;
    document.body.appendChild(a);
    a.click();
    document.body.removeChild(a);
    window.URL.revokeObjectURL(url);
}

export default function ResumeDetailPage({
                                             resumeId,
                                             onBack,
                                             onStartInterview,
                                         }: ResumeDetailPageProps) {
    const toast = useToast();
    const location = useLocation();
    const [resume, setResume] = useState<ResumeDetail | null>(null);
    const [loading, setLoading] = useState(true);
    const [activeTab, setActiveTab] = useState<TabType>('analysis');
    const [selectedAnalysisIndex, setSelectedAnalysisIndex] = useState(0);
    const [exporting, setExporting] = useState<string | null>(null);
    const [detailView, setDetailView] = useState<DetailViewType>('list');
    const [selectedInterview, setSelectedInterview] = useState<InterviewDetail | null>(null);
    const [loadingInterview, setLoadingInterview] = useState(false);
    const [reanalyzing, setReanalyzing] = useState(false);
    const [copiedText, setCopiedText] = useState(false);

    const loadResumeDetail = useCallback(
        async (silent = false) => {
            if (!silent) setLoading(true);
            try {
                const detail = await historyApi.getResumeDetail(resumeId);
                setResume(detail);
                setSelectedAnalysisIndex(0);
            } catch (err) {
                if (!silent) toast.error(getErrorMessage(err));
            } finally {
                if (!silent) setLoading(false);
            }
        },
        [resumeId, toast]
    );

    useEffect(() => {
        void loadResumeDetail();
    }, [loadResumeDetail]);

    useEffect(() => {
        const processing =
            resume
            && (resume.analyzeStatus === 'PENDING'
                || resume.analyzeStatus === 'PROCESSING'
                || (resume.analyzeStatus === undefined
                    && (!resume.analyses || resume.analyses.length === 0)));
        if (!processing || loading) return;

        let cancelled = false;
        const timer = window.setInterval(async () => {
            if (document.hidden) return;
            try {
                const statusInfo = await historyApi.getResumeAnalyzeStatus(resumeId);
                if (cancelled) return;
                if (
                    statusInfo.analyzeStatus === 'COMPLETED'
                    || statusInfo.analyzeStatus === 'FAILED'
                    || (statusInfo.analyzeStatus === undefined && statusInfo.hasAnalysis)
                ) {
                    await loadResumeDetail(true);
                }
            } catch {
                // 网络抖动忽略，下轮继续
            }
        }, 3000);
        return () => {
            cancelled = true;
            clearInterval(timer);
        };
    }, [resume, loading, resumeId, loadResumeDetail]);

    useEffect(() => {
        const viewInterview = (location.state as { viewInterview?: string } | null)?.viewInterview;
        if (!viewInterview || !resume) return;
        setActiveTab('interview');
        setLoadingInterview(true);
        historyApi
            .getInterviewDetail(viewInterview)
            .then((detail) => {
                setSelectedInterview(detail);
                setDetailView('interviewDetail');
            })
            .catch((err) => toast.error(getErrorMessage(err)))
            .finally(() => setLoadingInterview(false));
    }, [location.state, resume, toast]);

    const handleReanalyze = async () => {
        setReanalyzing(true);
        try {
            await historyApi.reanalyze(resumeId);
            toast.success('已重新提交 AI 简历诊断');
            await loadResumeDetail(true);
        } catch (err) {
            toast.error(getErrorMessage(err));
        } finally {
            setReanalyzing(false);
        }
    };

    const handleDownloadOriginal = async () => {
        if (!resume) return;
        setExporting('original');
        try {
            triggerBlobDownload(await historyApi.downloadResume(resumeId), resume.filename);
        } catch (err) {
            toast.error(getErrorMessage(err));
        } finally {
            setExporting(null);
        }
    };

    const handleExportAnalysisPdf = async () => {
        setExporting('analysis');
        try {
            triggerBlobDownload(
                await historyApi.exportAnalysisPdf(resumeId),
                `简历诊断报告_${resume?.filename || resumeId}.pdf`
            );
        } catch (err) {
            toast.error(getErrorMessage(err));
        } finally {
            setExporting(null);
        }
    };

    const handleExportInterviewPdf = async (sessionId: string) => {
        setExporting(sessionId);
        try {
            triggerBlobDownload(
                await historyApi.exportInterviewPdf(sessionId),
                `面试报告_${sessionId}.pdf`
            );
        } catch (err) {
            toast.error(getErrorMessage(err));
        } finally {
            setExporting(null);
        }
    };

    const handleViewInterview = async (sessionId: string) => {
        setLoadingInterview(true);
        try {
            setSelectedInterview(await historyApi.getInterviewDetail(sessionId));
            setDetailView('interviewDetail');
        } catch (err) {
            toast.error(getErrorMessage(err));
        } finally {
            setLoadingInterview(false);
        }
    };

    const handleDeleteInterview = async (sessionId: string) => {
        await loadResumeDetail(true);
        if (selectedInterview?.sessionId === sessionId) {
            setDetailView('list');
            setSelectedInterview(null);
        }
    };

    const handleCopyResumeText = async () => {
        if (!resume?.resumeText) return;
        try {
            await navigator.clipboard.writeText(resume.resumeText);
            setCopiedText(true);
            toast.success('简历解析正文已复制');
            window.setTimeout(() => setCopiedText(false), 2000);
        } catch {
            toast.error('复制失败，请手动选择复制');
        }
    };

    if (loading) {
        return (
            <div className="space-y-6">
                <div className="flex items-center justify-between gap-4">
                    <div className="h-10 w-64 rounded-xl bg-(--skeleton-bg) animate-pulse"/>
                    <div className="h-10 w-44 rounded-full bg-(--skeleton-bg) animate-pulse"/>
                </div>
                <div className="grid grid-cols-1 lg:grid-cols-12 gap-5">
                    <div className="lg:col-span-6 h-80 rounded-[20px] bg-(--skeleton-bg) animate-pulse"/>
                    <div className="lg:col-span-6 h-80 rounded-[20px] bg-(--skeleton-bg) animate-pulse"/>
                </div>
            </div>
        );
    }

    if (!resume) {
        return (
            <Card className="py-16 text-center space-y-4">
                <p className="text-sm text-(--danger)">加载简历诊断数据失败，请返回重试</p>
                <Button variant="secondary" onClick={onBack}>
                    返回简历诊断
                </Button>
            </Card>
        );
    }

    const analyses = resume.analyses ?? [];
    const activeAnalysis = analyses[selectedAnalysisIndex] ?? analyses[0];
    const interviewCount = resume.interviews?.length ?? 0;
    const ext = extractFileExtension(resume.filename);

    return (
        <div className="space-y-6 pb-4">
            {/* 顶部导航与操作栏 */}
            <header className="flex flex-col gap-4 md:flex-row md:items-center md:justify-between">
                <div className="flex items-start sm:items-center gap-3 min-w-0">
                    <button
                        type="button"
                        onClick={
                            detailView === 'interviewDetail'
                                ? () => {
                                    setDetailView('list');
                                    setSelectedInterview(null);
                                }
                                : onBack
                        }
                        aria-label="返回简历诊断"
                        title="返回简历诊断"
                        className="w-9 h-9 rounded-full border border-(--border) bg-(--surface) flex items-center justify-center text-(--text-subtle) hover:text-(--text) hover:bg-(--surface-sunken) transition-colors shrink-0 cursor-pointer"
                    >
                        <ChevronLeft className="w-4 h-4"/>
                    </button>

                    <div className="min-w-0 space-y-1">
                        <div className="flex flex-wrap items-center gap-2">
                            <span className="text-xs text-(--text-muted)">简历诊断</span>
                            <span className="text-xs text-(--text-disabled)">/</span>
                            <Badge variant="neutral">{ext}</Badge>
                            <h1 className="text-lg sm:text-xl font-bold text-(--text) truncate max-w-md">
                                {detailView === 'interviewDetail'
                                    ? `关联面试报告 #${selectedInterview?.sessionId?.slice(-6) || ''}`
                                    : resume.filename}
                            </h1>
                        </div>
                        <p className="text-xs text-(--text-muted) flex flex-wrap items-center gap-2 font-mono">
                            <span className="inline-flex items-center gap-1">
                                <Clock className="w-3.5 h-3.5"/>
                                {detailView === 'interviewDetail'
                                    ? `完成于 ${formatDateOnly(
                                        selectedInterview?.completedAt
                                        || selectedInterview?.createdAt
                                        || ''
                                    )}`
                                    : `上传于 ${formatDateOnly(resume.uploadedAt)}`}
                            </span>
                            {detailView !== 'interviewDetail' && (
                                <>
                                    <span>·</span>
                                    <span>{formatFileSize(resume.fileSize)}</span>
                                    <span>·</span>
                                    <span>关联面试 {interviewCount} 场</span>
                                </>
                            )}
                        </p>
                    </div>
                </div>

                <div className="flex flex-wrap items-center gap-2 shrink-0">
                    {detailView === 'interviewDetail' && selectedInterview ? (
                        <Button
                            variant="secondary"
                            loading={exporting === selectedInterview.sessionId}
                            onClick={() => void handleExportInterviewPdf(selectedInterview.sessionId)}
                        >
                            <Download className="w-4 h-4"/>
                            <span>导出面试 PDF</span>
                        </Button>
                    ) : (
                        <>
                            {activeAnalysis && (
                                <Button
                                    variant="secondary"
                                    size="sm"
                                    loading={exporting === 'analysis'}
                                    onClick={() => void handleExportAnalysisPdf()}
                                >
                                    <FileDown className="w-4 h-4"/>
                                    <span>导出诊断 PDF</span>
                                </Button>
                            )}
                            <Button
                                variant="secondary"
                                size="sm"
                                loading={exporting === 'original'}
                                onClick={() => void handleDownloadOriginal()}
                            >
                                <Download className="w-4 h-4"/>
                                <span>下载原文件</span>
                            </Button>
                            <Button
                                variant="ai"
                                size="sm"
                                onClick={() => onStartInterview(resumeId)}
                            >
                                <Sparkles className="w-4 h-4"/>
                                <span>基于此简历模拟面试</span>
                            </Button>
                        </>
                    )}
                </div>
            </header>

            {/* 页签切换 */}
            {detailView !== 'interviewDetail' && (
                <SegmentedControl<TabType>
                    value={activeTab}
                    options={[
                        {value: 'analysis', label: 'AI 诊断报告'},
                        {value: 'rawText', label: '解析正文预览'},
                        {
                            value: 'interview',
                            label: `关联模拟面试${interviewCount > 0 ? ` (${interviewCount})` : ''}`,
                        },
                    ]}
                    onChange={(tab) => {
                        setActiveTab(tab);
                        setDetailView('list');
                        setSelectedInterview(null);
                    }}
                />
            )}

            {/* 主体视图 */}
            {detailView === 'interviewDetail' && selectedInterview ? (
                <InterviewDetailPanel interview={selectedInterview}/>
            ) : activeTab === 'analysis' ? (
                <AnalysisPanel
                    analysis={activeAnalysis}
                    analyses={analyses}
                    selectedAnalysisIndex={selectedAnalysisIndex}
                    onSelectAnalysisIndex={setSelectedAnalysisIndex}
                    analyzeStatus={resume.analyzeStatus}
                    analyzeError={resume.analyzeError}
                    onExport={() => void handleExportAnalysisPdf()}
                    exporting={exporting === 'analysis'}
                    onReanalyze={() => void handleReanalyze()}
                    reanalyzing={reanalyzing}
                />
            ) : activeTab === 'rawText' ? (
                <Card className="space-y-4">
                    <div className="flex flex-wrap items-center justify-between gap-3 pb-3 border-b border-(--border)">
                        <div className="flex items-center gap-2">
                            <FileText className="w-4 h-4 text-(--text-muted)"/>
                            <div>
                                <h3 className="text-sm font-semibold text-(--text)">
                                    文档解析文本预览
                                </h3>
                                <p className="text-xs text-(--text-muted)">
                                    可用于核对 PDF / Word 排版是否被招聘系统（ATS）与 AI 正常识别提取
                                </p>
                            </div>
                        </div>

                        <div className="flex items-center gap-2.5">
                            <span className="text-xs font-mono text-(--text-muted)">
                                {(resume.resumeText?.length ?? 0).toLocaleString()} 字符
                            </span>
                            {resume.resumeText && (
                                <Button
                                    size="sm"
                                    variant="secondary"
                                    onClick={() => void handleCopyResumeText()}
                                >
                                    {copiedText ? (
                                        <Check className="w-3.5 h-3.5 text-(--success)"/>
                                    ) : (
                                        <Copy className="w-3.5 h-3.5"/>
                                    )}
                                    <span>{copiedText ? '已复制' : '复制全文'}</span>
                                </Button>
                            )}
                        </div>
                    </div>

                    {resume.resumeText ? (
                        <pre
                            className="max-h-135 overflow-y-auto scrollbar-thin rounded-2xl p-4 sm:p-5 bg-(--surface-sunken)/60 border border-(--border) text-xs sm:text-sm font-mono leading-relaxed text-(--text-subtle) whitespace-pre-wrap wrap-break-word">
                            {resume.resumeText}
                        </pre>
                    ) : (
                        <p className="py-12 text-center text-sm text-(--text-muted)">
                            暂无提取到的正文内容
                        </p>
                    )}
                </Card>
            ) : (
                <InterviewPanel
                    interviews={resume.interviews || []}
                    onStartInterview={() => onStartInterview(resumeId)}
                    onViewInterview={(sid) => void handleViewInterview(sid)}
                    onExportInterview={(sid) => void handleExportInterviewPdf(sid)}
                    onDeleteInterview={(sid) => void handleDeleteInterview(sid)}
                    exporting={exporting}
                    loadingInterview={loadingInterview}
                />
            )}
        </div>
    );
}
