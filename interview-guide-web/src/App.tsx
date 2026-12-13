import {
    BrowserRouter,
    Navigate,
    Route,
    Routes,
    useLocation,
    useNavigate,
    useOutletContext,
    useParams
} from 'react-router-dom';
import Layout from './components/Layout';
import {lazy, type ReactNode, Suspense, useEffect, useState} from 'react';
import {historyApi, type InterviewDetail} from './api/history';
import {interviewApi} from './api/interview';
import type {Difficulty} from './hooks/useInterviewConfig.ts';
import type {CategoryDTO} from './api/skill';
import {ChevronLeft, Download, RefreshCw} from 'lucide-react';
import {ROUTE_PATTERNS, ROUTES} from './constants/routes';
import {AuthProvider} from './context/AuthContext'; // <-- 新增
import {ProtectedRoute} from './components/auth/ProtectedRoute'; // <-- 新增
import ErrorBoundary from './components/ErrorBoundary';
import PageLoading from './components/PageLoading';
import HistoryList from "./pages/HistoryPage.tsx";
import {Button, Card, Modal, ToastProvider, useToast} from "./components/ui";

// Lazy load components
const LandingPage = lazy(() => import('./pages/LandingPage'));
const HomePage = lazy(() => import('./pages/HomePage'));
const LoginPage = lazy(() => import('./pages/LoginPage'));
const UploadPage = lazy(() => import('./pages/UploadPage'));
const ResumeDetailPage = lazy(() => import('./pages/ResumeDetailPage'));
const Interview = lazy(() => import('./pages/InterviewPage'));
const InterviewHistoryPage = lazy(() => import('./pages/InterviewHistoryPage'));
const KnowledgeBaseQueryPage = lazy(() => import('./pages/KnowledgeBaseQueryPage'));
const KnowledgeBaseUploadPage = lazy(() => import('./pages/KnowledgeBaseUploadPage'));
const KnowledgeBaseManagePage = lazy(() => import('./pages/KnowledgeBaseManagePage'));
const KnowledgeBaseInterviewPage = lazy(() => import('./pages/KnowledgeBaseInterviewLandingPage'));
const KnowledgeBaseInterviewQuestionsPage = lazy(() => import('./pages/KnowledgeBaseInterviewQuestionsPage'));
const KnowledgeBaseInterviewSessionPage = lazy(() => import('./pages/KnowledgeBaseInterviewSessionPage'));
const VoiceInterviewPage = lazy(() => import('./pages/VoiceInterviewPage'));
const VoiceInterviewEvaluationPage = lazy(() => import('./pages/VoiceInterviewEvaluationPage'));
const InterviewSchedulePage = lazy(() => import('./pages/InterviewSchedulePage'));
const InterviewHubPage = lazy(() => import('./pages/InterviewHubPage'));
const SettingsPage = lazy(() => import('./pages/SettingsPage'));
const InterviewDetailPanel = lazy(() => import('./components/InterviewDetailPanel'));

// Loading component（统一复用 PageLoading，保留别名以兼容既有引用）
const Loading = () => <PageLoading/>;

// 路由外壳：全局错误边界 + 兜底 Suspense
function RouteShell({children}: { children: ReactNode }) {
    return (
        <ErrorBoundary>
            <Suspense fallback={<Loading/>}>{children}</Suspense>
        </ErrorBoundary>
    );
}

// 上传页面包装器
function UploadPageWrapper() {
    const navigate = useNavigate();

    return <UploadPage onBack={() => navigate(ROUTES.resumeHistory)}/>;
}

// 简历诊断列表包装器
function HistoryListWrapper() {
    const navigate = useNavigate();
    const {openInterviewModalWithResume} = useOutletContext<{
        openInterviewModalWithResume: (resumeId: number) => void
    }>();

    const handleSelectResume = (id: number) => {
        navigate(`/history/${id}`);
    };

    return (
        <HistoryList
            onSelectResume={handleSelectResume}
            onStartInterview={openInterviewModalWithResume}
        />
    );
}

