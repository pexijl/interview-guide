import type {ResumeListItem} from '../api/history';
import type {TextSessionMeta} from '../api/interview';
import type {KnowledgeBaseItem} from '../api/knowledgebase';
import type {SkillDTO} from '../api/skill';
import type {SessionMeta} from '../api/voiceInterview';
import type {InterviewSchedule} from '../types/interviewSchedule';

export interface HomeRecentInterview {
    id: string;
    type: 'text' | 'voice';
    title: string;
    status: string;
    evaluateStatus?: string | null;
    overallScore: number | null;
    createdAt: string;
    sessionId?: string;
    voiceSessionId?: number;
    sourceType?: string | null;
    knowledgeBaseId?: number | null;
}

export interface HomeMetrics {
    resumeCount: number;
    bestResumeScore: number | null;
    totalInterviews: number;
    textInterviewCount: number;
    voiceInterviewCount: number;
    averageInterviewScore: number | null;
    upcomingScheduleCount: number;
    nextSchedule: InterviewSchedule | null;
    knowledgeBaseCount: number;
    vectorizedKnowledgeBaseCount: number;
    totalQuestionCount: number;
}

export interface OnboardingProgress {
    hasResume: boolean;
    hasInterview: boolean;
    hasKnowledgeBase: boolean;
    completedSteps: number;
    allCompleted: boolean;
}

export interface HomeDashboardData {
    metrics: HomeMetrics;
    onboarding: OnboardingProgress;
    unfinishedTextSession: TextSessionMeta | null;
    recentInterviews: HomeRecentInterview[];
    upcomingSchedules: InterviewSchedule[];
    recentResumes: ResumeListItem[];
    recentKnowledgeBases: KnowledgeBaseItem[];
}

function toTimestamp(value: string | null | undefined): number {
    if (!value) return 0;
    const ms = new Date(value).getTime();
    return Number.isNaN(ms) ? 0 : ms;
}

function resolveSkillTitle(skillId: string | null | undefined, skills: SkillDTO[]): string {
    if (!skillId) return '综合模拟面试';
    const matched = skills.find((s) => s.id === skillId);
    if (matched?.name) return matched.name;
    if (skillId === 'knowledge-base') return '知识库专项面试';
    if (skillId === 'custom') return '自定义 JD 面试';
    return skillId;
}

export function getGreetingByHour(hour: number): string {
    if (hour < 6) return '夜深了';
    if (hour < 12) return '早上好';
    if (hour < 14) return '中午好';
    if (hour < 18) return '下午好';
    return '晚上好';
}

export function formatRelativeScheduleDay(isoTime: string, now: Date = new Date()): string {
    const target = new Date(isoTime);
    if (Number.isNaN(target.getTime())) return '';

    const startOfToday = new Date(now.getFullYear(), now.getMonth(), now.getDate()).getTime();
    const startOfTarget = new Date(target.getFullYear(), target.getMonth(), target.getDate()).getTime();
    const diffDays = Math.round((startOfTarget - startOfToday) / 86_400_000);

    if (diffDays < 0) return '已过时间';
    if (diffDays === 0) return '今天';
    if (diffDays === 1) return '明天';
    if (diffDays === 2) return '后天';
    return `${diffDays} 天后`;
}

