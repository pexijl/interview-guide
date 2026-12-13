import {useCallback, useEffect, useMemo, useState} from 'react';
import {Link, useNavigate} from 'react-router-dom';
import {motion} from 'framer-motion';
import {
    AlertTriangle,
    ArrowRight,
    BookOpen,
    Calendar,
    CheckCircle2,
    Clock,
    Database,
    ExternalLink,
    FileStack,
    FileText,
    MapPin,
    MessageSquare,
    Mic,
    Phone,
    Play,
    Plus,
    RefreshCw,
    Settings,
    Sparkles,
    Upload,
    Video,
} from 'lucide-react';
import {historyApi, type ResumeListItem} from '../api/history';
import {interviewApi, type TextSessionMeta} from '../api/interview';
import {interviewScheduleApi} from '../api/interviewSchedule';
import {knowledgeBaseApi, type KnowledgeBaseItem} from '../api/knowledgebase';
import {skillApi, type SkillDTO} from '../api/skill';
import {type SessionMeta, voiceInterviewApi} from '../api/voiceInterview';
import {Badge, Button, Card} from '../components/ui';
import {ROUTES} from '../constants/routes';
import {useAuth} from '../context/AuthContext';
import type {InterviewSchedule, InterviewType} from '../types/interviewSchedule';
import {formatDate, formatDateTime} from '../utils/date';
import {getScoreTextColor, getScoreTierLabel} from '../utils/score';
import {
    buildHomeDashboardData,
    formatRelativeScheduleDay,
    getGreetingByHour,
    type HomeRecentInterview,
} from './homeDashboard';
import {getSafeMeetingUrl} from './interviewSchedule';

type AssetTab = 'resumes' | 'knowledge';

const QUICK_ACTIONS = [
    {
        id: 'text-interview',
        title: '文字模拟面试',
        desc: '10+ 岗位 Skill 与 JD 定制追问',
        to: '/interview-hub',
        icon: Sparkles,
        accent: true,
    },
    {
        id: 'voice-interview',
        title: '实时语音面试',
        desc: '阶段推进 + VAD 自动断句',
        to: '/voice-interview',
        icon: Mic,
        accent: false,
    },
    {
        id: 'kb-interview',
        title: '知识库专项考',
        desc: '基于个人题库定向演练',
        to: '/knowledgebase-interview',
        icon: BookOpen,
        accent: false,
    },
    {
        id: 'rag-chat',
        title: '知识问答',
        desc: '多文档联合检索与流式问答',
        to: '/knowledgebase/chat',
        icon: MessageSquare,
        accent: false,
    },
    {
        id: 'schedule',
        title: '解析面试邀请',
        desc: '飞书 / 腾讯会议 / Zoom 排期',
        to: '/interview-schedule',
        icon: Calendar,
        accent: false,
    },
    {
        id: 'ai-settings',
        title: '模型配置',
        desc: '生效模型路由与私有 BYOK 供应商',
        to: '/settings',
        icon: Settings,
        accent: false,
    },
] as const;

const INTERVIEW_TYPE_META: Record<InterviewType, { label: string; icon: typeof Video }> = {
    VIDEO: {label: '视频', icon: Video},
    ONSITE: {label: '现场', icon: MapPin},
    PHONE: {label: '电话', icon: Phone},
};

function getInterviewStatusBadge(item: HomeRecentInterview): {
    label: string;
    variant: 'neutral' | 'success' | 'warning' | 'danger' | 'info' | 'ai';
} {
    if (item.status === 'IN_PROGRESS' || item.status === 'CREATED') {
        return {label: '进行中', variant: 'info'};
    }
    if (item.status === 'PAUSED') {
        return {label: '已暂停', variant: 'warning'};
    }
    if (item.status === 'FAILED' || item.evaluateStatus === 'FAILED') {
        return {label: '评估失败', variant: 'danger'};
    }
    if (item.evaluateStatus === 'PENDING' || item.evaluateStatus === 'PROCESSING') {
        return {label: '评估中', variant: 'ai'};
    }
    if (item.status === 'COMPLETED') {
        return {label: '已完成', variant: 'success'};
    }
    return {label: item.status, variant: 'neutral'};
}

function getAnalyzeBadge(status?: ResumeListItem['analyzeStatus']): {
    label: string;
    variant: 'neutral' | 'success' | 'warning' | 'danger' | 'info';
} {
    if (status === 'COMPLETED') return {label: '已诊断', variant: 'success'};
    if (status === 'PROCESSING' || status === 'PENDING') return {label: '分析中', variant: 'info'};
    if (status === 'FAILED') return {label: '失败', variant: 'danger'};
    return {label: '待分析', variant: 'neutral'};
}

function getVectorBadge(status: KnowledgeBaseItem['vectorStatus']): {
    label: string;
    variant: 'neutral' | 'success' | 'warning' | 'danger' | 'info';
} {
    if (status === 'COMPLETED') return {label: '已向量化', variant: 'success'};
    if (status === 'PROCESSING' || status === 'PENDING') return {label: '处理中', variant: 'info'};
    return {label: '失败', variant: 'danger'};
}

