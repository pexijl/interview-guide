import {useCallback, useEffect, useState} from 'react';
import {useLocation} from 'react-router-dom';
import {ChevronLeft, Clock, Download, Sparkles} from 'lucide-react';
import {historyApi, type InterviewDetail, type ResumeDetail} from '../api/history';
import {getErrorMessage} from '../api/request';
import AnalysisPanel from '../components/AnalysisPanel';
import InterviewDetailPanel from '../components/InterviewDetailPanel';
import InterviewPanel from '../components/InterviewPanel';
import {Button, Card, SegmentedControl, useToast} from '../components/ui';
import {formatDateOnly} from '../utils/date';

interface ResumeDetailPageProps {
    resumeId: number;
    onBack: () => void;
    onStartInterview: (resumeId: number) => void;
}

type TabType = 'analysis' | 'interview';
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
    const [exporting, setExporting] = useState<string | null>(null);
    const [detailView, setDetailView] = useState<DetailViewType>('list');
    const [selectedInterview, setSelectedInterview] = useState<InterviewDetail | null>(null);
    const [loadingInterview, setLoadingInterview] = useState(false);
    const [reanalyzing, setReanalyzing] = useState(false);

    const loadResumeDetail = useCallback(
        async (silent = false) => {
            if (!silent) setLoading(true);
            try {
                setResume(await historyApi.getResumeDetail(resumeId));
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
                || (resume.analyzeStatus === undefined && (!resume.analyses || resume.analyses.length === 0)));
        if (processing && !loading) {
            const timer = window.setInterval(() => void loadResumeDetail(true), 5000);
            return () => clearInterval(timer);
        }
    }, [resume, loading, loadResumeDetail]);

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
            toast.success('已提交重新分析');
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
                `简历分析报告_${resume?.filename || resumeId}.pdf`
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

    if (loading) {
        return (
            <div className="flex items-center justify-center h-80">
                <div
                    className="w-8 h-8 border-2 border-(--border) border-t-(--text) rounded-full animate-spin"/>
            </div>
        );
    }

    if (!resume) {
        return (
            <Card className="py-16 text-center space-y-4">
                <p className="text-sm text-(--danger)">加载简历失败，请返回重试</p>
                <Button variant="secondary" onClick={onBack}>
                    返回简历库
                </Button>
            </Card>
        );
    }

    const latestAnalysis = resume.analyses?.[0];
    const interviewCount = resume.interviews?.length ?? 0;

    return (
        <div className="space-y-6">
            <header className="flex flex-wrap items-center justify-between gap-4">
                <div className="flex items-center gap-3 min-w-0">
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
                        aria-label="返回"
                        className="w-9 h-9 rounded-full border border-(--border) bg-(--surface) flex items-center justify-center text-(--text-subtle) hover:text-(--text) hover:bg-(--surface-sunken) transition-colors shrink-0 cursor-pointer"
                    >
                        <ChevronLeft className="w-4 h-4"/>
                    </button>
                    <div className="min-w-0">
                        <h1 className="text-xl font-bold text-(--text) truncate">
                            {detailView === 'interviewDetail'
                                ? `面试详情 #${selectedInterview?.sessionId?.slice(-6) || ''}`
                                : resume.filename}
                        </h1>
                        <p className="text-xs text-(--text-muted) flex items-center gap-1.5 mt-0.5">
                            <Clock className="w-3.5 h-3.5"/>
                            {detailView === 'interviewDetail'
                                ? `完成于 ${formatDateOnly(selectedInterview?.completedAt || selectedInterview?.createdAt || '')}`
                                : `上传于 ${formatDateOnly(resume.uploadedAt)}`}
                        </p>
                    </div>
                </div>

                <div className="flex items-center gap-2">
                    {detailView === 'interviewDetail' && selectedInterview ? (
                        <Button
                            variant="secondary"
                            loading={exporting === selectedInterview.sessionId}
                            onClick={() => void handleExportInterviewPdf(selectedInterview.sessionId)}
                        >
                            <Download className="w-4 h-4"/>
                            导出 PDF
                        </Button>
                    ) : (
                        <>
                            <Button
                                variant="secondary"
                                loading={exporting === 'original'}
                                onClick={() => void handleDownloadOriginal()}
                            >
                                <Download className="w-4 h-4"/>
                                下载原文件
                            </Button>
                            <Button variant="ai" onClick={() => onStartInterview(resumeId)}>
                                <Sparkles className="w-4 h-4"/>
                                开始模拟面试
                            </Button>
                        </>
                    )}
                </div>
            </header>

            {detailView !== 'interviewDetail' && (
                <SegmentedControl<TabType>
                    value={activeTab}
                    options={[
                        {value: 'analysis', label: '简历分析'},
                        {
                            value: 'interview',
                            label: `面试记录${interviewCount > 0 ? ` (${interviewCount})` : ''}`,
                        },
                    ]}
                    onChange={(tab) => {
                        setActiveTab(tab);
                        setDetailView('list');
                        setSelectedInterview(null);
                    }}
                />
            )}

            {detailView === 'interviewDetail' && selectedInterview ? (
                <InterviewDetailPanel interview={selectedInterview}/>
            ) : activeTab === 'analysis' ? (
                <AnalysisPanel
                    analysis={latestAnalysis}
                    analyzeStatus={resume.analyzeStatus}
                    analyzeError={resume.analyzeError}
                    onExport={() => void handleExportAnalysisPdf()}
                    exporting={exporting === 'analysis'}
                    onReanalyze={() => void handleReanalyze()}
                    reanalyzing={reanalyzing}
                />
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
