import {useEffect, useState} from 'react';
import {Navigate, useLocation, useNavigate, useParams} from 'react-router-dom';
import {AlertCircle, Loader2} from 'lucide-react';
import {interviewApi} from '../api/interview';
import {Button, Card} from '../components/ui';
import Interview from './InterviewPage';
import {resolveKnowledgeBaseInterviewCompletion} from './knowledgeBaseInterviewCompletion';

interface SessionLocationState {
    knowledgeBaseId?: number;
}

export default function KnowledgeBaseInterviewSessionPage() {
    const {sessionId} = useParams<{ sessionId: string }>();
    const navigate = useNavigate();
    const location = useLocation();
    const stateKbId = (location.state as SessionLocationState | undefined)?.knowledgeBaseId;
    const [kbId, setKbId] = useState<number | undefined>(stateKbId);
    const [awaitingEvaluation, setAwaitingEvaluation] = useState(false);
    const [evaluationError, setEvaluationError] = useState('');

    useEffect(() => {
        if (stateKbId !== undefined) {
            setKbId(stateKbId);
            return;
        }
        if (!sessionId) return;
        let cancelled = false;
        interviewApi
            .getSession(sessionId)
            .then((session) => {
                if (!cancelled && session.knowledgeBaseId) {
                    setKbId(session.knowledgeBaseId);
                }
            })
            .catch(() => {
                // 读取失败走默认兜底，不影响面试主流程
            });
        return () => {
            cancelled = true;
        };
    }, [sessionId, stateKbId]);

    useEffect(() => {
        if (!awaitingEvaluation || !sessionId || kbId === undefined) return;

        let cancelled = false;
        let timer: ReturnType<typeof setTimeout> | undefined;

        const pollEvaluation = async () => {
            if (document.hidden) {
                if (!cancelled) {
                    timer = setTimeout(pollEvaluation, 3000);
                }
                return;
            }
            try {
                const statusInfo = await interviewApi.getEvaluateStatus(sessionId);
                if (cancelled) return;

                const completion = resolveKnowledgeBaseInterviewCompletion(
                    statusInfo.evaluateStatus ?? undefined,
                    kbId,
                    sessionId,
                );
                if (completion.kind === 'completed') {
                    navigate(completion.path, {replace: true});
                    return;
                }
                if (completion.kind === 'failed') {
                    setEvaluationError(statusInfo.evaluateError || '面试评估失败，请前往面试复盘查看');
                    return;
                }
            } catch {
                if (!cancelled) {
                    setEvaluationError('暂时无法获取评估进度，系统将继续重试');
                }
            }

            if (!cancelled) {
                timer = setTimeout(pollEvaluation, 3000);
            }
        };

        void pollEvaluation();
        return () => {
            cancelled = true;
            if (timer) clearTimeout(timer);
        };
    }, [awaitingEvaluation, kbId, navigate, sessionId]);

    if (!sessionId) {
        return <Navigate to="/knowledgebase-interview" replace/>;
    }

    const backTarget = kbId
        ? `/knowledgebase-interview/${kbId}/questions`
        : '/knowledgebase-interview';

    const historyTarget = kbId
        ? `/knowledgebase-interview/${kbId}/interviews`
        : '/interviews';

    if (awaitingEvaluation) {
        const isHardError = Boolean(evaluationError && !evaluationError.includes('继续重试'));
        return (
            <div className="max-w-xl mx-auto min-h-[55vh] flex items-center justify-center">
                <Card variant={isHardError ? 'surface' : 'ai-highlight'} className="w-full p-8 text-center">
                    {isHardError ? (
                        <div
                            className="w-12 h-12 mx-auto mb-4 rounded-2xl bg-(--danger-soft) text-(--danger) flex items-center justify-center">
                            <AlertCircle className="w-6 h-6"/>
                        </div>
                    ) : (
                        <div
                            className="w-12 h-12 mx-auto mb-4 rounded-2xl bg-(--surface-sunken) border border-(--border) text-(--text) flex items-center justify-center">
                            <Loader2 className="w-6 h-6 animate-spin"/>
                        </div>
                    )}
                    <h1 className="text-xl font-bold text-(--text)">
                        {isHardError ? '专项面试评估失败' : '正在生成专项面试评估'}
                    </h1>
                    <p className="mt-2.5 text-sm leading-6 text-(--text-subtle)">
                        {evaluationError || '答案已全部保存，通常需要几十秒。评估完成后将自动打开本次专项复盘报告。'}
                    </p>
                    <div className="mt-6 flex flex-wrap justify-center gap-2.5">
                        <Button variant="secondary" onClick={() => navigate(historyTarget)}>
                            查看面试复盘
                        </Button>
                        <Button variant="primary" onClick={() => navigate(backTarget)}>
                            返回专项题库
                        </Button>
                    </div>
                </Card>
            </div>
        );
    }

    return (
        <Interview
            resumeText=""
            sessionIdToResume={sessionId}
            title="专项面试"
            subtitle="从已启用题库抽题，按题目评分规则评估"
            loadingText="正在加载专项面试..."
            onBack={() => navigate(backTarget)}
            onInterviewComplete={() => setAwaitingEvaluation(true)}
        />
    );
}
