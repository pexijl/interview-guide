import type {
    KnowledgeBaseItem,
    KnowledgeBaseStats,
    QuestionGenStatus,
    SortOption,
    VectorStatus,
} from '../api/knowledgebase.ts';

export type KnowledgeBaseViewMode = 'grid' | 'table';
export type VectorStatusFilter = 'ALL' | 'COMPLETED' | 'IN_PROGRESS' | 'FAILED';

export const UNCATEGORIZED_VALUE = '__uncategorized__';

export interface KnowledgeBaseFilters {
    query: string;
    category: string | null; // null = 全部, UNCATEGORIZED_VALUE = 未分类, 其他 = 分类名
    vectorStatus: VectorStatusFilter;
    sortBy: SortOption;
}

export interface CategorySummary {
    name: string;
    value: string;
    count: number;
}

export interface KnowledgeBaseSummary {
    totalCount: number;
    completedCount: number;
    processingCount: number;
    failedCount: number;
    readyRate: number;
    totalChunks: number;
    totalBytes: number;
    totalQuestionCount: number;
    totalAccessCount: number;
    questionReadyCount: number;
    uncategorizedCount: number;
    categories: CategorySummary[];
}

export interface FileFormatInfo {
    ext: string;
    tone: 'danger' | 'info' | 'success' | 'warning' | 'neutral';
}

export function formatBytes(bytes: number): string {
    if (!Number.isFinite(bytes) || bytes <= 0) return '0 B';
    const k = 1024;
    const units = ['B', 'KB', 'MB', 'GB'];
    const idx = Math.min(Math.floor(Math.log(bytes) / Math.log(k)), units.length - 1);
    const val = bytes / Math.pow(k, idx);
    return `${val >= 10 || idx === 0 ? val.toFixed(0) : val.toFixed(1)} ${units[idx]}`;
}