// 简历详情包装器
function ResumeDetailWrapper() {
    const {resumeId} = useParams<{ resumeId: string }>();
    const navigate = useNavigate();
    const {openInterviewModalWithResume} = useOutletContext<{
        openInterviewModalWithResume: (resumeId: number) => void
    }>();

    if (!resumeId) {
        return <Navigate to="/history" replace/>;
    }

    const handleBack = () => {
        navigate('/history');
    };

    const handleStartInterview = (id: number) => {
        openInterviewModalWithResume(id);
    };

    return (
        <ResumeDetailPage
            resumeId={parseInt(resumeId, 10)}
            onBack={handleBack}
            onStartInterview={handleStartInterview}
        />
    );
}

interface InterviewEntryState {
    resumeId?: number;
    resumeText?: string;
    sessionIdToResume?: string;
    interviewConfig?: {
        skillId?: string;
        difficulty?: Difficulty;
        questionCount?: number;
        aiProvider?: string;
        customCategories?: CategoryDTO[];
        jdText?: string;
    };
}

// 模拟面试包装器
function InterviewWrapper() {
    const {resumeId, requestId, activeSessionId} = useParams<{
        resumeId: string;
        requestId: string;
        activeSessionId: string;
    }>();
    const navigate = useNavigate();
    const location = useLocation();
    const entryState = (location.state as InterviewEntryState | undefined) ?? {};
    const [resumeText, setResumeText] = useState<string>('');
    const [loading, setLoading] = useState(true);
    const effectiveResumeId = resumeId ? parseInt(resumeId, 10) : entryState.resumeId;

    useEffect(() => {
        // 优先从location state获取resumeText
        const stateText = entryState.resumeText;
        if (stateText) {
            setResumeText(stateText);
            setLoading(false);
        } else if (effectiveResumeId) {
            // 如果没有，从API获取简历详情
            historyApi.getResumeDetail(effectiveResumeId)
                .then(resume => {
                    setResumeText(resume.resumeText);
                    setLoading(false);
                })
                .catch(err => {
                    console.error('获取简历文本失败', err);
                    setLoading(false);
                });
        } else {
            setLoading(false);
        }
    }, [effectiveResumeId, entryState.resumeText]);

    const handleBack = () => {
        if (effectiveResumeId) {
            navigate(`/history/${effectiveResumeId}`, {replace: false});
            return;
        }
        navigate('/history', {replace: false});
    };

    const handleInterviewComplete = () => {
        // 面试完成后跳转到面试记录页
        navigate('/interviews');
    };

    const handleSessionCreated = (sessionId: string) => {
        navigate(ROUTES.interviewSession(sessionId), {replace: true, state: entryState});
    };

    if (!requestId && !activeSessionId && !entryState.sessionIdToResume) {
        return (
            <Navigate
                to={ROUTES.interviewCreate(crypto.randomUUID())}
                replace
                state={{...entryState, resumeId: effectiveResumeId}}
            />
        );
    }

    if (loading) {
        return (
            <div className="flex items-center justify-center min-h-screen">
                <div className="text-center">
                    <div
                        className="w-10 h-10 border-3 border-slate-200 border-t-primary-500 rounded-full mx-auto mb-4 animate-spin"/>
                    <p className="text-slate-500">加载中...</p>
                </div>
            </div>
        );
    }

    return (
        <Interview
            resumeText={resumeText}
            resumeId={effectiveResumeId}
            sessionIdToResume={activeSessionId ?? entryState.sessionIdToResume}
            requestId={requestId}
            initialConfig={entryState.interviewConfig}
            onBack={handleBack}
            onSessionCreated={handleSessionCreated}
            onInterviewComplete={handleInterviewComplete}
        />
    );
}