function resolveInterviewHref(item: HomeRecentInterview): string {
    if (item.type === 'voice' && item.voiceSessionId != null) {
        return `/voice-interview/${item.voiceSessionId}/evaluation`;
    }
    if (item.sessionId) {
        if (item.sourceType === 'KNOWLEDGE_BASE' && item.knowledgeBaseId != null) {
            if (item.status === 'IN_PROGRESS' || item.status === 'PAUSED' || item.status === 'CREATED') {
                return `/knowledgebase-interview/${item.sessionId}`;
            }
            return `/knowledgebase-interview/${item.knowledgeBaseId}/interviews/${item.sessionId}`;
        }
        if (item.status === 'IN_PROGRESS' || item.status === 'PAUSED' || item.status === 'CREATED') {
            return ROUTES.interviewSession(item.sessionId);
        }
        return `/interviews/${item.sessionId}`;
    }
    return '/interviews';
}

export default function HomePage() {
    const navigate = useNavigate();
    const {user, isAdmin} = useAuth();

    const [loading, setLoading] = useState(true);
    const [refreshing, setRefreshing] = useState(false);
    const [failedSources, setFailedSources] = useState<string[]>([]);
    const [assetTab, setAssetTab] = useState<AssetTab>('resumes');

    const [resumes, setResumes] = useState<ResumeListItem[]>([]);
    const [textSessions, setTextSessions] = useState<TextSessionMeta[]>([]);
    const [voiceSessions, setVoiceSessions] = useState<SessionMeta[]>([]);
    const [schedules, setSchedules] = useState<InterviewSchedule[]>([]);
    const [knowledgeBases, setKnowledgeBases] = useState<KnowledgeBaseItem[]>([]);
    const [skills, setSkills] = useState<SkillDTO[]>([]);

    const loadDashboard = useCallback(async (isManualRefresh = false) => {
        if (isManualRefresh) {
            setRefreshing(true);
        } else {
            setLoading(true);
        }

        const results = await Promise.allSettled([
            historyApi.getResumes(),
            interviewApi.listSessions(),
            voiceInterviewApi.getAllSessions(),
            interviewScheduleApi.getAll(),
            knowledgeBaseApi.getAllKnowledgeBases('time'),
            skillApi.listSkills(),
        ]);

        const failed: string[] = [];

        if (results[0].status === 'fulfilled') {
            setResumes(results[0].value);
        } else {
            failed.push('简历');
        }

        if (results[1].status === 'fulfilled') {
            setTextSessions(results[1].value);
        } else {
            failed.push('文字面试');
        }

        if (results[2].status === 'fulfilled') {
            setVoiceSessions(results[2].value);
        } else {
            failed.push('语音面试');
        }

        if (results[3].status === 'fulfilled') {
            setSchedules(results[3].value);
        } else {
            failed.push('面试日程');
        }

        if (results[4].status === 'fulfilled') {
            setKnowledgeBases(results[4].value);
        } else {
            failed.push('知识库');
        }

        if (results[5].status === 'fulfilled') {
            setSkills(results[5].value);
        }

        setFailedSources(failed);
        setLoading(false);
        setRefreshing(false);
    }, []);

    useEffect(() => {
        void loadDashboard(false);
    }, [loadDashboard]);

    const dashboard = useMemo(
        () =>
            buildHomeDashboardData({
                resumes,
                textSessions,
                voiceSessions,
                schedules,
                knowledgeBases,
                skills,
            }),
        [resumes, textSessions, voiceSessions, schedules, knowledgeBases, skills]
    );

    const greeting = getGreetingByHour(new Date().getHours());
    const {metrics, onboarding, unfinishedTextSession} = dashboard;

    const focusSubtitle = useMemo(() => {
        if (loading) return '正在同步你的备考进度与最新动态...';
        if (metrics.nextSchedule) {
            const rel = formatRelativeScheduleDay(metrics.nextSchedule.interviewTime);
            const timeText = formatDate(metrics.nextSchedule.interviewTime, {
                month: '2-digit',
                day: '2-digit',
                hour: '2-digit',
                minute: '2-digit',
            });
            return `近期有 ${metrics.upcomingScheduleCount} 场待参加面试，下一场是 ${metrics.nextSchedule.companyName}（${rel} ${timeText}）。`;
        }
        if (unfinishedTextSession) {
            return '你有 1 场进行中的模拟面试尚未交卷，可以随时继续作答并生成评估报告。';
        }
        if (metrics.totalInterviews > 0) {
            return `已累计完成 ${metrics.totalInterviews} 场模拟面试、管理 ${metrics.resumeCount} 份简历与 ${metrics.knowledgeBaseCount} 个个人知识库。`;
        }
        return '上传第一份简历或知识库文档，开始你的 AI 模拟面试与复盘闭环。';
    }, [loading, metrics, unfinishedTextSession]);

    const onboardingSteps = [
        {
            step: '01',
            title: '上传并诊断简历',
            desc: '获取多维评分与逐段优化建议',
            done: onboarding.hasResume,
            to: ROUTES.resumeUpload,
            cta: '去上传',
        },
        {
            step: '02',
            title: '发起首场模拟面试',
            desc: '支持文字追问或实时双向语音',
            done: onboarding.hasInterview,
            to: '/interview-hub',
            cta: '去模拟',
        },
        {
            step: '03',
            title: '沉淀个人知识库',
            desc: '解锁 RAG 问答与专项题库考核',
            done: onboarding.hasKnowledgeBase,
            to: ROUTES.knowledgebaseUpload,
            cta: '去创建',
        },
    ];

    return (
        <div className="space-y-6 pb-4">
            {/* ==================== 1. 顶部个性化欢迎栏 ==================== */}
            <header className="flex flex-col gap-4 sm:flex-row sm:items-end sm:justify-between">
                <div className="space-y-1.5 min-w-0">
                    <div className="flex flex-wrap items-center gap-2">
                        <h1 className="text-2xl sm:text-[28px] font-bold tracking-tight text-(--text) truncate">
                            {greeting}，{user?.username ?? '同学'}
                        </h1>
                        {isAdmin && <Badge variant="neutral">ADMIN</Badge>}
                    </div>
                    <p className="text-sm text-(--text-subtle) leading-relaxed max-w-2xl">
                        {focusSubtitle}
                    </p>
                </div>

                <div className="flex flex-wrap items-center gap-2.5 shrink-0">
                    <button
                        type="button"
                        onClick={() => void loadDashboard(true)}
                        disabled={refreshing || loading}
                        aria-label="刷新首页数据"
                        title="刷新首页数据"
                        className="w-10 h-10 rounded-full border border-(--border) bg-(--surface) text-(--text-subtle) hover:text-(--text) hover:bg-(--surface-sunken) inline-flex items-center justify-center transition-colors disabled:opacity-50 cursor-pointer"
                    >
                        <RefreshCw className={`w-4 h-4 ${refreshing ? 'animate-spin' : ''}`}/>
                    </button>

                    <Link to={ROUTES.resumeUpload}>
                        <Button variant="secondary" size="md">
                            <Upload className="w-4 h-4"/>
                            <span>上传简历</span>
                        </Button>
                    </Link>

                    <Link to="/interview-hub">
                        <Button variant="ai" size="md">
                            <Sparkles className="w-4 h-4"/>
                            <span>开始模拟面试</span>
                        </Button>
                    </Link>
                </div>
            </header>

            {/* ==================== 局部降级提示条 ==================== */}
            {failedSources.length > 0 && !loading && (
                <div
                    role="status"
                    className="px-4 py-3 rounded-2xl bg-(--warning-soft) border border-(--warning)/25 text-(--warning) text-xs sm:text-sm flex flex-wrap items-center justify-between gap-3"
                >
                    <div className="flex items-center gap-2">
                        <AlertTriangle className="w-4 h-4 shrink-0"/>
                        <span>
                            部分模块数据加载失败（{failedSources.join('、')}），其余内容不受影响。
                        </span>
                    </div>
                    <button
                        type="button"
                        onClick={() => void loadDashboard(true)}
                        className="font-semibold underline underline-offset-2 hover:opacity-80 cursor-pointer"
                    >
                        重新加载
                    </button>
                </div>
            )}

            {/* ==================== 2. 断点续答横幅（存在未完成文字面试时展示） ==================== */}
            {!loading && unfinishedTextSession && (
                <motion.div
                    initial={{opacity: 0, y: 8}}
                    animate={{opacity: 1, y: 0}}
                    transition={{duration: 0.25}}
                    className="rounded-[20px] p-4 sm:p-5 border border-(--border) flex flex-col sm:flex-row sm:items-center justify-between gap-4"
                    style={{background: 'var(--gradient-ai-subtle)'}}
                >
                    <div className="flex items-start sm:items-center gap-3.5 min-w-0">
                        <span
                            className="w-10 h-10 rounded-xl text-white inline-flex items-center justify-center shrink-0 shadow-xs"
                            style={{background: 'var(--gradient-ai)'}}
                        >
                            <Play className="w-4 h-4 fill-current"/>
                        </span>
                        <div className="min-w-0">
                            <div className="flex flex-wrap items-center gap-2">
                                <span className="text-sm font-semibold text-(--text)">
                                    继续未完成的模拟面试
                                </span>
                                <Badge variant="ai">断点续答</Badge>
                            </div>
                            <p className="text-xs text-(--text-subtle) mt-0.5 truncate">
                                {dashboard.recentInterviews.find(
                                    (i) => i.sessionId === unfinishedTextSession.sessionId
                                )?.title ?? unfinishedTextSession.skillId}{' '}
                                · 共 {unfinishedTextSession.totalQuestions} 题 · 创建于{' '}
                                {formatDateTime(unfinishedTextSession.createdAt)}
                            </p>
                        </div>
                    </div>

                    <Button
                        variant="primary"
                        size="sm"
                        onClick={() => navigate(ROUTES.interviewSession(unfinishedTextSession.sessionId))}
                        className="shrink-0"
                    >
                        <span>继续作答</span>
                        <ArrowRight className="w-3.5 h-3.5"/>
                    </Button>
                </motion.div>
            )}

            {/* ==================== 3. 新手三步备考引导（未全部完成时展示） ==================== */}
            {!loading && !onboarding.allCompleted && (
                <Card className="space-y-4">
                    <div className="flex flex-wrap items-center justify-between gap-2">
                        <div className="space-y-0.5">
                            <h2 className="text-sm font-semibold text-(--text)">
                                快速搭建你的备考闭环
                            </h2>
                            <p className="text-xs text-(--text-muted)">
                                完成以下 3 步，打通简历优化、AI 模拟面试与个人知识库刷题
                            </p>
                        </div>
                        <Badge variant="neutral">
                            进度 {onboarding.completedSteps} / 3
                        </Badge>
                    </div>

                    <div className="grid grid-cols-1 md:grid-cols-3 gap-3">
                        {onboardingSteps.map((item) => (
                            <Link
                                key={item.step}
                                to={item.to}
                                className={[
                                    'group rounded-2xl p-4 border transition-all flex items-start justify-between gap-3',
                                    item.done
                                        ? 'bg-(--surface-sunken)/50 border-(--border) opacity-85'
                                        : 'bg-(--surface) border-(--border) hover:border-(--border-color-strong) hover:shadow-xs',
                                ].join(' ')}
                            >
                                <div className="space-y-1 min-w-0">
                                    <div className="flex items-center gap-2">
                                        {item.done ? (
                                            <CheckCircle2 className="w-4 h-4 text-(--success) shrink-0"/>
                                        ) : (
                                            <span className="font-mono text-xs font-semibold text-(--text-muted)">
                                                {item.step}
                                            </span>
                                        )}
                                        <span
                                            className={`text-sm font-semibold truncate ${
                                                item.done ? 'line-through text-(--text-muted)' : 'text-(--text)'
                                            }`}
                                        >
                                            {item.title}
                                        </span>
                                    </div>
                                    <p className="text-xs text-(--text-muted) leading-relaxed">
                                        {item.desc}
                                    </p>
                                </div>

                                {!item.done && (
                                    <span
                                        className="inline-flex items-center gap-1 text-xs font-semibold text-(--text) shrink-0 mt-0.5 group-hover:translate-x-0.5 transition-transform">
                                        {item.cta}
                                        <ArrowRight className="w-3.5 h-3.5"/>
                                    </span>
                                )}
                            </Link>
                        ))}
                    </div>
                </Card>
            )}

            {/* ==================== 4. 核心备考指标 4 卡矩阵 ==================== */}
            <section aria-label="核心备考指标" className="grid grid-cols-2 xl:grid-cols-4 gap-4">
                {loading ? (
                    [1, 2, 3, 4].map((i) => (
                        <div
                            key={i}
                            className="h-28 rounded-[20px] border border-(--border) bg-(--surface) p-5 space-y-3"
                        >
                            <div className="h-3.5 w-20 rounded bg-(--skeleton-bg) animate-pulse"/>
                            <div className="h-7 w-16 rounded bg-(--skeleton-bg) animate-pulse"/>
                            <div className="h-3 w-28 rounded bg-(--skeleton-bg) animate-pulse"/>
                        </div>
                    ))
                ) : (
                    <>
                        {/* KPI 1：简历与诊断分 */}
                        <Link
                            to={ROUTES.resumeHistory}
                            className="group ui-card ui-card--surface hover:border-(--border-color-strong) transition-all flex flex-col justify-between gap-3"
                        >
                            <div className="flex items-center justify-between text-xs text-(--text-muted)">
                                <span>简历诊断</span>
                                <FileStack
                                    className="w-4 h-4 text-(--text-muted) group-hover:text-(--text) transition-colors"/>
                            </div>
                            <div className="flex items-baseline gap-2">
                                <span className="text-2xl sm:text-3xl font-bold font-mono tabular-nums text-(--text)">
                                    {metrics.resumeCount}
                                </span>
                                <span className="text-xs text-(--text-muted)">份</span>
                            </div>
                            <div className="text-xs text-(--text-subtle) truncate">
                                {metrics.bestResumeScore !== null ? (
                                    <>
                                        最高诊断分{' '}
                                        <span
                                            className={`font-mono font-semibold ${getScoreTextColor(
                                                metrics.bestResumeScore
                                            )}`}
                                        >
                                            {metrics.bestResumeScore}
                                        </span>{' '}
                                        ({getScoreTierLabel(metrics.bestResumeScore)})
                                    </>
                                ) : (
                                    '上传简历获取 AI 评分'
                                )}
                            </div>
                        </Link>

                        {/* KPI 2：模拟面试 */}
                        <Link
                            to="/interviews"
                            className="group ui-card ui-card--surface hover:border-(--border-color-strong) transition-all flex flex-col justify-between gap-3"
                        >
                            <div className="flex items-center justify-between text-xs text-(--text-muted)">
                                <span>模拟面试</span>
                                <Mic
                                    className="w-4 h-4 text-(--text-muted) group-hover:text-(--text) transition-colors"/>
                            </div>
                            <div className="flex items-baseline gap-2">
                                <span className="text-2xl sm:text-3xl font-bold font-mono tabular-nums text-(--text)">
                                    {metrics.totalInterviews}
                                </span>
                                <span className="text-xs text-(--text-muted)">场</span>
                            </div>
                            <div className="text-xs text-(--text-subtle) truncate">
                                文字 {metrics.textInterviewCount} · 语音 {metrics.voiceInterviewCount}
                                {metrics.averageInterviewScore !== null && (
                                    <>
                                        {' '}
                                        · 均分{' '}
                                        <span className="font-mono font-semibold text-(--text)">
                                            {metrics.averageInterviewScore}
                                        </span>
                                    </>
                                )}
                            </div>
                        </Link>

                        {/* KPI 3：待参加日程 */}
                        <Link
                            to="/interview-schedule"
                            className="group ui-card ui-card--surface hover:border-(--border-color-strong) transition-all flex flex-col justify-between gap-3"
                        >
                            <div className="flex items-center justify-between text-xs text-(--text-muted)">
                                <span>待参加面试</span>
                                <Calendar
                                    className="w-4 h-4 text-(--text-muted) group-hover:text-(--text) transition-colors"/>
                            </div>
                            <div className="flex items-baseline gap-2">
                                <span className="text-2xl sm:text-3xl font-bold font-mono tabular-nums text-(--text)">
                                    {metrics.upcomingScheduleCount}
                                </span>
                                <span className="text-xs text-(--text-muted)">场</span>
                            </div>
                            <div className="text-xs text-(--text-subtle) truncate">
                                {metrics.nextSchedule
                                    ? `${formatRelativeScheduleDay(metrics.nextSchedule.interviewTime)} · ${metrics.nextSchedule.companyName}`
                                    : '暂无待面试排期'}
                            </div>
                        </Link>

                        {/* KPI 4：知识库与题库 */}
                        <Link
                            to="/knowledgebase"
                            className="group ui-card ui-card--surface hover:border-(--border-color-strong) transition-all flex flex-col justify-between gap-3"
                        >
                            <div className="flex items-center justify-between text-xs text-(--text-muted)">
                                <span>个人知识库</span>
                                <Database
                                    className="w-4 h-4 text-(--text-muted) group-hover:text-(--text) transition-colors"/>
                            </div>
                            <div className="flex items-baseline gap-2">
                                <span className="text-2xl sm:text-3xl font-bold font-mono tabular-nums text-(--text)">
                                    {metrics.knowledgeBaseCount}
                                </span>
                                <span className="text-xs text-(--text-muted)">份</span>
                            </div>
                            <div className="text-xs text-(--text-subtle) truncate">
                                已向量化 {metrics.vectorizedKnowledgeBaseCount} · 题库{' '}
                                <span className="font-mono font-semibold text-(--text)">
                                    {metrics.totalQuestionCount}
                                </span>{' '}
                                题
                            </div>
                        </Link>
                    </>
                )}
            </section>

            {/* ==================== 5. 主工作区双栏 Bento ==================== */}
            <div className="grid grid-cols-1 lg:grid-cols-12 gap-6 items-start">
                {/* ---------- 左主栏（8 列）：快捷工具 + 最近模拟面试 ---------- */}
                <div className="lg:col-span-8 space-y-6">
                    {/* 快捷入口矩阵 */}
                    <section aria-label="快捷入口" className="space-y-3">
                        <div className="flex items-center justify-between">
                            <h2 className="text-sm font-semibold text-(--text)">快捷入口</h2>
                            <span className="text-xs text-(--text-muted)">一键进入高频备考模块</span>
                        </div>

                        <div className="grid grid-cols-1 sm:grid-cols-2 xl:grid-cols-3 gap-3">
                            {QUICK_ACTIONS.map((action) => {
                                const Icon = action.icon;
                                return (
                                    <Link
                                        key={action.id}
                                        to={action.to}
                                        className="group rounded-2xl p-4 border border-(--border) bg-(--surface) hover:border-(--border-color-strong) hover:shadow-xs transition-all flex items-start gap-3"
                                    >
                                        <span
                                            className={[
                                                'w-9 h-9 rounded-xl inline-flex items-center justify-center shrink-0 transition-transform duration-150 group-hover:scale-105',
                                                action.accent
                                                    ? 'text-white'
                                                    : 'bg-(--surface-sunken) text-(--text) border border-(--border)',
                                            ].join(' ')}
                                            style={action.accent ? {background: 'var(--gradient-ai)'} : undefined}
                                        >
                                            <Icon className="w-4 h-4"/>
                                        </span>
                                        <div className="min-w-0 flex-1">
                                            <div className="flex items-center justify-between gap-1">
                                                <span className="text-sm font-semibold text-(--text) truncate">
                                                    {action.title}
                                                </span>
                                                <ArrowRight
                                                    className="w-3.5 h-3.5 text-(--text-muted) opacity-0 -translate-x-1 group-hover:opacity-100 group-hover:translate-x-0 transition-all shrink-0"/>
                                            </div>
                                            <p className="text-xs text-(--text-muted) mt-0.5 line-clamp-1">
                                                {action.desc}
                                            </p>
                                        </div>
                                    </Link>
                                );
                            })}
                        </div>
                    </section>

                    {/* 最近模拟面试记录 */}
                    <Card padded={false} className="overflow-hidden">
                        <div className="px-5 py-4 border-b border-(--border) flex items-center justify-between gap-3">
                            <div>
                                <h2 className="text-sm font-semibold text-(--text)">最近模拟面试</h2>
                                <p className="text-xs text-(--text-muted) mt-0.5">
                                    文字模拟、知识库专项与实时语音面试动态
                                </p>
                            </div>
                            <Link
                                to="/interviews"
                                className="inline-flex items-center gap-1 text-xs font-medium text-(--text-subtle) hover:text-(--text) transition-colors shrink-0"
                            >
                                <span>查看全部</span>
                                <ArrowRight className="w-3.5 h-3.5"/>
                            </Link>
                        </div>

                        {loading ? (
                            <div className="p-5 space-y-2.5">
                                {[1, 2, 3].map((i) => (
                                    <div
                                        key={i}
                                        className="h-14 rounded-xl bg-(--skeleton-bg) animate-pulse"
                                    />
                                ))}
                            </div>
                        ) : dashboard.recentInterviews.length === 0 ? (
                            <div className="px-6 py-12 text-center space-y-3">
                                <div
                                    className="w-11 h-11 rounded-2xl bg-(--surface-sunken) border border-(--border) mx-auto flex items-center justify-center text-(--text-muted)">
                                    <Sparkles className="w-5 h-5"/>
                                </div>
                                <div className="space-y-1">
                                    <p className="text-sm font-semibold text-(--text)">还没有模拟面试记录</p>
                                    <p className="text-xs text-(--text-muted)">
                                        选择目标岗位方向或粘贴 JD，立即开始一场 1v1 模拟演练
                                    </p>
                                </div>
                                <div className="pt-1">
                                    <Link to="/interview-hub">
                                        <Button variant="primary" size="sm">
                                            <span>开启首场模拟面试</span>
                                            <ArrowRight className="w-3.5 h-3.5"/>
                                        </Button>
                                    </Link>
                                </div>
                            </div>
                        ) : (
                            <ul className="divide-y divide-(--border)">
                                {dashboard.recentInterviews.map((item) => {
                                    const statusMeta = getInterviewStatusBadge(item);
                                    const href = resolveInterviewHref(item);
                                    return (
                                        <li key={item.id}>
                                            <Link
                                                to={href}
                                                className="px-5 py-3.5 flex items-center justify-between gap-4 hover:bg-(--surface-sunken)/55 transition-colors group"
                                            >
                                                <div className="flex items-center gap-3 min-w-0">
                                                    <span
                                                        className="w-9 h-9 rounded-xl bg-(--surface-sunken) border border-(--border) text-(--text-subtle) inline-flex items-center justify-center shrink-0">
                                                        {item.type === 'voice' ? (
                                                            <Mic className="w-4 h-4"/>
                                                        ) : (
                                                            <FileText className="w-4 h-4"/>
                                                        )}
                                                    </span>
                                                    <div className="min-w-0">
                                                        <div className="flex items-center gap-2">
                                                            <span
                                                                className="text-sm font-medium text-(--text) truncate">
                                                                {item.title}
                                                            </span>
                                                            <span
                                                                className="hidden sm:inline-block text-[11px] text-(--text-muted) px-1.5 py-0.5 rounded bg-(--surface-sunken)">
                                                                {item.type === 'voice' ? '语音' : '文字'}
                                                            </span>
                                                        </div>
                                                        <div className="text-xs text-(--text-muted) font-mono mt-0.5">
                                                            {formatDateTime(item.createdAt)}
                                                        </div>
                                                    </div>
                                                </div>

                                                <div className="flex items-center gap-3 shrink-0">
                                                    {item.overallScore !== null && (
                                                        <span
                                                            className={`text-sm font-bold font-mono tabular-nums ${getScoreTextColor(
                                                                item.overallScore
                                                            )}`}
                                                        >
                                                            {item.overallScore} 分
                                                        </span>
                                                    )}
                                                    <Badge variant={statusMeta.variant}>{statusMeta.label}</Badge>
                                                    <ArrowRight
                                                        className="w-4 h-4 text-(--text-muted) group-hover:text-(--text) group-hover:translate-x-0.5 transition-all"/>
                                                </div>
                                            </Link>
                                        </li>
                                    );
                                })}
                            </ul>
                        )}
                    </Card>
                </div>

                {/* ---------- 右副栏（4 列）：近期面试日程 + 简历/知识库资产 ---------- */}
                <div className="lg:col-span-4 space-y-6">
                    {/* 近期面试日程 */}
                    <Card padded={false} className="overflow-hidden">
                        <div className="px-5 py-4 border-b border-(--border) flex items-center justify-between gap-2">
                            <h2 className="text-sm font-semibold text-(--text)">近期面试日程</h2>
                            <Link
                                to="/interview-schedule"
                                className="inline-flex items-center gap-1 text-xs font-medium text-(--text-subtle) hover:text-(--text) transition-colors"
                            >
                                <Plus className="w-3.5 h-3.5"/>
                                <span>解析 / 管理</span>
                            </Link>
                        </div>

                        {loading ? (
                            <div className="p-4 space-y-2.5">
                                {[1, 2].map((i) => (
                                    <div
                                        key={i}
                                        className="h-16 rounded-xl bg-(--skeleton-bg) animate-pulse"
                                    />
                                ))}
                            </div>
                        ) : dashboard.upcomingSchedules.length === 0 ? (
                            <div className="px-5 py-8 text-center space-y-2.5">
                                <div
                                    className="w-10 h-10 rounded-xl bg-(--surface-sunken) border border-(--border) mx-auto flex items-center justify-center text-(--text-muted)">
                                    <Calendar className="w-4 h-4"/>
                                </div>
                                <p className="text-xs text-(--text-muted) leading-relaxed">
                                    暂无待参加的面试排期。粘贴飞书、腾讯会议或 Zoom 通知即可自动建单。
                                </p>
                                <Link to="/interview-schedule" className="inline-block pt-1">
                                    <Button variant="secondary" size="sm">
                                        去添加日程
                                    </Button>
                                </Link>
                            </div>
                        ) : (
                            <ul className="divide-y divide-(--border)">
                                {dashboard.upcomingSchedules.map((item) => {
                                    const typeInfo = INTERVIEW_TYPE_META[item.interviewType] ?? INTERVIEW_TYPE_META.VIDEO;
                                    const TypeIcon = typeInfo.icon;
                                    const relLabel = formatRelativeScheduleDay(item.interviewTime);

                                    return (
                                        <li key={item.id}
                                            className="p-4 hover:bg-(--surface-sunken)/45 transition-colors">
                                            <div className="flex items-start justify-between gap-2">
                                                <div className="min-w-0">
                                                    <div className="text-sm font-semibold text-(--text) truncate">
                                                        {item.companyName}
                                                    </div>
                                                    <div className="text-xs text-(--text-subtle) truncate mt-0.5">
                                                        {item.position} · 第 {item.roundNumber} 轮
                                                    </div>
                                                </div>
                                                <Badge variant={relLabel === '今天' ? 'warning' : 'info'}>
                                                    {relLabel}
                                                </Badge>
                                            </div>

                                            <div
                                                className="mt-2.5 flex items-center justify-between gap-2 text-xs text-(--text-muted)">
                                                <div className="inline-flex items-center gap-2 font-mono">
                                                    <Clock className="w-3.5 h-3.5 shrink-0"/>
                                                    <span>
                                                        {formatDate(item.interviewTime, {
                                                            month: '2-digit',
                                                            day: '2-digit',
                                                            hour: '2-digit',
                                                            minute: '2-digit',
                                                        })}
                                                    </span>
                                                </div>

                                                <div className="inline-flex items-center gap-2">
                                                    <span className="inline-flex items-center gap-1">
                                                        <TypeIcon className="w-3.5 h-3.5"/>
                                                        <span>{typeInfo.label}</span>
                                                    </span>
                                                    {(() => {
                                                        const safeUrl = getSafeMeetingUrl(item.meetingLink);
                                                        return safeUrl ? (
                                                            <a
                                                                href={safeUrl}
                                                                target="_blank"
                                                                rel="noopener noreferrer"
                                                                title="打开会议链接"
                                                                className="text-(--text-subtle) hover:text-(--text)"
                                                            >
                                                                <ExternalLink className="w-3.5 h-3.5"/>
                                                            </a>
                                                        ) : null;
                                                    })()}
                                                </div>
                                            </div>
                                        </li>
                                    );
                                })}
                            </ul>
                        )}
                    </Card>

                    {/* 个人资产速览（简历 / 知识库切换） */}
                    <Card padded={false} className="overflow-hidden">
                        <div className="px-4 py-3 border-b border-(--border) flex items-center justify-between gap-2">
                            <div
                                role="tablist"
                                aria-label="个人资产切换"
                                className="inline-flex p-0.5 rounded-full bg-(--surface-sunken) border border-(--border)"
                            >
                                <button
                                    type="button"
                                    role="tab"
                                    aria-selected={assetTab === 'resumes'}
                                    onClick={() => setAssetTab('resumes')}
                                    className={[
                                        'px-3 py-1 rounded-full text-xs font-medium transition-colors cursor-pointer',
                                        assetTab === 'resumes'
                                            ? 'bg-(--surface) text-(--text) shadow-xs'
                                            : 'text-(--text-muted) hover:text-(--text-subtle)',
                                    ].join(' ')}
                                >
                                    最近简历
                                </button>
                                <button
                                    type="button"
                                    role="tab"
                                    aria-selected={assetTab === 'knowledge'}
                                    onClick={() => setAssetTab('knowledge')}
                                    className={[
                                        'px-3 py-1 rounded-full text-xs font-medium transition-colors cursor-pointer',
                                        assetTab === 'knowledge'
                                            ? 'bg-(--surface) text-(--text) shadow-xs'
                                            : 'text-(--text-muted) hover:text-(--text-subtle)',
                                    ].join(' ')}
                                >
                                    知识库
                                </button>
                            </div>

                            <Link
                                to={assetTab === 'resumes' ? ROUTES.resumeHistory : '/knowledgebase'}
                                className="text-xs font-medium text-(--text-subtle) hover:text-(--text) transition-colors"
                            >
                                全部
                            </Link>
                        </div>

                        {loading ? (
                            <div className="p-4 space-y-2.5">
                                {[1, 2, 3].map((i) => (
                                    <div
                                        key={i}
                                        className="h-12 rounded-xl bg-(--skeleton-bg) animate-pulse"
                                    />
                                ))}
                            </div>
                        ) : assetTab === 'resumes' ? (
                            dashboard.recentResumes.length === 0 ? (
                                <div className="px-5 py-8 text-center space-y-2.5">
                                    <p className="text-xs text-(--text-muted)">
                                        还没有上传过简历，上传后将自动生成 AI 评分与优化建议。
                                    </p>
                                    <Link to={ROUTES.resumeUpload} className="inline-block">
                                        <Button variant="secondary" size="sm">
                                            上传简历
                                        </Button>
                                    </Link>
                                </div>
                            ) : (
                                <ul className="divide-y divide-(--border)">
                                    {dashboard.recentResumes.map((resume) => {
                                        const badge = getAnalyzeBadge(resume.analyzeStatus);
                                        return (
                                            <li key={resume.id}>
                                                <Link
                                                    to={`/history/${resume.id}`}
                                                    className="px-4 py-3 flex items-center justify-between gap-3 hover:bg-(--surface-sunken)/50 transition-colors"
                                                >
                                                    <div className="min-w-0">
                                                        <div className="text-xs font-semibold text-(--text) truncate">
                                                            {resume.filename}
                                                        </div>
                                                        <div
                                                            className="text-[11px] text-(--text-muted) font-mono mt-0.5">
                                                            {formatDate(resume.uploadedAt)} ·
                                                            面试 {resume.interviewCount} 次
                                                        </div>
                                                    </div>
                                                    {typeof resume.latestScore === 'number' ? (
                                                        <span
                                                            className={`text-sm font-bold font-mono tabular-nums shrink-0 ${getScoreTextColor(
                                                                resume.latestScore
                                                            )}`}
                                                        >
                                                            {resume.latestScore} 分
                                                        </span>
                                                    ) : (
                                                        <Badge variant={badge.variant}>{badge.label}</Badge>
                                                    )}
                                                </Link>
                                            </li>
                                        );
                                    })}
                                </ul>
                            )
                        ) : dashboard.recentKnowledgeBases.length === 0 ? (
                            <div className="px-5 py-8 text-center space-y-2.5">
                                <p className="text-xs text-(--text-muted)">
                                    暂无知识库文档，上传技术笔记即可开启 RAG 问答与专项刷题。
                                </p>
                                <Link to={ROUTES.knowledgebaseUpload} className="inline-block">
                                    <Button variant="secondary" size="sm">
                                        上传知识库
                                    </Button>
                                </Link>
                            </div>
                        ) : (
                            <ul className="divide-y divide-(--border)">
                                {dashboard.recentKnowledgeBases.map((kb) => {
                                    const badge = getVectorBadge(kb.vectorStatus);
                                    return (
                                        <li key={kb.id}>
                                            <Link
                                                to={
                                                    kb.vectorStatus === 'COMPLETED'
                                                        ? `/knowledgebase-interview/${kb.id}/questions`
                                                        : '/knowledgebase'
                                                }
                                                className="px-4 py-3 flex items-center justify-between gap-3 hover:bg-(--surface-sunken)/50 transition-colors"
                                            >
                                                <div className="min-w-0">
                                                    <div className="text-xs font-semibold text-(--text) truncate">
                                                        {kb.name}
                                                    </div>
                                                    <div className="text-[11px] text-(--text-muted) font-mono mt-0.5">
                                                        {kb.category || '未分类'} · {kb.questionCount} 题
                                                    </div>
                                                </div>
                                                <Badge variant={badge.variant}>{badge.label}</Badge>
                                            </Link>
                                        </li>
                                    );
                                })}
                            </ul>
                        )}
                    </Card>
                </div>
            </div>
        </div>
    );
}
