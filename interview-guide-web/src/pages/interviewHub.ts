import type {TextSessionMeta} from '../api/interview';
import type {SkillDTO} from '../api/skill';
import type {SessionMeta} from '../api/voiceInterview';
import {ROUTES} from '../constants/routes.ts';

export interface HubInterviewItem {
    id: string;
    type: 'text' | 'voice';
    title: string;
    difficulty?: string;
    status: string;
    evaluateStatus?: string | null;
    overallScore: number | null;
    createdAt: string;
    sessionId?: string;
    voiceSessionId?: number;
    sourceType?: string | null;
    knowledgeBaseId?: number | null;
    totalQuestions?: number;
}

export interface HubPracticeStats {
    totalCount: number;
    textCount: number;
    voiceCount: number;
    averageScore: number | null;
}

export interface VoiceStageOptions {
    techEnabled: boolean;
    projectEnabled: boolean;
    hrEnabled: boolean;
}

function toTimestamp(value?: string | null): number {
    if (!value) return 0;
    const ms = new Date(value).getTime();
    return Number.isNaN(ms) ? 0 : ms;
}

export function resolveSkillDisplayName(skillId: string | null | undefined, skills: SkillDTO[]): string {
    if (!skillId) return '综合模拟面试';
    const matched = skills.find((s) => s.id === skillId);
    if (matched?.name) return matched.name;
    if (skillId === 'custom') return '自定义 JD 面试';
    if (skillId === 'knowledge-base') return '知识库专项面试';
    return skillId;
}

export function estimateTextDurationMinutes(questionCount: number): string {
    const min = Math.max(10, Math.round(questionCount * 2.5));
    const max = Math.max(min + 5, Math.round(questionCount * 4));
    return `${min}~${max} 分钟`;
}

export function isResumableTextSession(item: Pick<HubInterviewItem, 'type' | 'status' | 'sourceType'>): boolean {
    if (item.type !== 'text') return false;
    return item.status === 'IN_PROGRESS' || item.status === 'PAUSED' || item.status === 'CREATED';
}

export function isResumableVoiceSession(item: Pick<HubInterviewItem, 'type' | 'status'>): boolean {
    return item.type === 'voice' && item.status === 'PAUSED';
}

export function resolveHubInterviewDestination(item: HubInterviewItem): {
    path: string;
    state?: Record<string, unknown>;
} {
    if (item.type === 'voice' && item.voiceSessionId != null) {
        if (isResumableVoiceSession(item)) {
            return {
                path: '/voice-interview',
                state: {voiceSessionId: item.voiceSessionId},
            };
        }
        return {path: `/voice-interview/${item.voiceSessionId}/evaluation`};
    }

    if (item.sessionId) {
        if (item.sourceType === 'KNOWLEDGE_BASE' && item.knowledgeBaseId != null) {
            if (isResumableTextSession(item)) {
                return {path: `/knowledgebase-interview/${item.sessionId}`};
            }
            return {
                path: `/knowledgebase-interview/${item.knowledgeBaseId}/interviews/${item.sessionId}`,
            };
        }
        if (isResumableTextSession(item)) {
            return {path: ROUTES.interviewSession(item.sessionId)};
        }
        return {path: `/interviews/${item.sessionId}`};
    }

    return {path: '/interviews'};
}

export function buildHubInterviewSummary(params: {
    textSessions: TextSessionMeta[];
    voiceSessions: SessionMeta[];
    skills: SkillDTO[];
}): {
    stats: HubPracticeStats;
    resumableItem: HubInterviewItem | null;
    recentItems: HubInterviewItem[];
} {
    const {textSessions, voiceSessions, skills} = params;

    const merged: HubInterviewItem[] = [
        ...textSessions.map((s) => ({
            id: `text-${s.sessionId}`,
            type: 'text' as const,
            title:
                s.sourceType === 'KNOWLEDGE_BASE'
                    ? '知识库专项面试'
                    : resolveSkillDisplayName(s.skillId, skills),
            difficulty: s.difficulty,
            status: s.status,
            evaluateStatus: s.evaluateStatus,
            overallScore: s.overallScore,
            createdAt: s.createdAt,
            sessionId: s.sessionId,
            sourceType: s.sourceType,
            knowledgeBaseId: s.knowledgeBaseId,
            totalQuestions: s.totalQuestions,
        })),
        ...voiceSessions.map((s) => ({
            id: `voice-${s.sessionId}`,
            type: 'voice' as const,
            title: s.roleType || '实时语音面试',
            status: s.status,
            evaluateStatus: s.evaluateStatus ?? null,
            overallScore: null,
            createdAt: s.createdAt,
            voiceSessionId: s.sessionId,
        })),
    ].sort((a, b) => toTimestamp(b.createdAt) - toTimestamp(a.createdAt));

    const resumableItem =
        merged.find((item) => isResumableTextSession(item) || isResumableVoiceSession(item)) ?? null;

    const scored = textSessions
        .map((s) => s.overallScore)
        .filter((score): score is number => typeof score === 'number' && !Number.isNaN(score));
    const averageScore =
        scored.length > 0
            ? Math.round(scored.reduce((sum, score) => sum + score, 0) / scored.length)
            : null;

    return {
        stats: {
            totalCount: textSessions.length + voiceSessions.length,
            textCount: textSessions.length,
            voiceCount: voiceSessions.length,
            averageScore,
        },
        resumableItem,
        recentItems: merged,
    };
}

export function getEnabledVoiceStageLabels(stages: VoiceStageOptions): string[] {
    const labels = ['自我介绍'];
    if (stages.techEnabled) labels.push('技术考察');
    if (stages.projectEnabled) labels.push('项目深挖');
    if (stages.hrEnabled) labels.push('HR 反问');
    return labels;
}