function App() {
    return (
        <BrowserRouter>
            <ToastProvider>
                <AuthProvider>
                    {/* 外层 Suspense 仅服务 Layout 之外的路由（如 / 与 /login）；
                        Layout 内的子路由由 Layout 自身的 Suspense 接管，切换页面不会卸载侧边栏 */}
                    <RouteShell>
                        <Routes>
                            {/* 公开路由：产品落地页与登录 / 注册 */}
                            <Route path={ROUTES.landing} element={<LandingPage/>}/>
                            <Route path={ROUTES.login} element={<LoginPage/>}/>

                            {/* 受保护的业务路由 */}
                            <Route
                                element={
                                    <ProtectedRoute>
                                        <Layout/>
                                    </ProtectedRoute>
                                }
                            >
                                {/* 用户工作台首页 */}
                                <Route path="home" element={<HomePage/>}/>

                                {/* 上传页面 */}
                                <Route path="upload" element={<UploadPageWrapper/>}/>

                                {/* 简历诊断列表 */}
                                <Route path="history" element={<HistoryListWrapper/>}/>

                                {/* 简历诊断详情 */}
                                <Route path="history/:resumeId" element={<ResumeDetailWrapper/>}/>

                                {/* 面试中心 */}
                                <Route path="interview-hub" element={<InterviewHubPage/>}/>

                                {/* 面试记录列表 */}
                                <Route path="interviews" element={<InterviewHistoryWrapper/>}/>

                                {/* 面试详情报告 */}
                                <Route path="interviews/:sessionId" element={<InterviewDetailPageWrapper/>}/>

                                {/* 模拟面试（通用入口） */}
                                <Route path={ROUTES.interview.slice(1)} element={<InterviewWrapper/>}/>

                                {/* 创建中的文本面试，请求 ID 用于刷新幂等 */}
                                <Route path={ROUTE_PATTERNS.interviewCreate} element={<InterviewWrapper/>}/>

                                {/* 进行中的文本面试，刷新时按会话 ID 恢复 */}
                                <Route path={ROUTE_PATTERNS.interviewSession} element={<InterviewWrapper/>}/>

                                {/* 模拟面试 */}
                                <Route path="interview/:resumeId" element={<InterviewWrapper/>}/>

                                {/* 语音面试 */}
                                <Route path="voice-interview" element={<VoiceInterviewPageWrapper/>}/>

                                {/* 语音面试评估报告 */}
                                <Route path="voice-interview/:sessionId/evaluation"
                                       element={<VoiceInterviewEvaluationPage/>}/>

                                {/* 知识库 */}
                                <Route path="knowledgebase" element={<KnowledgeBaseManagePageWrapper/>}/>

                                {/* 专项面试 */}
                                <Route path="knowledgebase-interview" element={<KnowledgeBaseInterviewPage/>}/>
                                <Route path="knowledgebase-interview/:knowledgeBaseId/questions"
                                       element={<KnowledgeBaseInterviewQuestionsPage/>}/>
                                <Route path="knowledgebase-interview/:knowledgeBaseId/interviews"
                                       element={<KnowledgeBaseInterviewHistoryWrapper/>}/>
                                <Route path="knowledgebase-interview/:knowledgeBaseId/interviews/:sessionId"
                                       element={<InterviewDetailPageWrapper/>}/>
                                <Route path="knowledgebase-interview/:sessionId"
                                       element={<KnowledgeBaseInterviewSessionPage/>}/>

                                {/* 知识库上传 */}
                                <Route path="knowledgebase/upload" element={<KnowledgeBaseUploadPageWrapper/>}/>

                                {/* 面试日程管理 */}
                                <Route path="interview-schedule" element={<InterviewSchedulePage/>}/>

                                {/* 设置 */}
                                <Route path="settings" element={<SettingsPage/>}/>

                                {/* 知识问答 */}
                                <Route path="knowledgebase/chat" element={<KnowledgeBaseQueryPageWrapper/>}/>
                            </Route>

                            {/* 兜底重定向 */}
                            <Route path="*" element={<Navigate to={ROUTES.landing} replace/>}/>
                        </Routes>
                    </RouteShell>
                </AuthProvider>
            </ToastProvider>
        </BrowserRouter>
    );
}

