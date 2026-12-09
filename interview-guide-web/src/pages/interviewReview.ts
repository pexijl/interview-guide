import type {AnswerItem} from '../api/history';
import {type InterviewStatsItem, isEvaluateCompleted} from './interviewHistoryStats.ts';

export type ReviewSort = 'newest' | 'score_desc' | 'score_asc';
export type ReviewViewMode = 'grid' | 'table';
export type QuestionReviewFilter = 'all' | 'weak' | 'strong';

export interface ReviewInsightMetrics {
    bestScore: number | null;
    latestScore: number | null;
    latestDelta: number | null;
    textCount: number;
    voiceCount: number;
    evaluatingCount: number;
    resumableCount: number;
    tierCounts: {
        excellent: number; // >= 85
        good: number;      // 70..84
        needsWork: number; // < 70
    };
}

export interface ReviewItemBase extends InterviewStatsItem {
    id: string;
    type: 'text' | 'voice';
    createdAt: string;
}

function toMs(value?: string | null): number {
    if (!value) return 0;
    const ms = new Date(value).getTime();
    return Number.isNaN(ms) ? 0 : ms;
}

export function computeReviewInsights<T extends ReviewItemBase>(
    items: readonly T[]
): ReviewInsightMetrics {
    let textCount = 0;
    let voiceCount = 0;
    let evaluatingCount = 0;
    let resumableCount = 0;
    let bestScore: number | null = null;

    const tierCounts = {
        excellent: 0,
        good: 0,
        needsWork: 0,
    };

    const scoredDesc = [...items]
        .filter((item) => isEvaluateCompleted(item) && typeof item.overallScore === 'number')
        .sort((a, b) => toMs(b.createdAt) - toMs(a.createdAt));

    for (const item of items) {
        if (item.type === 'text') textCount++;
        else voiceCount++;

        if (item.evaluateStatus === 'PENDING' || item.evaluateStatus === 'PROCESSING') {
            evaluatingCount++;
        }

        const isLiveVoice = item.type === 'voice' && (item.status === 'IN_PROGRESS' || item.status === 'PAUSED');
        const isLiveText =
            item.type === 'text'
            && !isEvaluateCompleted(item)
            && (item.status === 'IN_PROGRESS' || item.status === 'PAUSED' || item.status === 'CREATED');
        if (isLiveVoice || isLiveText) {
            resumableCount++;
        }

        if (isEvaluateCompleted(item) && typeof item.overallScore === 'number') {
            const score = item.overallScore;
            if (bestScore === null || score > bestScore) {
                bestScore = score;
            }
            if (score >= 85) tierCounts.excellent++;
            else if (score >= 70) tierCounts.good++;
            else tierCounts.needsWork++;
        }
    }

    const latestScore = scoredDesc[0]?.overallScore ?? null;
    const previousScore = scoredDesc[1]?.overallScore ?? null;
    const latestDelta =
        latestScore !== null && previousScore !== null ? latestScore - previousScore : null;

    return {
        bestScore,
        latestScore,
        latestDelta,
        textCount,
        voiceCount,
        evaluatingCount,
        resumableCount,
        tierCounts,
    };
}

export function sortReviewItems<T extends ReviewItemBase>(
    items: readonly T[],
    sort: ReviewSort
): T[] {
    return [...items].sort((a, b) => {
        if (sort === 'score_desc') {
            const sa = isEvaluateCompleted(a) && typeof a.overallScore === 'number' ? a.overallScore : -1;
            const sb = isEvaluateCompleted(b) && typeof b.overallScore === 'number' ? b.overallScore : -1;
            if (sb !== sa) return sb - sa;
        } else if (sort === 'score_asc') {
            const sa =
                isEvaluateCompleted(a) && typeof a.overallScore === 'number'
                    ? a.overallScore
                    : Number.POSITIVE_INFINITY;
            const sb =
                isEvaluateCompleted(b) && typeof b.overallScore === 'number'
                    ? b.overallScore
                    : Number.POSITIVE_INFINITY;
            if (sa !== sb) return sa - sb;
        }
        return toMs(b.createdAt) - toMs(a.createdAt);
    });
}

export function summarizeAnswerReview(answers: readonly AnswerItem[]): {
    total: number;
    weakCount: number;
    strongCount: number;
    averageQuestionScore: number | null;
} {
    if (answers.length === 0) {
        return {total: 0, weakCount: 0, strongCount: 0, averageQuestionScore: null};
    }

    let weakCount = 0;
    let strongCount = 0;
    let sum = 0;

    for (const ans of answers) {
        const s = typeof ans.score === 'number' ? ans.score : 0;
        sum += s;
        if (s < 70) weakCount++;
        if (s >= 85) strongCount++;
    }

    return {
        total: answers.length,
        weakCount,
        strongCount,
        averageQuestionScore: Math.round(sum / answers.length),
    };
}

export function filterAnswersForReview(
    answers: readonly AnswerItem[],
    filter: QuestionReviewFilter
): AnswerItem[] {
    if (filter === 'weak') return answers.filter((a) => (a.score ?? 0) < 70);
    if (filter === 'strong') return answers.filter((a) => (a.score ?? 0) >= 85);
    return [...answers];
}
