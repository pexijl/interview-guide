import type {KnowledgeBaseItem, SortOption} from '../api/knowledgebase.ts';
import type {RagChatSessionListItem} from '../api/ragChat.ts';

export interface KnowledgeBaseCategoryGroup {
    name: string;
    items: KnowledgeBaseItem[];
}

export interface SessionBuckets {
    pinned: RagChatSessionListItem[];
    recent: RagChatSessionListItem[];
}

export interface SessionTimelineSection {
    id: 'pinned' | 'today' | 'week' | 'older';
    label: string;
    items: RagChatSessionListItem[];
}

export interface StarterPrompt {
    title: string;
    prompt: string;
}

export function formatRagMarkdown(text: string): string {
    if (!text) return '';
    // 按围栏代码块切分：仅对非代码块正文做轻度 Markdown 容错，绝不改写代码块内容与字面量 \n
    const segments = text.split(/(```[\s\S]*?```)/g);
    return segments
        .map((segment, index) => {
            if (index % 2 === 1) {
                return segment;
            }
            return segment
                .replace(/^(#{1,6})([^\s#\n])/gm, '$1 $2')
                .replace(/^(\s*)(\d+)\.([^\s\n])/gm, '$1$2. $3')
                .replace(/^(\s*[-*])([^\s\n-])/gm, '$1 $2')
                .replace(/\n{3,}/g, '\n\n');
        })
        .join('');
}

export function groupAndFilterKbs(
    items: KnowledgeBaseItem[],
    keyword: string,
    sortBy: SortOption
): KnowledgeBaseCategoryGroup[] {
    const trimmed = keyword.trim().toLowerCase();
    const filtered = trimmed
        ? items.filter((kb) => {
            const haystack = [kb.name, kb.originalFilename ?? '', kb.category ?? '']
                .join(' ')
                .toLowerCase();
            return haystack.includes(trimmed);
        })
        : [...items];

    filtered.sort((a, b) => {
        if (sortBy === 'size') return (b.fileSize || 0) - (a.fileSize || 0);
        if (sortBy === 'access') return (b.accessCount || 0) - (a.accessCount || 0);
        if (sortBy === 'question') return (b.questionCount || 0) - (a.questionCount || 0);
        return (b.uploadedAt || '').localeCompare(a.uploadedAt || '');
    });

    const groups = new Map<string, KnowledgeBaseItem[]>();
    for (const kb of filtered) {
        const category = kb.category?.trim() || '未分类';
        const bucket = groups.get(category);
        if (bucket) {
            bucket.push(kb);
        } else {
            groups.set(category, [kb]);
        }
    }

    const sortedNames = Array.from(groups.keys()).sort((a, b) => {
        if (a === '未分类') return 1;
        if (b === '未分类') return -1;
        const countDiff = (groups.get(b)?.length ?? 0) - (groups.get(a)?.length ?? 0);
        if (countDiff !== 0) return countDiff;
        return a.localeCompare(b, 'zh-CN');
    });

    return sortedNames.map((name) => ({
        name,
        items: groups.get(name)!,
    }));
}

export function splitAndFilterSessions(
    sessions: RagChatSessionListItem[],
    query: string
): SessionBuckets {
    const trimmed = query.trim().toLowerCase();
    const filtered = trimmed
        ? sessions.filter((session) => {
            const haystack = [
                session.title,
                ...(session.knowledgeBaseNames ?? []),
            ]
                .join(' ')
                .toLowerCase();
            return haystack.includes(trimmed);
        })
        : [...sessions];

    const byUpdatedDesc = (a: RagChatSessionListItem, b: RagChatSessionListItem) =>
        (new Date(b.updatedAt).getTime() || 0) - (new Date(a.updatedAt).getTime() || 0);

    const pinned = filtered.filter((s) => s.isPinned).sort(byUpdatedDesc);
    const recent = filtered.filter((s) => !s.isPinned).sort(byUpdatedDesc);

    return {pinned, recent};
}

export function groupSessionsByRecency(
    sessions: RagChatSessionListItem[],
    query: string,
    now: Date = new Date(),
): SessionTimelineSection[] {
    const {pinned, recent} = splitAndFilterSessions(sessions, query);
    const startOfToday = new Date(now.getFullYear(), now.getMonth(), now.getDate()).getTime();
    const sevenDaysAgo = startOfToday - 6 * 86_400_000;

    const today: RagChatSessionListItem[] = [];
    const week: RagChatSessionListItem[] = [];
    const older: RagChatSessionListItem[] = [];

    for (const session of recent) {
        const ts = new Date(session.updatedAt).getTime();
        if (Number.isNaN(ts) || ts < sevenDaysAgo) {
            older.push(session);
        } else if (ts >= startOfToday) {
            today.push(session);
        } else {
            week.push(session);
        }
    }

    const sections: SessionTimelineSection[] = [];
    if (pinned.length > 0) sections.push({id: 'pinned', label: '置顶', items: pinned});
    if (today.length > 0) sections.push({id: 'today', label: '今天', items: today});
    if (week.length > 0) sections.push({id: 'week', label: '近 7 天', items: week});
    if (older.length > 0) sections.push({id: 'older', label: '更早', items: older});
    return sections;
}

export function buildStarterPrompts(selectedKbNames: string[]): StarterPrompt[] {
    const focusLabel =
        selectedKbNames.length === 1
            ? `《${selectedKbNames[0]}》`
            : `已选的 ${selectedKbNames.length} 份资料`;

    return [
        {
            title: '核心考点提炼',
            prompt: `请梳理${focusLabel}中最常被面试官考察的 5 个核心知识点，并给出精炼记忆要点。`,
        },
        {
            title: '深度原理拆解',
            prompt: `结合真实高并发/生产场景，深入解释${focusLabel}中最具挑战性的底层机制与架构取舍。`,
        },
        {
            title: '高频连环追问',
            prompt: `如果面试官基于${focusLabel}出题，最可能提出哪 3 个连环追问？请附带高分回答思路。`,
        },
        {
            title: '考前 5 分钟速记',
            prompt: `把${focusLabel}浓缩成一份结构化的考前速记清单，包含易错概念对比与关键结论。`,
        },
    ];
}

export function formatRelativeTime(dateStr: string | undefined | null, now: Date = new Date()): string {
    if (!dateStr) return '--';
    const date = new Date(dateStr);
    if (Number.isNaN(date.getTime())) return '--';
    const diffMs = now.getTime() - date.getTime();
    const minutes = Math.floor(diffMs / 60_000);
    const hours = Math.floor(diffMs / 3_600_000);
    const days = Math.floor(diffMs / 86_400_000);

    if (minutes < 1) return '刚刚';
    if (minutes < 60) return `${minutes} 分钟前`;
    if (hours < 24) return `${hours} 小时前`;
    if (days < 7) return `${days} 天前`;
    const pad = (n: number) => String(n).padStart(2, '0');
    return `${pad(date.getMonth() + 1)}-${pad(date.getDate())}`;
}