// 面试记录页面包装器
function InterviewHistoryWrapper() {
    const navigate = useNavigate();
    const {openInterviewModalWithResume} = useOutletContext<{
        openInterviewModalWithResume: (resumeId: number) => void
    }>();

    const handleBack = () => {
        navigate('/history');
    };

    const handleViewInterview = async (sessionId: string, _resumeId?: number) => {
        navigate(`/interviews/${sessionId}`);
    };

    const handleRestartInterview = (resumeId: number) => {
        openInterviewModalWithResume(resumeId);
    };

    const handleContinueInterview = (sessionId: string) => {
        navigate(ROUTES.interviewSession(sessionId));
    };

    return <InterviewHistoryPage onBack={handleBack} onViewInterview={handleViewInterview}
                                 onRestartInterview={handleRestartInterview}
                                 onContinueInterview={handleContinueInterview}/>;
}

// 知识库面试记录页面包装器
function KnowledgeBaseInterviewHistoryWrapper() {
    const navigate = useNavigate();
    const {knowledgeBaseId} = useParams<{ knowledgeBaseId: string }>();
    const id = knowledgeBaseId ? Number(knowledgeBaseId) : NaN;

    if (Number.isNaN(id)) {
        return <Navigate to="/knowledgebase-interview" replace/>;
    }

    const handleBack = () => {
        navigate(`/knowledgebase-interview/${id}/questions`);
    };

    const handleViewInterview = (sessionId: string) => {
        navigate(`/knowledgebase-interview/${id}/interviews/${sessionId}`);
    };

    const handleContinueInterview = (sessionId: string) => {
        navigate(`/knowledgebase-interview/${sessionId}`, {state: {knowledgeBaseId: id}});
    };

    return (
        <InterviewHistoryPage
            knowledgeBaseId={id}
            onBack={handleBack}
            onViewInterview={handleViewInterview}
            onContinueInterview={handleContinueInterview}
        />
    );
}

