import type {AnalysisItem, ResumeListItem} from '../api/history';

export type DiagnosisFilter = 'all' | 'completed' | 'analyzing' | 'failed';
export type DiagnosisSort = 'newest' | 'score_desc' | 'score_asc' | 'interviews_desc';
export type DiagnosisViewMode = 'grid' | 'table';
export type NormalizedDiagnosisState = 'COMPLETED' | 'ANALYZING' | 'FAILED' | 'PENDING';

export interface DiagnosisSummaryStats {
    totalCount: number;
    completedCount: number;
    analyzingCount: number;
    failedCount: number;
    pendingCount: number;
    bestScore: number | null;
    bestResumeName: string | null;
    averageScore: number | null;
    totalInterviewCount: number;
    tierCounts: {
        excellent: number;
        good: number;
        needsWork: number;
    };
}

export interface DimensionBreakdownItem {
    key: string;
    label: string;
    score: number;
    maxScore: number;
    percentage: number;
}

export function getNormalizedDiagnosisState(
    item: Pick<ResumeListItem, 'analyzeStatus' | 'latestScore'>
): NormalizedDiagnosisState {
    if (item.analyzeStatus === 'FAILED') return 'FAILED';
    if (item.analyzeStatus === 'PENDING' || item.analyzeStatus === 'PROCESSING') {
        return 'ANALYZING';
    }
    if (item.analyzeStatus === 'COMPLETED' || typeof item.latestScore === 'number') {
        return 'COMPLETED';
    }
    return 'PENDING';
}

export function formatFileSize(bytes: number | null | undefined): string {
    if (bytes == null || Number.isNaN(bytes) || bytes <= 0) return '—';
    if (bytes < 1024) return `${bytes} B`;
    if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1).replace(/\.0$/, '')} KB`;
    return `${(bytes / (1024 * 1024)).toFixed(2).replace(/\.00$/, '')} MB`;
}

export function extractFileExtension(filename: string): string {
    const trimmed = filename.trim();
    const dotIndex = trimmed.lastIndexOf('.');
    if (dotIndex <= 0 || dotIndex === trimmed.length - 1) return 'FILE';
    return trimmed.slice(dotIndex + 1).toUpperCase();
}

export function computeDiagnosisSummary(resumes: ResumeListItem[]): DiagnosisSummaryStats {
    let completedCount = 0;
    let analyzingCount = 0;
    let failedCount = 0;
    let pendingCount = 0;
    let totalInterviewCount = 0;
    let bestScore: number | null = null;
    let bestResumeName: string | null = null;
    let scoreSum = 0;
    let scoredCount = 0;

    const tierCounts = {
        excellent: 0,
        good: 0,
        needsWork: 0,
    };

    for (const resume of resumes) {
        totalInterviewCount += Math.max(0, resume.interviewCount || 0);
        const state = getNormalizedDiagnosisState(resume);

        if (state === 'COMPLETED') completedCount++;
        else if (state === 'ANALYZING') analyzingCount++;
        else if (state === 'FAILED') failedCount++;
        else pendingCount++;

        if (typeof resume.latestScore === 'number' && !Number.isNaN(resume.latestScore)) {
            const score = resume.latestScore;
            scoreSum += score;
            scoredCount++;

            if (bestScore === null || score > bestScore) {
                bestScore = score;
                bestResumeName = resume.filename;
            }

            if (score >= 85) tierCounts.excellent++;
            else if (score >= 70) tierCounts.good++;
            else tierCounts.needsWork++;
        }
    }

    return {
        totalCount: resumes.length,
        completedCount,
        analyzingCount,
        failedCount,
        pendingCount,
        bestScore,
        bestResumeName,
        averageScore: scoredCount > 0 ? Math.round(scoreSum / scoredCount) : null,
        totalInterviewCount,
        tierCounts,
    };
}

function toMs(dateStr?: string): number {
    if (!dateStr) return 0;
    const ms = new Date(dateStr).getTime();
    return Number.isNaN(ms) ? 0 : ms;
}

export function filterAndSortResumes(
    resumes: ResumeListItem[],
    options: {
        searchTerm: string;
        filter: DiagnosisFilter;
        sort: DiagnosisSort;
    }
): ResumeListItem[] {
    const query = options.searchTerm.trim().toLowerCase();

    const filtered = resumes.filter((item) => {
        if (query && !item.filename.toLowerCase().includes(query)) {
            return false;
        }
        const state = getNormalizedDiagnosisState(item);
        if (options.filter === 'completed') return state === 'COMPLETED';
        if (options.filter === 'analyzing') return state === 'ANALYZING' || state === 'PENDING';
        if (options.filter === 'failed') return state === 'FAILED';
        return true;
    });

    return [...filtered].sort((a, b) => {
        if (options.sort === 'score_desc') {
            const sa = typeof a.latestScore === 'number' ? a.latestScore : -1;
            const sb = typeof b.latestScore === 'number' ? b.latestScore : -1;
            if (sb !== sa) return sb - sa;
        } else if (options.sort === 'score_asc') {
            const sa = typeof a.latestScore === 'number' ? a.latestScore : Number.POSITIVE_INFINITY;
            const sb = typeof b.latestScore === 'number' ? b.latestScore : Number.POSITIVE_INFINITY;
            if (sa !== sb) return sa - sb;
        } else if (options.sort === 'interviews_desc') {
            const ia = a.interviewCount || 0;
            const ib = b.interviewCount || 0;
            if (ib !== ia) return ib - ia;
        }
        return toMs(b.uploadedAt) - toMs(a.uploadedAt);
    });
}

export function buildDimensionBreakdown(
    analysis: Pick<
        AnalysisItem,
        'projectScore' | 'skillMatchScore' | 'contentScore' | 'structureScore' | 'expressionScore'
    >
): {
    dimensions: DimensionBreakdownItem[];
    strongest: DimensionBreakdownItem | null;
    weakest: DimensionBreakdownItem | null;
} {
    const raw = [
        {key: 'project', label: '项目经验', score: analysis.projectScore || 0, maxScore: 40},
        {key: 'skillMatch', label: '技能匹配', score: analysis.skillMatchScore || 0, maxScore: 20},
        {key: 'content', label: '内容完整性', score: analysis.contentScore || 0, maxScore: 15},
        {key: 'structure', label: '结构清晰度', score: analysis.structureScore || 0, maxScore: 15},
        {key: 'expression', label: '表达专业性', score: analysis.expressionScore || 0, maxScore: 10},
    ];

    const dimensions: DimensionBreakdownItem[] = raw.map((item) => ({
        ...item,
        percentage:
            item.maxScore > 0
                ? Math.max(0, Math.min(100, Math.round((item.score / item.maxScore) * 100)))
                : 0,
    }));

    const sorted = [...dimensions].sort((a, b) => b.percentage - a.percentage);
    return {
        dimensions,
        strongest: sorted[0] ?? null,
        weakest: sorted[sorted.length - 1] ?? null,
    };
}
