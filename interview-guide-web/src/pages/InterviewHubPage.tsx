import {useCallback, useEffect, useState} from 'react';
import {Link, useNavigate} from 'react-router-dom';
import {ArrowRight, FileText, Mic, RefreshCw, Sparkles} from 'lucide-react';
import {interviewApi, type TextSessionMeta} from '../api/interview';
import type {SkillDTO} from '../api/skill';
import {type SessionMeta, voiceInterviewApi} from '../api/voiceInterview';
import {InterviewConfigForm} from '../components/InterviewConfigForm';
import {Badge, Button, Card} from '../components/ui';
import {ROUTES} from '../constants/routes';
import {useInterviewConfig} from '../hooks/useInterviewConfig';
import {formatDateTime} from '../utils/date';
import {getScoreTextColor} from '../utils/score';
import {getTemplateName} from '../utils/voiceInterview';

interface RecentInterviewItem {
    id: string;
    type: 'text' | 'voice';
    title: string;
    status: string;
    evaluateStatus?: string | null;
    overallScore: number | null;
    createdAt: string;
    voiceSessionId?: number;
}

export default function InterviewHubPage() {
    const navigate = useNavigate();
    const config = useInterviewConfig({autoLoad: false});
    const [recentInterviews, setRecentInterviews] = useState<RecentInterviewItem[]>([]);
    const [loadingRecent, setLoadingRecent] = useState(false);

    const loadRecentInterviews = useCallback(async (allSkills: SkillDTO[]) => {
        setLoadingRecent(true);
        try {
            const [textSessions, voiceSessions] = await Promise.all([
                interviewApi.listSessions().catch(() => [] as TextSessionMeta[]),
                voiceInterviewApi.getAllSessions().catch(() => [] as SessionMeta[]),
            ]);

            const items: RecentInterviewItem[] = [
                ...textSessions.map((s) => ({
                    id: s.sessionId,
                    type: 'text' as const,
                    title: getTemplateName(s.skillId, allSkills),
                    status: s.status,
                    evaluateStatus: s.evaluateStatus,
                    overallScore: s.overallScore,
                    createdAt: s.createdAt,
                })),
                ...voiceSessions.map((s) => ({
                    id: `voice-${s.sessionId}`,
                    type: 'voice' as const,
                    title: s.roleType || '语音面试',
                    status: s.status,
                    overallScore: null,
                    createdAt: s.createdAt,
                    voiceSessionId: s.sessionId,
                })),
            ];

            items.sort((a, b) => new Date(b.createdAt).getTime() - new Date(a.createdAt).getTime());
            setRecentInterviews(items.slice(0, 5));
        } finally {
            setLoadingRecent(false);
        }
    }, []);

    useEffect(() => {
        void Promise.all([config.loadSkills(), config.loadResumes()]).then(([skills]) =>
            loadRecentInterviews(skills)
        );
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, []);

    const handleStart = () => {
        if (config.isCustomStartDisabled) return;
        const skillName = config.selectedSkill?.name || '自定义';

        if (config.mode === 'text') {
            navigate(ROUTES.interviewCreate(crypto.randomUUID()), {
                state: {
                    resumeId: config.resumeId,
                    interviewConfig: {
                        skillId: config.skillId,
                        skillName,
                        difficulty: config.difficulty,
                        questionCount: config.questionCount,
                        aiProvider: config.aiProvider || undefined,
                        jdText: config.isCustomSkill ? config.parsedCustomJdText : undefined,
                        customCategories: config.isCustomSkill ? config.customCategories : undefined,
                    },
                },
            });
            return;
        }

        const params = new URLSearchParams({skillId: config.skillId, difficulty: config.difficulty});
        navigate(`/voice-interview?${params.toString()}`, {
            state: {
                voiceConfig: {
                    skillId: config.skillId,
                    difficulty: config.difficulty,
                    techEnabled: true,
                    projectEnabled: true,
                    hrEnabled: true,
                    plannedDuration: config.plannedDuration,
                    resumeId: config.resumeId,
                    aiProvider: config.aiProvider || undefined,
                },
            },
        });
    };

    return (
        <div className="mx-auto max-w-(--container-stage) space-y-6">
            <header>
                <h1 className="text-2xl font-bold text-(--text)">模拟面试</h1>
                <p className="text-sm text-(--text-muted) mt-1">
                    选择模式与岗位方向，立即进入 1v1 模拟面试
                </p>
            </header>

            <Card className="space-y-6">
                <InterviewConfigForm config={config}/>
                <div className="pt-4 border-t border-(--border) flex justify-end">
                    <Button
                        variant="ai"
                        size="lg"
                        fullWidth
                        disabled={config.isCustomStartDisabled}
                        onClick={handleStart}
                    >
                        <Sparkles className="w-4 h-4"/>
                        开始{config.mode === 'text' ? '文字' : '语音'}面试
                    </Button>
                </div>
            </Card>

            <Card padded={false} className="overflow-hidden">
                <div
                    className="px-5 py-4 border-b border-(--border) flex items-center justify-between">
                    <h2 className="text-sm font-semibold text-(--text)">最近面试记录</h2>
                    <Link
                        to="/interviews"
                        className="inline-flex items-center gap-1 text-xs font-medium text-(--text-subtle) hover:text-(--text)"
                    >
                        查看全部
                        <ArrowRight className="w-3.5 h-3.5"/>
                    </Link>
                </div>

                {loadingRecent ? (
                    <div className="p-5 space-y-2">
                        {[1, 2, 3].map((i) => (
                            <div key={i}
                                 className="h-12 rounded-md bg-(--skeleton-bg) animate-pulse"/>
                        ))}
                    </div>
                ) : recentInterviews.length === 0 ? (
                    <p className="py-10 text-center text-xs text-(--text-muted)">
                        暂无面试记录，选择上方方向开始第一次练习
                    </p>
                ) : (
                    <div className="divide-y divide-(--border)">
                        {recentInterviews.map((item) => {
                            const isCompleted = item.evaluateStatus === 'COMPLETED' || item.status === 'EVALUATED';
                            const isEvaluating =
                                item.evaluateStatus === 'PENDING' || item.evaluateStatus === 'PROCESSING';
                            return (
                                <button
                                    key={item.id}
                                    type="button"
                                    onClick={() => {
                                        if (item.type === 'text') navigate(`/interviews/${item.id}`);
                                        else if (item.voiceSessionId) {
                                            navigate(`/voice-interview/${item.voiceSessionId}/evaluation`);
                                        }
                                    }}
                                    className="w-full px-5 py-3.5 flex items-center justify-between gap-4 text-left hover:bg-(--state-hover-overlay) transition-colors cursor-pointer"
                                >
                                    <div className="flex items-center gap-3 min-w-0">
                                        <div
                                            className="w-8 h-8 rounded-sm bg-(--surface-sunken) border border-(--border) flex items-center justify-center text-(--text-subtle) shrink-0">
                                            {item.type === 'text' ? <FileText className="w-4 h-4"/> :
                                                <Mic className="w-4 h-4"/>}
                                        </div>
                                        <div className="min-w-0">
                                            <div className="flex items-center gap-2">
                                                <span
                                                    className="text-sm font-medium text-(--text) truncate">{item.title}</span>
                                                <Badge
                                                    variant="neutral">{item.type === 'text' ? '文字' : '语音'}</Badge>
                                            </div>
                                            <p className="text-xs font-mono text-(--text-muted) mt-0.5">
                                                {formatDateTime(item.createdAt)}
                                            </p>
                                        </div>
                                    </div>
                                    <div className="shrink-0">
                                        {isEvaluating ? (
                                            <Badge variant="ai">
                                                <RefreshCw className="w-3 h-3 animate-spin"/>
                                                评估中
                                            </Badge>
                                        ) : isCompleted && item.overallScore != null ? (
                                            <span
                                                className={`text-sm font-mono font-bold tabular-nums ${getScoreTextColor(item.overallScore)}`}>
                                                {item.overallScore} 分
                                            </span>
                                        ) : (
                                            <Badge variant="neutral">{item.status}</Badge>
                                        )}
                                    </div>
                                </button>
                            );
                        })}
                    </div>
                )}
            </Card>
        </div>
    );
}