export function formatCompactDate(isoString: string | undefined | null): string {
    if (!isoString) return '--';
    const d = new Date(isoString);
    if (Number.isNaN(d.getTime())) return '--';
    const pad = (n: number) => String(n).padStart(2, '0');
    return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

export function getFileFormatInfo(
    originalFilename?: string | null,
    contentType?: string | null
): FileFormatInfo {
    const filename = (originalFilename ?? '').trim().toLowerCase();
    const mime = (contentType ?? '').trim().toLowerCase();
    const dotIndex = filename.lastIndexOf('.');
    const rawExt = dotIndex >= 0 ? filename.slice(dotIndex + 1) : '';

    if (rawExt === 'pdf' || mime.includes('pdf')) {
        return {ext: 'PDF', tone: 'danger'};
    }
    if (rawExt === 'md' || rawExt === 'markdown' || mime.includes('markdown')) {
        return {ext: 'MD', tone: 'info'};
    }
    if (rawExt === 'docx' || rawExt === 'doc' || mime.includes('word')) {
        return {ext: rawExt === 'doc' ? 'DOC' : 'DOCX', tone: 'info'};
    }
    if (rawExt === 'txt' || mime.startsWith('text/plain')) {
        return {ext: 'TXT', tone: 'neutral'};
    }
    if (rawExt === 'pptx' || rawExt === 'ppt') {
        return {ext: 'PPT', tone: 'warning'};
    }
    if (rawExt) {
        return {ext: rawExt.slice(0, 4).toUpperCase(), tone: 'neutral'};
    }
    return {ext: 'DOC', tone: 'neutral'};
}

export function isProcessingVectorStatus(status: VectorStatus): boolean {
    return status === 'PENDING' || status === 'PROCESSING';
}

export function computeKnowledgeBaseSummary(
    items: KnowledgeBaseItem[],
    stats: KnowledgeBaseStats | null,
    knownCategories: string[] = []
): KnowledgeBaseSummary {
    let completedCount = 0;
    let processingCount = 0;
    let failedCount = 0;
    let totalChunks = 0;
    let totalBytes = 0;
    let listQuestionCount = 0;
    let listAccessCount = 0;
    let questionReadyCount = 0;
    let uncategorizedCount = 0;

    const categoryCounts = new Map<string, number>();
    for (const cat of knownCategories) {
        const trimmed = cat.trim();
        if (trimmed && !categoryCounts.has(trimmed)) {
            categoryCounts.set(trimmed, 0);
        }
    }

    for (const item of items) {
        if (item.vectorStatus === 'COMPLETED') completedCount += 1;
        else if (isProcessingVectorStatus(item.vectorStatus)) processingCount += 1;
        else if (item.vectorStatus === 'FAILED') failedCount += 1;

        totalChunks += Math.max(0, item.chunkCount || 0);
        totalBytes += Math.max(0, item.fileSize || 0);
        listQuestionCount += Math.max(0, item.questionCount || 0);
        listAccessCount += Math.max(0, item.accessCount || 0);

        if (item.questionGenStatus === 'COMPLETED') {
            questionReadyCount += 1;
        }

        const cat = item.category?.trim();
        if (cat) {
            categoryCounts.set(cat, (categoryCounts.get(cat) ?? 0) + 1);
        } else {
            uncategorizedCount += 1;
        }
    }

    const totalCount = Math.max(items.length, stats?.totalCount ?? 0);
    const resolvedCompleted = items.length > 0 ? completedCount : (stats?.completedCount ?? 0);
    const resolvedProcessing = items.length > 0 ? processingCount : (stats?.processingCount ?? 0);
    const readyRate = totalCount > 0 ? Math.round((resolvedCompleted / totalCount) * 100) : 0;

    const categories: CategorySummary[] = Array.from(categoryCounts.entries())
        .filter(([, count]) => count > 0)
        .sort((a, b) => b[1] - a[1] || a[0].localeCompare(b[0], 'zh-CN'))
        .map(([name, count]) => ({name, value: name, count}));

    return {
        totalCount,
        completedCount: resolvedCompleted,
        processingCount: resolvedProcessing,
        failedCount,
        readyRate,
        totalChunks,
        totalBytes,
        totalQuestionCount: stats?.totalQuestionCount ?? listQuestionCount,
        totalAccessCount: stats?.totalAccessCount ?? listAccessCount,
        questionReadyCount,
        uncategorizedCount,
        categories,
    };
}

export function filterAndSortKnowledgeBases(
    items: KnowledgeBaseItem[],
    filters: KnowledgeBaseFilters
): KnowledgeBaseItem[] {
    const keyword = filters.query.trim().toLowerCase();

    const filtered = items.filter((item) => {
        if (filters.category === UNCATEGORIZED_VALUE) {
            if (item.category && item.category.trim().length > 0) return false;
        } else if (filters.category !== null) {
            if ((item.category?.trim() ?? '') !== filters.category) return false;
        }

        if (filters.vectorStatus === 'COMPLETED' && item.vectorStatus !== 'COMPLETED') {
            return false;
        }
        if (filters.vectorStatus === 'IN_PROGRESS' && !isProcessingVectorStatus(item.vectorStatus)) {
            return false;
        }
        if (filters.vectorStatus === 'FAILED' && item.vectorStatus !== 'FAILED') {
            return false;
        }

        if (!keyword) return true;
        const haystack = [item.name, item.originalFilename, item.category ?? '']
            .join(' ')
            .toLowerCase();
        return haystack.includes(keyword);
    });

    return filtered.sort((a, b) => {
        if (filters.sortBy === 'size') {
            return (b.fileSize || 0) - (a.fileSize || 0);
        }
        if (filters.sortBy === 'access') {
            return (b.accessCount || 0) - (a.accessCount || 0);
        }
        if (filters.sortBy === 'question') {
            return (b.questionCount || 0) - (a.questionCount || 0);
        }
        const ta = new Date(a.uploadedAt).getTime() || 0;
        const tb = new Date(b.uploadedAt).getTime() || 0;
        return tb - ta;
    });
}

export const VECTOR_STATUS_META: Record<
    VectorStatus,
    { label: string; badgeVariant: 'success' | 'info' | 'warning' | 'danger'; dotClass: string }
> = {
    COMPLETED: {
        label: '已就绪',
        badgeVariant: 'success',
        dotClass: 'bg-(--success)',
    },
    PROCESSING: {
        label: '向量化中',
        badgeVariant: 'info',
        dotClass: 'bg-(--info)',
    },
    PENDING: {
        label: '排队中',
        badgeVariant: 'warning',
        dotClass: 'bg-(--warning)',
    },
    FAILED: {
        label: '向量化失败',
        badgeVariant: 'danger',
        dotClass: 'bg-(--danger)',
    },
};

export const QUESTION_GEN_META: Record<
    QuestionGenStatus,
    { label: string; toneClass: string }
> = {
    NONE: {label: '未生成题库', toneClass: 'text-(--text-muted)'},
    QUEUED: {label: '题库排队中', toneClass: 'text-(--warning)'},
    PROCESSING: {label: '题库生成中', toneClass: 'text-(--info)'},
    COMPLETED: {label: '已生成题库', toneClass: 'text-(--success)'},
    FAILED: {label: '出题失败', toneClass: 'text-(--danger)'},
};