// 面试复盘详情报告页面包装器
function InterviewDetailPageWrapper() {
    const {sessionId} = useParams<{ sessionId: string }>();
    const {knowledgeBaseId} = useParams<{ knowledgeBaseId?: string }>();
    const navigate = useNavigate();
    const toast = useToast();
    const [interview, setInterview] = useState<InterviewDetail | null>(null);
    const [loading, setLoading] = useState(true);
    const [exportingPdf, setExportingPdf] = useState(false);
    const [error, setError] = useState('');
    const [regenerating, setRegenerating] = useState(false);
    const [confirmRegenerateOpen, setConfirmRegenerateOpen] = useState(false);
    const [pollingSessionId, setPollingSessionId] = useState<string | null>(null);
    const backTarget = knowledgeBaseId
        ? `/knowledgebase-interview/${knowledgeBaseId}/interviews`
        : '/interviews';

    useEffect(() => {
        if (!sessionId) {
            navigate(backTarget);
            return;
        }
        historyApi.getInterviewDetail(sessionId)
            .then(detail => {
                setInterview(detail);
                setLoading(false);
            })
            .catch(() => {
                setError('加载面试复盘报告失败');
                setLoading(false);
            });
    }, [sessionId, navigate, backTarget]);

    // 重新生成后轮询评估状态，完成或失败后停止
    useEffect(() => {
        if (!pollingSessionId) return;

        let cancelled = false;
        let attempts = 0;
        let timer: ReturnType<typeof setTimeout> | undefined;

        const pullFinalDetail = async () => {
            try {
                const detail = await historyApi.getInterviewDetail(pollingSessionId);
                if (!cancelled) {
                    setInterview(detail);
                }
            } catch {
                // 轻量状态已到终态，完整详情拉取失败时让用户手动刷新即可
            }
        };

        const poll = async () => {
            attempts += 1;
            try {
                const statusInfo = await interviewApi.getEvaluateStatus(pollingSessionId);
                if (cancelled) return;

                if (statusInfo.evaluateStatus === 'COMPLETED') {
                    await pullFinalDetail();
                    if (cancelled) return;
                    setPollingSessionId(null);
                    setRegenerating(false);
                    toast.success('面试评估已重新生成');
                    return;
                }
                if (statusInfo.evaluateStatus === 'FAILED') {
                    await pullFinalDetail();
                    if (cancelled) return;
                    setPollingSessionId(null);
                    setRegenerating(false);
                    toast.error(statusInfo.evaluateError || '重新生成评估失败，请稍后重试');
                    return;
                }
            } catch {
                // 轮询期间的瞬时错误忽略，等待下一次轮询
            }

            if (attempts >= 100) {
                setPollingSessionId(null);
                setRegenerating(false);
                toast.warning('评估仍在进行中，请稍后刷新页面查看结果');
                return;
            }
            timer = setTimeout(poll, 3000);
        };

        timer = setTimeout(poll, 1500);
        return () => {
            cancelled = true;
            if (timer) clearTimeout(timer);
        };
    }, [pollingSessionId, toast]);

    const handleRegenerate = async () => {
        if (!sessionId || regenerating) return;

        setConfirmRegenerateOpen(false);
        setRegenerating(true);
        try {
            await interviewApi.regenerateEvaluation(sessionId);
            toast.info('已提交重新评估任务，正在生成新报告…');
            setPollingSessionId(sessionId);
        } catch (err) {
            setRegenerating(false);
            toast.error(err instanceof Error ? err.message : '重新生成评估失败，请稍后重试');
        }
    };

    const handleExportPdf = async () => {
        if (!sessionId) return;
        setExportingPdf(true);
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
            toast.error('导出复盘报告失败，请重试');
        } finally {
            setExportingPdf(false);
        }
    };

    if (loading) {
        return (
            <div className="mx-auto max-w-(--container-stage) space-y-6">
                <div className="h-10 w-60 rounded-xl bg-(--skeleton-bg) animate-pulse"/>
                <div className="h-44 rounded-[20px] bg-(--skeleton-bg) animate-pulse"/>
                <div className="grid grid-cols-1 md:grid-cols-2 gap-5">
                    <div className="h-36 rounded-[20px] bg-(--skeleton-bg) animate-pulse"/>
                    <div className="h-36 rounded-[20px] bg-(--skeleton-bg) animate-pulse"/>
                </div>
            </div>
        );
    }

    if (error || !interview) {
        return (
            <Card className="mx-auto max-w-(--container-reading) py-16 text-center space-y-4">
                <p className="text-sm text-(--danger)">{error || '面试复盘记录不存在'}</p>
                <Button variant="secondary" onClick={() => navigate(backTarget)}>
                    返回面试复盘
                </Button>
            </Card>
        );
    }

    const evaluationRunning = interview.evaluateStatus === 'PENDING'
        || interview.evaluateStatus === 'PROCESSING';
    const canRegenerate = interview.status === 'COMPLETED' && !evaluationRunning;

    return (
        <div className="mx-auto max-w-(--container-stage) space-y-6 pb-6">
            <header className="flex flex-wrap items-center justify-between gap-4">
                <div className="flex items-center gap-3 min-w-0">
                    <button
                        type="button"
                        onClick={() => navigate(backTarget)}
                        aria-label="返回面试复盘"
                        title="返回面试复盘"
                        className="w-9 h-9 rounded-full border border-(--border) bg-(--surface) flex items-center justify-center text-(--text-subtle) hover:text-(--text) hover:bg-(--surface-sunken) transition-colors shrink-0 cursor-pointer"
                    >
                        <ChevronLeft className="w-4 h-4"/>
                    </button>
                    <div className="min-w-0">
                        <div className="flex items-center gap-2 text-xs text-(--text-muted)">
                            <span>{knowledgeBaseId ? '知识库面试复盘' : '面试复盘'}</span>
                            <span>/</span>
                            <span className="font-mono">#{sessionId!.slice(-8)}</span>
                        </div>
                        <h1 className="text-xl font-bold text-(--text) truncate mt-0.5">
                            面试复盘报告
                        </h1>
                    </div>
                </div>

                <div className="flex items-center gap-2">
                    <Button
                        variant="secondary"
                        size="sm"
                        loading={regenerating}
                        disabled={!canRegenerate}
                        onClick={() => setConfirmRegenerateOpen(true)}
                    >
                        <RefreshCw className="w-4 h-4"/>
                        <span>重新生成评估</span>
                    </Button>
                    <Button
                        variant="secondary"
                        size="sm"
                        loading={exportingPdf}
                        onClick={() => void handleExportPdf()}
                    >
                        <Download className="w-4 h-4"/>
                        <span>导出复盘 PDF</span>
                    </Button>
                </div>
            </header>

            {regenerating && (
                <Card className="flex items-center gap-3 px-5 py-4 text-sm text-(--text-subtle)">
                    <RefreshCw className="w-4 h-4 animate-spin"/>
                    <span>正在重新生成评估报告，完成后本页会自动刷新…</span>
                </Card>
            )}

            <InterviewDetailPanel interview={interview}/>

            <Modal
                open={confirmRegenerateOpen}
                onClose={() => setConfirmRegenerateOpen(false)}
                title="重新生成面试评估"
                description="将基于当前问答记录重新调用 AI 生成报告。"
                footer={
                    <>
                        <Button
                            variant="secondary"
                            size="sm"
                            onClick={() => setConfirmRegenerateOpen(false)}
                        >
                            取消
                        </Button>
                        <Button
                            variant="primary"
                            size="sm"
                            onClick={() => void handleRegenerate()}
                        >
                            确认重新生成
                        </Button>
                    </>
                }
            >
                <p className="text-sm text-(--text-subtle) leading-relaxed">
                    重新生成会覆盖当前的总评分、逐题评语与参考答案，并再次消耗 AI 调用额度。通常需要数十秒，期间本页会自动刷新。
                </p>
            </Modal>
        </div>
    );
}

