import type {KnowledgeBaseItem, KnowledgeBaseQuestion} from '../api/knowledgebase.ts';
import {isQuestionGenerationActive} from './questionGenerationStatus.ts';

export type SpecializedSortKey = 'time' | 'name' | 'question' | 'chunks';
export type SpecializedStageFilter = 'ALL' | 'READY' | 'GENERATING' | 'NEEDS_GEN';

export interface SpecializedFilters {
    keyword: string;
    category: string | null;
    stage: SpecializedStageFilter;
    sortKey: SpecializedSortKey;
}

export interface QuestionBankStats {
    total: number;
    draft: number;
    active: number;
    archived: number;
    stale: number;
}

export interface SpecializedOverview {
    totalKbs: number;
    readyForInterviewCount: number;
    generatingCount: number;
    needsGenerationCount: number;
    failedGenCount: number;
    totalChunks: number;
    categories: Array<{ name: string; count: number }>;
}

export const EMPTY_QUESTION_BANK_STATS: QuestionBankStats = {
    total: 0,
    draft: 0,
    active: 0,
    archived: 0,
    stale: 0,
};

export function reduceQuestionBankStats(questions: KnowledgeBaseQuestion[]): QuestionBankStats {
    return questions.reduce<QuestionBankStats>(
        (acc, q) => {
            acc.total += 1;
            if (q.status === 'DRAFT') acc.draft += 1;
            else if (q.status === 'ACTIVE') acc.active += 1;
            else if (q.status === 'ARCHIVED') acc.archived += 1;
            else if (q.status === 'STALE') acc.stale += 1;
            return acc;
        },
        {...EMPTY_QUESTION_BANK_STATS}
    );
}

export function getKnowledgeBaseStage(
    kb: KnowledgeBaseItem,
    stats?: QuestionBankStats | null
): 'GENERATING' | 'READY' | 'NEEDS_GEN' {
    if (isQuestionGenerationActive(kb.questionGenStatus)) {
        return 'GENERATING';
    }
    if (stats) {
        return stats.active > 0 ? 'READY' : 'NEEDS_GEN';
    }
    if (kb.questionGenStatus === 'COMPLETED') {
        return 'READY';
    }
    return 'NEEDS_GEN';
}

export function computeSpecializedOverview(
    items: KnowledgeBaseItem[],
    statsMap: Record<number, QuestionBankStats> = {}
): SpecializedOverview {
    let readyForInterviewCount = 0;
    let generatingCount = 0;
    let needsGenerationCount = 0;
    let failedGenCount = 0;
    let totalChunks = 0;

    const categoryMap = new Map<string, number>();

    for (const kb of items) {
        totalChunks += Math.max(0, kb.chunkCount || 0);
        if (kb.questionGenStatus === 'FAILED') {
            failedGenCount += 1;
        }

        const stage = getKnowledgeBaseStage(kb, statsMap[kb.id]);
        if (stage === 'GENERATING') generatingCount += 1;
        else if (stage === 'READY') readyForInterviewCount += 1;
        else needsGenerationCount += 1;

        const cat = kb.category?.trim();
        if (cat) {
            categoryMap.set(cat, (categoryMap.get(cat) ?? 0) + 1);
        }
    }

    const categories = Array.from(categoryMap.entries())
        .sort((a, b) => b[1] - a[1] || a[0].localeCompare(b[0], 'zh-CN'))
        .map(([name, count]) => ({name, count}));

    return {
        totalKbs: items.length,
        readyForInterviewCount,
        generatingCount,
        needsGenerationCount,
        failedGenCount,
        totalChunks,
        categories,
    };
}

export function filterAndSortSpecializedKbs(
    items: KnowledgeBaseItem[],
    filters: SpecializedFilters,
    statsMap: Record<number, QuestionBankStats> = {}
): KnowledgeBaseItem[] {
    const keyword = filters.keyword.trim().toLowerCase();

    const filtered = items.filter((kb) => {
        if (filters.category !== null && (kb.category?.trim() ?? '') !== filters.category) {
            return false;
        }

        if (filters.stage !== 'ALL') {
            const stage = getKnowledgeBaseStage(kb, statsMap[kb.id]);
            if (stage !== filters.stage) {
                return false;
            }
        }

        if (!keyword) return true;
        const haystack = [kb.name, kb.originalFilename ?? '', kb.category ?? '']
            .join(' ')
            .toLowerCase();
        return haystack.includes(keyword);
    });

    return filtered.sort((a, b) => {
        if (filters.sortKey === 'name') {
            return a.name.localeCompare(b.name, 'zh-CN');
        }
        if (filters.sortKey === 'question') {
            const countA = statsMap[a.id]?.active ?? a.questionCount ?? 0;
            const countB = statsMap[b.id]?.active ?? b.questionCount ?? 0;
            return countB - countA;
        }
        if (filters.sortKey === 'chunks') {
            return (b.chunkCount || 0) - (a.chunkCount || 0);
        }
        return (b.uploadedAt || '').localeCompare(a.uploadedAt || '');
    });
}