export function buildHomeDashboardData(params: {
    resumes: ResumeListItem[];
    textSessions: TextSessionMeta[];
    voiceSessions: SessionMeta[];
    schedules: InterviewSchedule[];
    knowledgeBases: KnowledgeBaseItem[];
    skills: SkillDTO[];
    now?: Date;
}): HomeDashboardData {
    const {
        resumes,
        textSessions,
        voiceSessions,
        schedules,
        knowledgeBases,
        skills,
        now = new Date(),
    } = params;

    const nowMs = now.getTime();

    // 1. 简历按上传时间倒序 & 最高诊断分
    const sortedResumes = [...resumes].sort(
        (a, b) => toTimestamp(b.uploadedAt) - toTimestamp(a.uploadedAt)
    );
    const validResumeScores = resumes
        .map((r) => r.latestScore)
        .filter((score): score is number => typeof score === 'number' && !Number.isNaN(score));
    const bestResumeScore =
        validResumeScores.length > 0 ? Math.max(...validResumeScores) : null;

    // 2. 合并文字 + 语音面试并按创建时间倒序
    const unifiedInterviews: HomeRecentInterview[] = [
        ...textSessions.map((session) => ({
            id: `text-${session.sessionId}`,
            type: 'text' as const,
            title:
                session.sourceType === 'KNOWLEDGE_BASE'
                    ? '知识库专项面试'
                    : resolveSkillTitle(session.skillId, skills),
            status: session.status,
            evaluateStatus: session.evaluateStatus,
            overallScore: session.overallScore,
            createdAt: session.createdAt,
            sessionId: session.sessionId,
            sourceType: session.sourceType,
            knowledgeBaseId: session.knowledgeBaseId,
        })),
        ...voiceSessions.map((session) => ({
            id: `voice-${session.sessionId}`,
            type: 'voice' as const,
            title: session.roleType || '实时语音面试',
            status: session.status,
            evaluateStatus: session.evaluateStatus ?? null,
            overallScore: null,
            createdAt: session.createdAt,
            voiceSessionId: session.sessionId,
        })),
    ].sort((a, b) => toTimestamp(b.createdAt) - toTimestamp(a.createdAt));

    // 查找最近一场未完成的普通文字面试（可用于一键断点续答）
    const unfinishedTextSession =
        [...textSessions]
            .filter(
                (s) =>
                    s.sourceType !== 'KNOWLEDGE_BASE'
                    && (s.status === 'IN_PROGRESS' || s.status === 'PAUSED' || s.status === 'CREATED')
            )
            .sort((a, b) => toTimestamp(b.createdAt) - toTimestamp(a.createdAt))[0] ?? null;

    const evaluatedScores = textSessions
        .map((s) => s.overallScore)
        .filter((score): score is number => typeof score === 'number' && !Number.isNaN(score));
    const averageInterviewScore =
        evaluatedScores.length > 0
            ? Math.round(evaluatedScores.reduce((sum, score) => sum + score, 0) / evaluatedScores.length)
            : null;

    // 3. 待参加的面试日程（按开始时间升序，允许提前 30 分钟内或未来）
    const upcomingSchedules = [...schedules]
        .filter((item) => item.status === 'PENDING' && toTimestamp(item.interviewTime) >= nowMs - 30 * 60_000)
        .sort((a, b) => toTimestamp(a.interviewTime) - toTimestamp(b.interviewTime));

    // 4. 知识库统计与排序
    const sortedKnowledgeBases = [...knowledgeBases].sort(
        (a, b) => toTimestamp(b.uploadedAt) - toTimestamp(a.uploadedAt)
    );
    const vectorizedKnowledgeBaseCount = knowledgeBases.filter(
        (kb) => kb.vectorStatus === 'COMPLETED'
    ).length;
    const totalQuestionCount = knowledgeBases.reduce(
        (sum, kb) => sum + (kb.questionCount || 0),
        0
    );

    // 5. 新手引导进度
    const hasResume = resumes.length > 0;
    const hasInterview = textSessions.length + voiceSessions.length > 0;
    const hasKnowledgeBase = knowledgeBases.length > 0;
    const completedSteps = [hasResume, hasInterview, hasKnowledgeBase].filter(Boolean).length;

    return {
        metrics: {
            resumeCount: resumes.length,
            bestResumeScore,
            totalInterviews: textSessions.length + voiceSessions.length,
            textInterviewCount: textSessions.length,
            voiceInterviewCount: voiceSessions.length,
            averageInterviewScore,
            upcomingScheduleCount: upcomingSchedules.length,
            nextSchedule: upcomingSchedules[0] ?? null,
            knowledgeBaseCount: knowledgeBases.length,
            vectorizedKnowledgeBaseCount,
            totalQuestionCount,
        },
        onboarding: {
            hasResume,
            hasInterview,
            hasKnowledgeBase,
            completedSteps,
            allCompleted: completedSteps === 3,
        },
        unfinishedTextSession,
        recentInterviews: unifiedInterviews.slice(0, 5),
        upcomingSchedules: upcomingSchedules.slice(0, 4),
        recentResumes: sortedResumes.slice(0, 4),
        recentKnowledgeBases: sortedKnowledgeBases.slice(0, 4),
    };
}