function KnowledgeBaseManagePageWrapper() {
    const navigate = useNavigate();

    const handleUpload = () => {
        navigate(ROUTES.knowledgebaseUpload);
    };

    const handleChat = () => {
        navigate('/knowledgebase/chat');
    };

    return <KnowledgeBaseManagePage onUpload={handleUpload} onChat={handleChat}/>;
}

// 知识库问答页面包装器
function KnowledgeBaseQueryPageWrapper() {
    const navigate = useNavigate();
    const location = useLocation();
    const isChatMode = location.pathname === '/knowledgebase/chat';

    const handleBack = () => {
        if (isChatMode) {
            navigate('/knowledgebase');
        } else {
            navigate('/history');
        }
    };

    const handleUpload = () => {
        navigate(ROUTES.knowledgebaseUpload);
    };

    return <KnowledgeBaseQueryPage onBack={handleBack} onUpload={handleUpload}/>;
}

// 知识库上传页面包装器
function KnowledgeBaseUploadPageWrapper() {
    const navigate = useNavigate();

    const handleBack = () => {
        navigate('/knowledgebase');
    };

    return <KnowledgeBaseUploadPage onBack={handleBack}/>;
}

// 语音面试页面包装器
function VoiceInterviewPageWrapper() {
    return <VoiceInterviewPage/>;
}

export default App;
