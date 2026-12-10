import React, {useCallback, useEffect, useMemo, useRef, useState, useTransition} from 'react';
import ReactMarkdown from 'react-markdown';
import remarkGfm from 'remark-gfm';
import {Virtuoso, type VirtuosoHandle} from 'react-virtuoso';
import {
    ArrowLeft,
    ArrowUp,
    BookOpen,
    Check,
    ChevronDown,
    ChevronRight,
    Copy,
    Database,
    Edit3,
    History,
    Layers,
    Loader2,
    MessageSquare,
    PanelRightClose,
    PanelRightOpen,
    Pin,
    Plus,
    Search,
    Sparkles,
    Trash2,
    Upload,
    X,
} from 'lucide-react';
import {knowledgeBaseApi, type KnowledgeBaseItem, type SortOption} from '../api/knowledgebase';
import {ragChatApi, type RagChatSessionListItem} from '../api/ragChat';
import DeleteConfirmDialog from '../components/DeleteConfirmDialog';
import CodeBlock from '../components/CodeBlock';
import {Badge, Button, Input, Modal, useToast} from '../components/ui';
import {formatBytes, getFileFormatInfo} from './knowledgeBaseLibrary';
import {
    buildStarterPrompts,
    formatRagMarkdown,
    formatRelativeTime,
    groupAndFilterKbs,
    splitAndFilterSessions,
} from './knowledgeQa';

interface KnowledgeBaseQueryPageProps {
    onBack: () => void;
    onUpload: () => void;
}

interface Message {
    id?: number;
    type: 'user' | 'assistant';
    content: string;
    timestamp: Date;
}

const FORMAT_TONE_CLASS: Record<string, string> = {
    danger: 'bg-(--danger-soft) text-(--danger) border-[color-mix(in_srgb,var(--danger)_25%,transparent)]',
    info: 'bg-(--info-soft) text-(--info) border-[color-mix(in_srgb,var(--info)_25%,transparent)]',
    success: 'bg-(--success-soft) text-(--success) border-[color-mix(in_srgb,var(--success)_25%,transparent)]',
    warning: 'bg-(--warning-soft) text-(--warning) border-[color-mix(in_srgb,var(--warning)_25%,transparent)]',
    neutral: 'bg-(--surface-sunken) text-(--text-subtle) border-(--border)',
};

function formatMessageTime(date: Date): string {
    if (Number.isNaN(date.getTime())) return '';
    const pad = (n: number) => String(n).padStart(2, '0');
    return `${pad(date.getHours())}:${pad(date.getMinutes())}`;
}

export default function KnowledgeBaseQueryPage({onBack, onUpload}: KnowledgeBaseQueryPageProps) {
    const toast = useToast();

    // 知识库列表与选择
    const [knowledgeBases, setKnowledgeBases] = useState<KnowledgeBaseItem[]>([]);
    const [selectedKbIds, setSelectedKbIds] = useState<Set<number>>(new Set());
    const [loadingList, setLoadingList] = useState(true);
    const [kbKeyword, setKbKeyword] = useState('');
    const [sortBy, setSortBy] = useState<SortOption>('time');
    const [collapsedCategories, setCollapsedCategories] = useState<Set<string>>(new Set());

    // 面板与移动端抽屉状态
    const [rightPanelOpen, setRightPanelOpen] = useState(true);
    const [mobileDrawer, setMobileDrawer] = useState<'none' | 'sessions' | 'kbs'>('none');

    // 会话状态
    const [sessions, setSessions] = useState<RagChatSessionListItem[]>([]);
    const [sessionQuery, setSessionQuery] = useState('');
    const [currentSessionId, setCurrentSessionId] = useState<number | null>(null);
    const [currentSessionTitle, setCurrentSessionTitle] = useState('');
    const [loadingSessions, setLoadingSessions] = useState(false);
    const [loadingSessionDetail, setLoadingSessionDetail] = useState(false);
    const [sessionDeleteConfirm, setSessionDeleteConfirm] = useState<{ id: number; title: string } | null>(null);
    const [deletingSession, setDeletingSession] = useState(false);
    const [editingSessionTitle, setEditingSessionTitle] = useState<{ id: number; title: string } | null>(null);
    const [newSessionTitle, setNewSessionTitle] = useState('');
    const [savingTitle, setSavingTitle] = useState(false);

    // 消息与输入状态
    const [question, setQuestion] = useState('');
    const [messages, setMessages] = useState<Message[]>([]);
    const [streaming, setStreaming] = useState(false);
    const [copiedMsgIndex, setCopiedMsgIndex] = useState<number | null>(null);

    const virtuosoRef = useRef<VirtuosoHandle>(null);
    const textareaRef = useRef<HTMLTextAreaElement>(null);
    const rafRef = useRef<number | undefined>(undefined);
    const [, startTransition] = useTransition();

    const loadKnowledgeBases = useCallback(async () => {
        setLoadingList(true);
        try {
            const list = await knowledgeBaseApi.getAllKnowledgeBases('time', 'COMPLETED');
            setKnowledgeBases(list);
        } catch (err) {
            console.error('加载知识库列表失败', err);
            toast.error('加载知识库列表失败');
        } finally {
            setLoadingList(false);
        }
    }, [toast]);

    const loadSessions = useCallback(async () => {
        setLoadingSessions(true);
        try {
            const list = await ragChatApi.listSessions();
            setSessions(list);
        } catch (err) {
            console.error('加载会话列表失败', err);
        } finally {
            setLoadingSessions(false);
        }
    }, []);

    useEffect(() => {
        void loadKnowledgeBases();
        void loadSessions();
        return () => {
            if (rafRef.current) cancelAnimationFrame(rafRef.current);
        };
    }, [loadKnowledgeBases, loadSessions]);

    // 文本框自动伸缩
    useEffect(() => {
        const el = textareaRef.current;
        if (!el) return;
        el.style.height = 'auto';
        el.style.height = `${Math.min(el.scrollHeight, 160)}px`;
    }, [question]);

    const kbById = useMemo(() => {
        const map = new Map<number, KnowledgeBaseItem>();
        knowledgeBases.forEach((kb) => map.set(kb.id, kb));
        return map;
    }, [knowledgeBases]);

    const groupedKnowledgeBases = useMemo(
        () => groupAndFilterKbs(knowledgeBases, kbKeyword, sortBy),
        [knowledgeBases, kbKeyword, sortBy]
    );

    const sessionBuckets = useMemo(
        () => splitAndFilterSessions(sessions, sessionQuery),
        [sessions, sessionQuery]
    );

    const selectedKbs = useMemo(
        () =>
            Array.from(selectedKbIds)
                .map((id) => kbById.get(id))
                .filter((kb): kb is KnowledgeBaseItem => Boolean(kb)),
        [selectedKbIds, kbById]
    );

    const selectedTotalChunks = useMemo(
        () => selectedKbs.reduce((sum, kb) => sum + (kb.chunkCount || 0), 0),
        [selectedKbs]
    );

    const starterPrompts = useMemo(
        () => buildStarterPrompts(selectedKbs.map((kb) => kb.name)),
        [selectedKbs]
    );

    const syncSessionKbs = useCallback(
        async (nextIds: Set<number>) => {
            if (!currentSessionId) return;
            if (nextIds.size === 0) {
                setCurrentSessionId(null);
                setCurrentSessionTitle('');
                setMessages([]);
                return;
            }
            try {
                await ragChatApi.updateKnowledgeBases(currentSessionId, Array.from(nextIds));
                await loadSessions();
            } catch (err) {
                console.error('更新会话知识库失败', err);
                toast.error('同步对话知识库范围失败');
            }
        },
        [currentSessionId, loadSessions, toast]
    );

    const handleToggleKb = (kbId: number) => {
        if (streaming) return;
        const nextSet = new Set(selectedKbIds);
        if (nextSet.has(kbId)) {
            nextSet.delete(kbId);
        } else {
            nextSet.add(kbId);
        }
        setSelectedKbIds(nextSet);
        void syncSessionKbs(nextSet);
    };

    const handleSelectAllKbs = () => {
        if (streaming || knowledgeBases.length === 0) return;
        const allSelected = selectedKbIds.size === knowledgeBases.length;
        const nextSet = allSelected
            ? new Set<number>()
            : new Set(knowledgeBases.map((kb) => kb.id));
        setSelectedKbIds(nextSet);
        void syncSessionKbs(nextSet);
    };

    const toggleCategory = (category: string) => {
        setCollapsedCategories((prev) => {
            const next = new Set(prev);
            if (next.has(category)) next.delete(category);
            else next.add(category);
            return next;
        });
    };

    const handleNewSession = () => {
        if (streaming) return;
        setCurrentSessionId(null);
        setCurrentSessionTitle('');
        setMessages([]);
        setMobileDrawer('none');
        textareaRef.current?.focus();
    };

    const handleLoadSession = async (sessionId: number) => {
        if (streaming) return;
        setLoadingSessionDetail(true);
        try {
            const detail = await ragChatApi.getSessionDetail(sessionId);
            setCurrentSessionId(detail.id);
            setCurrentSessionTitle(detail.title);
            setSelectedKbIds(new Set(detail.knowledgeBases.map((kb) => kb.id)));
            setMessages(
                detail.messages.map((m) => ({
                    id: m.id,
                    type: m.type,
                    content: m.content,
                    timestamp: new Date(m.createdAt),
                }))
            );
            setMobileDrawer('none');
        } catch (err) {
            console.error('加载会话失败', err);
            toast.error('加载历史对话失败');
        } finally {
            setLoadingSessionDetail(false);
        }
    };

    const handleDeleteSession = async () => {
        if (!sessionDeleteConfirm) return;
        setDeletingSession(true);
        try {
            await ragChatApi.deleteSession(sessionDeleteConfirm.id);
            await loadSessions();
            if (currentSessionId === sessionDeleteConfirm.id) {
                setCurrentSessionId(null);
                setCurrentSessionTitle('');
                setMessages([]);
            }
            toast.success('对话已删除');
            setSessionDeleteConfirm(null);
        } catch (err) {
            console.error('删除会话失败', err);
            toast.error('删除对话失败');
        } finally {
            setDeletingSession(false);
        }
    };

    const handleEditSessionTitle = (sessionId: number, currentTitle: string) => {
        setEditingSessionTitle({id: sessionId, title: currentTitle});
        setNewSessionTitle(currentTitle);
    };

    const handleSaveSessionTitle = async (e?: React.FormEvent) => {
        e?.preventDefault();
        if (!editingSessionTitle || !newSessionTitle.trim()) return;
        setSavingTitle(true);
        try {
            const trimmed = newSessionTitle.trim();
            await ragChatApi.updateSessionTitle(editingSessionTitle.id, trimmed);
            await loadSessions();
            if (currentSessionId === editingSessionTitle.id) {
                setCurrentSessionTitle(trimmed);
            }
            toast.success('对话标题已更新');
            setEditingSessionTitle(null);
            setNewSessionTitle('');
        } catch (err) {
            console.error('更新会话标题失败', err);
            toast.error('更新标题失败');
        } finally {
            setSavingTitle(false);
        }
    };

    const handleTogglePin = async (sessionId: number, e: React.MouseEvent) => {
        e.stopPropagation();
        try {
            await ragChatApi.togglePin(sessionId);
            await loadSessions();
        } catch (err) {
            console.error('切换置顶状态失败', err);
            toast.error('切换置顶失败');
        }
    };

    const handleCopyMessage = async (content: string, index: number) => {
        try {
            await navigator.clipboard.writeText(content);
            setCopiedMsgIndex(index);
            toast.success('回答内容已复制');
            window.setTimeout(() => setCopiedMsgIndex(null), 1800);
        } catch {
            toast.error('复制失败，请手动复制');
        }
    };

    const handleSubmitQuestion = async (overrideText?: string) => {
        const textToSend = (overrideText ?? question).trim();
        if (!textToSend || selectedKbIds.size === 0 || streaming) return;

        if (!overrideText) setQuestion('');
        setStreaming(true);

        let sessionId = currentSessionId;
        if (!sessionId) {
            try {
                const session = await ragChatApi.createSession(Array.from(selectedKbIds));
                sessionId = session.id;
                setCurrentSessionId(sessionId);
                setCurrentSessionTitle(session.title);
            } catch (err) {
                console.error('创建会话失败', err);
                toast.error('创建知识问答会话失败，请重试');
                setStreaming(false);
                return;
            }
        }

        const userMessage: Message = {
            type: 'user',
            content: textToSend,
            timestamp: new Date(),
        };
        const assistantPlaceholder: Message = {
            type: 'assistant',
            content: '',
            timestamp: new Date(),
        };
        setMessages((prev) => [...prev, userMessage, assistantPlaceholder]);

        let fullContent = '';
        const updateAssistantMessage = (content: string) => {
            setMessages((prev) => {
                const next = [...prev];
                const lastIdx = next.length - 1;
                if (lastIdx >= 0 && next[lastIdx].type === 'assistant') {
                    next[lastIdx] = {...next[lastIdx], content};
                }
                return next;
            });
        };

        try {
            await ragChatApi.sendMessageStream(
                sessionId,
                textToSend,
                (chunk: string) => {
                    fullContent += chunk;
                    if (rafRef.current) cancelAnimationFrame(rafRef.current);
                    rafRef.current = requestAnimationFrame(() => {
                        startTransition(() => {
                            updateAssistantMessage(fullContent);
                        });
                    });
                },
                () => {
                    if (rafRef.current) cancelAnimationFrame(rafRef.current);
                    updateAssistantMessage(fullContent);
                    setStreaming(false);
                    void loadSessions();
                },
                (error: Error) => {
                    console.error('流式查询失败:', error);
                    updateAssistantMessage(fullContent || error.message || '回答失败，请稍后重试');
                    setStreaming(false);
                }
            );
        } catch (err) {
            console.error('发起流式查询失败:', err);
            updateAssistantMessage(err instanceof Error ? err.message : '回答失败，请稍后重试');
            setStreaming(false);
        }
    };

    const handleComposerKeyDown = (e: React.KeyboardEvent<HTMLTextAreaElement>) => {
        if (e.key === 'Enter' && !e.shiftKey && !e.nativeEvent.isComposing) {
            e.preventDefault();
            void handleSubmitQuestion();
        }
    };

    const renderSessionCard = (session: RagChatSessionListItem) => {
        const isActive = currentSessionId === session.id;
        return (
            <div
                key={session.id}
                onClick={() => void handleLoadSession(session.id)}
                role="button"
                tabIndex={0}
                onKeyDown={(e) => {
                    if (e.key === 'Enter' || e.key === ' ') {
                        e.preventDefault();
                        void handleLoadSession(session.id);
                    }
                }}
                className={`group rounded-xl p-2.5 border transition-all cursor-pointer ${
                    isActive
                        ? 'bg-(--surface-sunken) border-(--text)'
                        : 'bg-(--surface) border-transparent hover:bg-(--surface-sunken) hover:border-(--border)'
                }`}
            >
                <div className="flex items-start justify-between gap-1.5">
                    <div className="min-w-0 flex-1">
                        <div className="flex items-center gap-1.5">
                            {session.isPinned && (
                                <Pin className="w-3 h-3 text-(--text) fill-current shrink-0"/>
                            )}
                            <p className="text-xs font-semibold text-(--text) truncate">
                                {session.title}
                            </p>
                        </div>
                        {session.knowledgeBaseNames && session.knowledgeBaseNames.length > 0 && (
                            <div className="flex flex-wrap items-center gap-1 mt-1.5">
                                {session.knowledgeBaseNames.slice(0, 2).map((kbName) => (
                                    <span
                                        key={kbName}
                                        className="px-1.5 py-0.5 rounded bg-(--surface-sunken) border border-(--border) text-[10px] text-(--text-subtle) truncate max-w-[115px]"
                                    >
                                        {kbName}
                                    </span>
                                ))}
                                {session.knowledgeBaseNames.length > 2 && (
                                    <span className="text-[10px] font-mono text-(--text-muted)">
                                        +{session.knowledgeBaseNames.length - 2}
                                    </span>
                                )}
                            </div>
                        )}
                        <p className="text-[11px] font-mono tabular-nums text-(--text-muted) mt-1.5">
                            {session.messageCount} 条消息 · {formatRelativeTime(session.updatedAt)}
                        </p>
                    </div>

                    <div
                        className={`flex items-center gap-0.5 shrink-0 transition-opacity ${
                            isActive ? 'opacity-100' : 'opacity-0 group-hover:opacity-100 focus-within:opacity-100'
                        }`}
                    >
                        <button
                            type="button"
                            onClick={(e) => void handleTogglePin(session.id, e)}
                            aria-label={session.isPinned ? '取消置顶' : '置顶对话'}
                            title={session.isPinned ? '取消置顶' : '置顶'}
                            className="p-1 rounded-md text-(--text-muted) hover:text-(--text) hover:bg-(--surface) cursor-pointer"
                        >
                            <Pin className={`w-3.5 h-3.5 ${session.isPinned ? 'fill-current text-(--text)' : ''}`}/>
                        </button>
                        <button
                            type="button"
                            onClick={(e) => {
                                e.stopPropagation();
                                handleEditSessionTitle(session.id, session.title);
                            }}
                            aria-label="重命名对话"
                            title="重命名"
                            className="p-1 rounded-md text-(--text-muted) hover:text-(--text) hover:bg-(--surface) cursor-pointer"
                        >
                            <Edit3 className="w-3.5 h-3.5"/>
                        </button>
                        <button
                            type="button"
                            onClick={(e) => {
                                e.stopPropagation();
                                setSessionDeleteConfirm({id: session.id, title: session.title});
                            }}
                            aria-label="删除对话"
                            title="删除"
                            className="p-1 rounded-md text-(--text-muted) hover:text-(--danger) hover:bg-(--danger-soft) cursor-pointer"
                        >
                            <Trash2 className="w-3.5 h-3.5"/>
                        </button>
                    </div>
                </div>
            </div>
        );
    };

    const renderSessionsPanelContent = () => (
        <div className="flex flex-col h-full">
            <div className="p-3.5 border-b border-(--border) space-y-2.5 shrink-0">
                <div className="flex items-center justify-between gap-2">
                    <div className="flex items-center gap-1.5">
                        <History className="w-4 h-4 text-(--text)"/>
                        <h2 className="text-sm font-semibold text-(--text)">对话历史</h2>
                        <span className="font-mono text-[11px] tabular-nums text-(--text-muted)">
                            {sessions.length}
                        </span>
                    </div>
                    <Button
                        variant="primary"
                        size="sm"
                        disabled={streaming}
                        onClick={handleNewSession}
                    >
                        <Plus className="w-3.5 h-3.5"/>
                        新对话
                    </Button>
                </div>

                <div className="relative">
                    <Search
                        className="w-3.5 h-3.5 text-(--text-muted) absolute left-2.5 top-1/2 -translate-y-1/2 pointer-events-none"/>
                    <input
                        type="text"
                        value={sessionQuery}
                        onChange={(e) => setSessionQuery(e.target.value)}
                        placeholder="搜索历史对话..."
                        aria-label="搜索历史对话"
                        className="w-full h-8 pl-8 pr-7 rounded-lg text-xs bg-(--surface-sunken) border border-(--border) text-(--text) placeholder:text-(--text-muted) focus:outline-none focus:border-(--text) transition-colors"
                    />
                    {sessionQuery && (
                        <button
                            type="button"
                            onClick={() => setSessionQuery('')}
                            aria-label="清空会话搜索"
                            className="absolute right-2 top-1/2 -translate-y-1/2 text-(--text-muted) hover:text-(--text) cursor-pointer"
                        >
                            <X className="w-3 h-3"/>
                        </button>
                    )}
                </div>
            </div>

            <div className="flex-1 overflow-y-auto p-2.5 space-y-4">
                {loadingSessions ? (
                    <div className="space-y-2 animate-pulse p-1">
                        {[0, 1, 2, 3].map((i) => (
                            <div key={i} className="h-16 rounded-xl bg-(--skeleton-bg)"/>
                        ))}
                    </div>
                ) : sessionBuckets.pinned.length === 0 && sessionBuckets.recent.length === 0 ? (
                    <div className="py-10 px-3 text-center space-y-1.5">
                        <MessageSquare className="w-7 h-7 mx-auto text-(--text-disabled)"/>
                        <p className="text-xs text-(--text-muted)">
                            {sessionQuery ? '未找到匹配的历史对话' : '暂无对话记录，选择知识库即可开始'}
                        </p>
                    </div>
                ) : (
                    <>
                        {sessionBuckets.pinned.length > 0 && (
                            <div className="space-y-1.5">
                                <div
                                    className="px-1.5 text-[10px] font-semibold uppercase tracking-wider text-(--text-muted)">
                                    置顶对话
                                </div>
                                {sessionBuckets.pinned.map(renderSessionCard)}
                            </div>
                        )}
                        {sessionBuckets.recent.length > 0 && (
                            <div className="space-y-1.5">
                                {sessionBuckets.pinned.length > 0 && (
                                    <div
                                        className="px-1.5 text-[10px] font-semibold uppercase tracking-wider text-(--text-muted)">
                                        近期对话
                                    </div>
                                )}
                                {sessionBuckets.recent.map(renderSessionCard)}
                            </div>
                        )}
                    </>
                )}
            </div>
        </div>
    );

    const renderKbSelectorContent = () => (
        <div className="flex flex-col h-full">
            <div className="p-3.5 border-b border-(--border) space-y-2.5 shrink-0">
                <div className="flex items-center justify-between gap-2">
                    <div className="flex items-center gap-1.5 min-w-0">
                        <Database className="w-4 h-4 text-(--text) shrink-0"/>
                        <h2 className="text-sm font-semibold text-(--text) truncate">检索范围</h2>
                        <Badge variant="neutral" className="font-mono tabular-nums">
                            {selectedKbIds.size}/{knowledgeBases.length}
                        </Badge>
                    </div>
                    {knowledgeBases.length > 0 && (
                        <button
                            type="button"
                            onClick={handleSelectAllKbs}
                            disabled={streaming}
                            className="text-xs font-medium text-(--text-subtle) hover:text-(--text) disabled:opacity-40 cursor-pointer whitespace-nowrap"
                        >
                            {selectedKbIds.size === knowledgeBases.length ? '清空' : '全选'}
                        </button>
                    )}
                </div>

                <div className="flex items-center gap-1.5">
                    <div className="relative flex-1">
                        <Search
                            className="w-3.5 h-3.5 text-(--text-muted) absolute left-2.5 top-1/2 -translate-y-1/2 pointer-events-none"/>
                        <input
                            type="text"
                            value={kbKeyword}
                            onChange={(e) => setKbKeyword(e.target.value)}
                            placeholder="筛选知识库..."
                            aria-label="筛选知识库"
                            className="w-full h-8 pl-8 pr-6 rounded-lg text-xs bg-(--surface-sunken) border border-(--border) text-(--text) placeholder:text-(--text-muted) focus:outline-none focus:border-(--text) transition-colors"
                        />
                        {kbKeyword && (
                            <button
                                type="button"
                                onClick={() => setKbKeyword('')}
                                aria-label="清空知识库搜索"
                                className="absolute right-2 top-1/2 -translate-y-1/2 text-(--text-muted) hover:text-(--text) cursor-pointer"
                            >
                                <X className="w-3 h-3"/>
                            </button>
                        )}
                    </div>
                    <select
                        value={sortBy}
                        onChange={(e) => setSortBy(e.target.value as SortOption)}
                        aria-label="知识库排序"
                        className="h-8 px-2 rounded-lg text-xs bg-(--surface-sunken) border border-(--border) text-(--text-subtle) focus:outline-none cursor-pointer"
                    >
                        <option value="time">最新</option>
                        <option value="question">常问</option>
                        <option value="access">热门</option>
                        <option value="size">体积</option>
                    </select>
                </div>
            </div>

            <div className="flex-1 overflow-y-auto p-2.5 space-y-2.5">
                {loadingList ? (
                    <div className="space-y-2 animate-pulse p-1">
                        {[0, 1, 2, 3].map((i) => (
                            <div key={i} className="h-14 rounded-xl bg-(--skeleton-bg)"/>
                        ))}
                    </div>
                ) : knowledgeBases.length === 0 ? (
                    <div className="py-10 px-3 text-center space-y-3">
                        <Database className="w-7 h-7 mx-auto text-(--text-disabled)"/>
                        <p className="text-xs text-(--text-muted)">暂无已就绪的知识库文档</p>
                        <Button variant="primary" size="sm" onClick={onUpload}>
                            <Upload className="w-3.5 h-3.5"/>
                            立即上传
                        </Button>
                    </div>
                ) : groupedKnowledgeBases.length === 0 ? (
                    <div className="py-10 px-3 text-center space-y-2">
                        <p className="text-xs text-(--text-muted)">没有匹配的知识库</p>
                        <button
                            type="button"
                            onClick={() => setKbKeyword('')}
                            className="text-xs font-medium text-(--text) underline underline-offset-4 cursor-pointer"
                        >
                            清空筛选
                        </button>
                    </div>
                ) : (
                    groupedKnowledgeBases.map((group) => {
                        const isExpanded = !collapsedCategories.has(group.name);
                        const selectedInGroup = group.items.filter((item) => selectedKbIds.has(item.id)).length;
                        return (
                            <div
                                key={group.name}
                                className="rounded-xl border border-(--border) bg-(--surface) overflow-hidden"
                            >
                                <button
                                    type="button"
                                    onClick={() => toggleCategory(group.name)}
                                    className="w-full flex items-center justify-between px-3 py-2 bg-(--surface-sunken) hover:opacity-90 transition-opacity cursor-pointer"
                                >
                                    <div className="flex items-center gap-1.5 min-w-0">
                                        {isExpanded ? (
                                            <ChevronDown className="w-3.5 h-3.5 text-(--text-muted) shrink-0"/>
                                        ) : (
                                            <ChevronRight className="w-3.5 h-3.5 text-(--text-muted) shrink-0"/>
                                        )}
                                        <span className="text-xs font-semibold text-(--text) truncate">
                                            {group.name}
                                        </span>
                                    </div>
                                    <span className="font-mono text-[11px] tabular-nums text-(--text-muted)">
                                        {selectedInGroup > 0 ? `${selectedInGroup}/` : ''}
                                        {group.items.length}
                                    </span>
                                </button>

                                {isExpanded && (
                                    <div className="p-1.5 space-y-1">
                                        {group.items.map((kb) => {
                                            const checked = selectedKbIds.has(kb.id);
                                            const formatInfo = getFileFormatInfo(kb.originalFilename, kb.contentType);
                                            return (
                                                <button
                                                    key={kb.id}
                                                    type="button"
                                                    disabled={streaming}
                                                    onClick={() => handleToggleKb(kb.id)}
                                                    className={`w-full text-left p-2 rounded-lg border transition-all flex items-start gap-2 cursor-pointer disabled:opacity-60 ${
                                                        checked
                                                            ? 'border-(--text) bg-(--surface-sunken)'
                                                            : 'border-transparent hover:bg-(--surface-sunken)'
                                                    }`}
                                                >
                                                    <span
                                                        className={`mt-0.5 w-4 h-4 rounded flex items-center justify-center shrink-0 border transition-colors ${
                                                            checked
                                                                ? 'bg-(--primary) border-(--primary) text-(--on-primary)'
                                                                : 'border-(--border-color-strong) bg-(--surface)'
                                                        }`}
                                                    >
                                                        {checked && <Check className="w-3 h-3"/>}
                                                    </span>
                                                    <div className="min-w-0 flex-1">
                                                        <div className="flex items-center gap-1.5">
                                                            <span
                                                                className={`px-1 py-0.2 rounded text-[9px] font-mono font-bold border shrink-0 ${FORMAT_TONE_CLASS[formatInfo.tone]}`}
                                                            >
                                                                {formatInfo.ext}
                                                            </span>
                                                            <span
                                                                className="text-xs font-medium text-(--text) truncate">
                                                                {kb.name}
                                                            </span>
                                                        </div>
                                                        <div
                                                            className="flex items-center gap-2 mt-1 text-[10px] font-mono tabular-nums text-(--text-muted)">
                                                            <span>{kb.chunkCount > 0 ? `${kb.chunkCount} 切片` : '已索引'}</span>
                                                            <span>·</span>
                                                            <span>{formatBytes(kb.fileSize)}</span>
                                                        </div>
                                                    </div>
                                                </button>
                                            );
                                        })}
                                    </div>
                                )}
                            </div>
                        );
                    })
                )}
            </div>
        </div>
    );

    const activeChatTitle =
        currentSessionTitle ||
        (selectedKbs.length === 1
            ? selectedKbs[0].name
            : selectedKbs.length > 1
                ? `${selectedKbs.length} 份资料联合问答`
                : '新建知识问答');

    return (
        <div
            className="max-w-7xl mx-auto flex flex-col gap-4 h-[calc(100dvh-6.5rem)] lg:h-[calc(100dvh-4rem)] min-h-[560px]">
            {/* 顶部精简页头 */}
            <header className="flex flex-col sm:flex-row sm:items-center justify-between gap-3 shrink-0">
                <div className="min-w-0">
                    <div
                        className="inline-flex items-center gap-2 text-[11px] font-mono font-semibold uppercase tracking-[0.14em] text-(--text-muted)">
                        <MessageSquare className="w-3.5 h-3.5"/>
                        <span>Knowledge Q&amp;A</span>
                    </div>
                    <div className="flex flex-wrap items-baseline gap-x-3 gap-y-0.5">
                        <h1 className="text-2xl font-bold tracking-tight text-(--text)">知识问答</h1>
                        <p className="text-xs sm:text-sm text-(--text-subtle) truncate">
                            {knowledgeBases.length > 0
                                ? `已就绪 ${knowledgeBases.length} 份知识库 · 多文档联合 RAG 检索与流式问答`
                                : '基于个人知识库进行精准 RAG 检索与流式问答'}
                        </p>
                    </div>
                </div>

                <div className="flex flex-wrap items-center gap-2 shrink-0">
                    {/* 移动端/中屏抽屉入口 */}
                    <Button
                        variant="secondary"
                        size="sm"
                        className="lg:hidden"
                        onClick={() => setMobileDrawer('sessions')}
                    >
                        <History className="w-3.5 h-3.5"/>
                        历史
                        <span className="font-mono text-[11px] tabular-nums opacity-75">
                            {sessions.length}
                        </span>
                    </Button>
                    <Button
                        variant="secondary"
                        size="sm"
                        className="xl:hidden"
                        onClick={() => setMobileDrawer('kbs')}
                    >
                        <Database className="w-3.5 h-3.5"/>
                        检索范围
                        <span className="font-mono text-[11px] tabular-nums opacity-75">
                            {selectedKbIds.size}
                        </span>
                    </Button>

                    {/* 桌面端切换右侧知识库栏 */}
                    <button
                        type="button"
                        onClick={() => setRightPanelOpen((prev) => !prev)}
                        title={rightPanelOpen ? '收起检索范围面板' : '展开检索范围面板'}
                        aria-label={rightPanelOpen ? '收起检索范围面板' : '展开检索范围面板'}
                        className="hidden xl:inline-flex items-center gap-1.5 h-8 px-3 rounded-full border border-(--border) bg-(--surface) text-xs font-medium text-(--text-subtle) hover:text-(--text) hover:bg-(--surface-sunken) transition-colors cursor-pointer"
                    >
                        {rightPanelOpen ? (
                            <>
                                <PanelRightClose className="w-3.5 h-3.5"/>
                                收起范围
                            </>
                        ) : (
                            <>
                                <PanelRightOpen className="w-3.5 h-3.5"/>
                                检索范围 ({selectedKbIds.size})
                            </>
                        )}
                    </button>

                    <Button variant="secondary" size="sm" onClick={onUpload}>
                        <Upload className="w-3.5 h-3.5"/>
                        上传文档
                    </Button>
                    <Button variant="ghost" size="sm" onClick={onBack}>
                        <ArrowLeft className="w-3.5 h-3.5"/>
                        知识库
                    </Button>
                </div>
            </header>

            {/* 三栏主工作台 */}
            <div className="flex gap-4 flex-1 min-h-0">
                {/* 左侧：桌面端会话历史 */}
                <aside
                    className="hidden lg:flex w-64 shrink-0 rounded-(--radius-lg) border border-(--border) bg-(--surface) shadow-(--shadow-sm) overflow-hidden flex-col">
                    {renderSessionsPanelContent()}
                </aside>

                {/* 中间：RAG 对话主舞台 */}
                <section
                    className="flex-1 min-w-0 rounded-(--radius-lg) border border-(--border) bg-(--surface) shadow-(--shadow-sm) flex flex-col overflow-hidden">
                    {/* 会话顶条 */}
                    <div className="px-4 sm:px-5 py-3 border-b border-(--border) flex flex-col gap-2 shrink-0">
                        <div className="flex items-center justify-between gap-2">
                            <div className="flex items-center gap-2 min-w-0">
                                <h2 className="text-sm sm:text-base font-semibold text-(--text) truncate">
                                    {activeChatTitle}
                                </h2>
                                {currentSessionId && (
                                    <button
                                        type="button"
                                        onClick={() => handleEditSessionTitle(currentSessionId, activeChatTitle)}
                                        aria-label="编辑当前对话标题"
                                        title="重命名对话"
                                        className="p-1 rounded-md text-(--text-muted) hover:text-(--text) hover:bg-(--surface-sunken) cursor-pointer shrink-0"
                                    >
                                        <Edit3 className="w-3.5 h-3.5"/>
                                    </button>
                                )}
                            </div>
                            {selectedTotalChunks > 0 && (
                                <span
                                    className="hidden sm:inline-flex items-center gap-1 text-[11px] font-mono tabular-nums text-(--text-muted) shrink-0">
                                    <Layers className="w-3 h-3"/>
                                    {selectedTotalChunks.toLocaleString()} 切片检索中
                                </span>
                            )}
                        </div>

                        {selectedKbs.length > 0 && (
                            <div className="flex flex-wrap items-center gap-1.5">
                                {selectedKbs.map((kb) => (
                                    <span
                                        key={kb.id}
                                        className="inline-flex items-center gap-1 pl-2.5 pr-1.5 py-0.5 rounded-full text-xs bg-(--surface-sunken) border border-(--border) text-(--text-subtle) max-w-[220px]"
                                    >
                                        <BookOpen className="w-3 h-3 text-(--text-muted) shrink-0"/>
                                        <span className="truncate">{kb.name}</span>
                                        {!streaming && (
                                            <button
                                                type="button"
                                                onClick={() => handleToggleKb(kb.id)}
                                                aria-label={`移除 ${kb.name}`}
                                                className="p-0.5 rounded-full text-(--text-muted) hover:text-(--text) hover:bg-(--surface) cursor-pointer"
                                            >
                                                <X className="w-3 h-3"/>
                                            </button>
                                        )}
                                    </span>
                                ))}
                            </div>
                        )}
                    </div>

                    {/* 消息内容区 */}
                    <div className="flex-1 min-h-0 relative">
                        {loadingSessionDetail ? (
                            <div className="h-full flex items-center justify-center text-(--text-muted) gap-2 text-sm">
                                <Loader2 className="w-4 h-4 animate-spin"/>
                                正在加载对话记录...
                            </div>
                        ) : selectedKbIds.size === 0 ? (
                            /* 未选择知识库引导 */
                            <div className="h-full overflow-y-auto p-6 flex items-center justify-center">
                                <div className="max-w-lg w-full text-center space-y-5">
                                    <div
                                        className="w-12 h-12 mx-auto rounded-2xl bg-(--surface-sunken) border border-(--border) flex items-center justify-center text-(--text)">
                                        <Sparkles className="w-6 h-6"/>
                                    </div>
                                    <div className="space-y-1.5">
                                        <h3 className="text-lg font-bold text-(--text)">
                                            先挂载要检索的知识库文档
                                        </h3>
                                        <p className="text-xs sm:text-sm text-(--text-subtle) leading-relaxed">
                                            支持同时勾选多份学习资料进行联合语义检索，AI 将严格基于原文切片为你解答并整理重点。
                                        </p>
                                    </div>

                                    {knowledgeBases.length > 0 ? (
                                        <>
                                            <div className="flex flex-wrap items-center justify-center gap-2">
                                                {knowledgeBases.slice(0, 6).map((kb) => (
                                                    <button
                                                        key={kb.id}
                                                        type="button"
                                                        onClick={() => handleToggleKb(kb.id)}
                                                        className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-full text-xs font-medium bg-(--surface) border border-(--border) text-(--text-subtle) hover:text-(--text) hover:border-(--text) hover:bg-(--surface-sunken) transition-colors cursor-pointer"
                                                    >
                                                        <Plus className="w-3.5 h-3.5"/>
                                                        <span className="truncate max-w-[180px]">{kb.name}</span>
                                                    </button>
                                                ))}
                                            </div>
                                            <div className="pt-1">
                                                <Button variant="ai" onClick={handleSelectAllKbs}>
                                                    <Sparkles className="w-4 h-4"/>
                                                    全选全部 {knowledgeBases.length} 份知识库开始问答
                                                </Button>
                                            </div>
                                        </>
                                    ) : (
                                        <div>
                                            <Button variant="ai" onClick={onUpload}>
                                                <Upload className="w-4 h-4"/>
                                                上传第一份知识库文档
                                            </Button>
                                        </div>
                                    )}
                                </div>
                            </div>
                        ) : messages.length === 0 ? (
                            /* 已选知识库，欢迎态 + 快捷提问卡片 */
                            <div className="h-full overflow-y-auto p-5 sm:p-8 flex items-center justify-center">
                                <div className="max-w-2xl w-full space-y-6">
                                    <div className="text-center space-y-2">
                                        <Badge variant="ai">
                                            <Sparkles className="w-3.5 h-3.5"/>
                                            RAG 检索已就绪
                                        </Badge>
                                        <h3 className="text-lg sm:text-xl font-bold text-(--text) tracking-tight">
                                            想从这些资料里深挖什么？
                                        </h3>
                                        <p className="text-xs sm:text-sm text-(--text-subtle) text-balance">
                                            当前已挂载 {selectedKbs.length} 份文档
                                            {selectedTotalChunks > 0 ? `（共 ${selectedTotalChunks.toLocaleString()} 个向量切片）` : ''}
                                            ，点选下方建议或直接在底部提问
                                        </p>
                                    </div>

                                    <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
                                        {starterPrompts.map((item) => (
                                            <button
                                                key={item.title}
                                                type="button"
                                                onClick={() => void handleSubmitQuestion(item.prompt)}
                                                className="text-left p-4 rounded-xl border border-(--border) bg-(--surface) hover:border-(--text) hover:bg-(--surface-sunken) transition-all space-y-1.5 cursor-pointer group"
                                            >
                                                <div className="flex items-center justify-between gap-2">
                                                    <span className="text-xs font-semibold text-(--text)">
                                                        {item.title}
                                                    </span>
                                                    <ArrowUp
                                                        className="w-3.5 h-3.5 text-(--text-muted) rotate-45 group-hover:text-(--text) transition-colors"/>
                                                </div>
                                                <p className="text-xs text-(--text-subtle) line-clamp-2 leading-relaxed">
                                                    {item.prompt}
                                                </p>
                                            </button>
                                        ))}
                                    </div>
                                </div>
                            </div>
                        ) : (
                            /* 虚拟滚动消息流 */
                            <Virtuoso
                                ref={virtuosoRef}
                                data={messages}
                                initialTopMostItemIndex={Math.max(0, messages.length - 1)}
                                followOutput="smooth"
                                className="h-full w-full"
                                itemContent={(index, msg) => {
                                    const isStreamingLast = streaming && index === messages.length - 1;
                                    return (
                                        <div className="px-4 sm:px-5 pb-4 first:pt-5">
                                            {msg.type === 'user' ? (
                                                <div className="flex justify-end">
                                                    <div className="max-w-[85%] sm:max-w-[78%] space-y-1">
                                                        <div
                                                            className="rounded-2xl rounded-tr-sm px-4 py-3 bg-(--primary) text-(--on-primary) shadow-(--shadow-xs)">
                                                            <p className="whitespace-pre-wrap leading-relaxed text-sm">
                                                                {msg.content}
                                                            </p>
                                                        </div>
                                                        <div
                                                            className="text-right font-mono text-[10px] text-(--text-muted) tabular-nums pr-1">
                                                            {formatMessageTime(msg.timestamp)}
                                                        </div>
                                                    </div>
                                                </div>
                                            ) : (
                                                <div className="flex items-start gap-3">
                                                    <div
                                                        className="w-7 h-7 rounded-lg flex items-center justify-center text-white shrink-0 mt-0.5 shadow-(--shadow-xs)"
                                                        style={{background: 'var(--gradient-ai)'}}
                                                    >
                                                        <Sparkles className="w-3.5 h-3.5"/>
                                                    </div>
                                                    <div className="min-w-0 flex-1 max-w-[90%] space-y-1.5">
                                                        <div
                                                            className="rounded-2xl rounded-tl-sm px-4 py-3.5 border border-(--border) bg-(--surface-sunken) text-(--text)">
                                                            {msg.content ? (
                                                                <div
                                                                    className="text-sm leading-relaxed space-y-2.5 break-words">
                                                                    <ReactMarkdown
                                                                        remarkPlugins={[remarkGfm]}
                                                                        components={{
                                                                            h1: ({children}) => (
                                                                                <h1 className="text-base font-bold text-(--text) mt-3 mb-1.5">{children}</h1>
                                                                            ),
                                                                            h2: ({children}) => (
                                                                                <h2 className="text-sm font-bold text-(--text) mt-3 mb-1">{children}</h2>
                                                                            ),
                                                                            h3: ({children}) => (
                                                                                <h3 className="text-sm font-semibold text-(--text) mt-2.5 mb-1">{children}</h3>
                                                                            ),
                                                                            p: ({children}) => (
                                                                                <p className="text-sm text-(--text) leading-relaxed">{children}</p>
                                                                            ),
                                                                            ul: ({children}) => (
                                                                                <ul className="list-disc pl-5 space-y-1 text-sm text-(--text)">{children}</ul>
                                                                            ),
                                                                            ol: ({children}) => (
                                                                                <ol className="list-decimal pl-5 space-y-1 text-sm text-(--text)">{children}</ol>
                                                                            ),
                                                                            li: ({children}) => (
                                                                                <li className="leading-relaxed">{children}</li>
                                                                            ),
                                                                            strong: ({children}) => (
                                                                                <strong
                                                                                    className="font-semibold text-(--text)">{children}</strong>
                                                                            ),
                                                                            blockquote: ({children}) => (
                                                                                <blockquote
                                                                                    className="border-l-2 border-(--border-color-strong) pl-3 text-(--text-subtle) italic my-2">
                                                                                    {children}
                                                                                </blockquote>
                                                                            ),
                                                                            a: ({href, children}) => (
                                                                                <a
                                                                                    href={href}
                                                                                    target="_blank"
                                                                                    rel="noopener noreferrer"
                                                                                    className="text-(--info) underline underline-offset-2"
                                                                                >
                                                                                    {children}
                                                                                </a>
                                                                            ),
                                                                            table: ({children}) => (
                                                                                <div className="overflow-x-auto my-2">
                                                                                    <table
                                                                                        className="w-full text-xs border-collapse border border-(--border)">
                                                                                        {children}
                                                                                    </table>
                                                                                </div>
                                                                            ),
                                                                            th: ({children}) => (
                                                                                <th className="border border-(--border) bg-(--surface) px-2.5 py-1.5 text-left font-semibold text-(--text)">
                                                                                    {children}
                                                                                </th>
                                                                            ),
                                                                            td: ({children}) => (
                                                                                <td className="border border-(--border) px-2.5 py-1.5 text-(--text-subtle)">
                                                                                    {children}
                                                                                </td>
                                                                            ),
                                                                            code: ({className, children}) => {
                                                                                const match = /language-(\w+)/.exec(className || '');
                                                                                if (!match) {
                                                                                    return (
                                                                                        <code
                                                                                            className="px-1.5 py-0.5 rounded-md bg-(--surface) border border-(--border) font-mono text-xs text-(--text)">
                                                                                            {children}
                                                                                        </code>
                                                                                    );
                                                                                }
                                                                                return (
                                                                                    <CodeBlock language={match[1]}>
                                                                                        {String(children).replace(/\n$/, '')}
                                                                                    </CodeBlock>
                                                                                );
                                                                            },
                                                                            pre: ({children}) => <>{children}</>,
                                                                        }}
                                                                    >
                                                                        {formatRagMarkdown(msg.content)}
                                                                    </ReactMarkdown>
                                                                    {isStreamingLast && (
                                                                        <span
                                                                            className="inline-block w-1.5 h-4 align-middle rounded-full ml-1 animate-pulse"
                                                                            style={{background: 'var(--gradient-ai)'}}
                                                                        />
                                                                    )}
                                                                </div>
                                                            ) : (
                                                                <div
                                                                    className="inline-flex items-center gap-2 text-xs text-(--text-muted)">
                                                                    <Loader2 className="w-3.5 h-3.5 animate-spin"/>
                                                                    正在检索知识库切片并组织回答...
                                                                </div>
                                                            )}
                                                        </div>

                                                        {!isStreamingLast && msg.content && (
                                                            <div className="flex items-center gap-3 pl-1">
                                                                <span
                                                                    className="font-mono text-[10px] text-(--text-muted) tabular-nums">
                                                                    {formatMessageTime(msg.timestamp)}
                                                                </span>
                                                                <button
                                                                    type="button"
                                                                    onClick={() => void handleCopyMessage(msg.content, index)}
                                                                    className="inline-flex items-center gap-1 text-[11px] text-(--text-muted) hover:text-(--text) transition-colors cursor-pointer"
                                                                >
                                                                    {copiedMsgIndex === index ? (
                                                                        <>
                                                                            <Check
                                                                                className="w-3 h-3 text-(--success)"/>
                                                                            已复制
                                                                        </>
                                                                    ) : (
                                                                        <>
                                                                            <Copy className="w-3 h-3"/>
                                                                            复制回答
                                                                        </>
                                                                    )}
                                                                </button>
                                                            </div>
                                                        )}
                                                    </div>
                                                </div>
                                            )}
                                        </div>
                                    );
                                }}
                            />
                        )}
                    </div>

                    {/* 底部多行输入工作栏 */}
                    <div className="p-3 sm:p-4 border-t border-(--border) bg-(--surface) shrink-0">
                        <div
                            className="rounded-2xl border border-(--border) bg-(--surface-sunken) focus-within:border-(--text) transition-colors p-2.5 sm:p-3">
                            <textarea
                                ref={textareaRef}
                                rows={1}
                                value={question}
                                onChange={(e) => setQuestion(e.target.value)}
                                onKeyDown={handleComposerKeyDown}
                                disabled={streaming || selectedKbIds.size === 0}
                                placeholder={
                                    selectedKbIds.size === 0
                                        ? '请先选择至少 1 份知识库文档后开始提问...'
                                        : '基于已选知识库提问（Enter 发送，Shift + Enter 换行）...'
                                }
                                className="w-full resize-none bg-transparent text-sm text-(--text) placeholder:text-(--text-muted) focus:outline-none max-h-40 leading-relaxed disabled:opacity-60"
                            />
                            <div
                                className="flex items-center justify-between gap-2 pt-2 mt-1 border-t border-(--border)">
                                <span className="text-[11px] text-(--text-muted) truncate">
                                    {selectedKbIds.size > 0
                                        ? `已挂载 ${selectedKbIds.size} 份资料 · Enter 发送`
                                        : '尚未选择检索范围'}
                                </span>
                                <Button
                                    variant="ai"
                                    size="sm"
                                    loading={streaming}
                                    disabled={!question.trim() || selectedKbIds.size === 0 || streaming}
                                    onClick={() => void handleSubmitQuestion()}
                                >
                                    {!streaming && <ArrowUp className="w-3.5 h-3.5"/>}
                                    {streaming ? '生成中...' : '发送'}
                                </Button>
                            </div>
                        </div>
                    </div>
                </section>

                {/* 右侧：桌面端知识库检索范围 */}
                {rightPanelOpen && (
                    <aside
                        className="hidden xl:flex w-72 shrink-0 rounded-(--radius-lg) border border-(--border) bg-(--surface) shadow-(--shadow-sm) overflow-hidden flex-col">
                        {renderKbSelectorContent()}
                    </aside>
                )}
            </div>

            {/* 移动端/中屏侧滑抽屉（会话历史 / 检索范围） */}
            {mobileDrawer !== 'none' && (
                <div className="fixed inset-0 z-(--z-drawer) xl:hidden">
                    <button
                        type="button"
                        aria-label="关闭侧边抽屉"
                        onClick={() => setMobileDrawer('none')}
                        className="absolute inset-0 bg-(--scrim-default) backdrop-blur-[2px]"
                    />
                    <div
                        className={`absolute top-0 bottom-0 w-[min(86vw,320px)] bg-(--surface) border-(--border) shadow-(--shadow-lg) flex flex-col ${
                            mobileDrawer === 'sessions'
                                ? 'left-0 border-r'
                                : 'right-0 border-l'
                        }`}
                    >
                        <div
                            className="px-4 py-3 border-b border-(--border) flex items-center justify-between shrink-0">
                            <span className="text-sm font-semibold text-(--text)">
                                {mobileDrawer === 'sessions' ? '对话历史' : '选择检索范围'}
                            </span>
                            <button
                                type="button"
                                onClick={() => setMobileDrawer('none')}
                                aria-label="关闭"
                                className="p-1.5 rounded-full text-(--text-muted) hover:text-(--text) hover:bg-(--surface-sunken) cursor-pointer"
                            >
                                <X className="w-4 h-4"/>
                            </button>
                        </div>
                        <div className="flex-1 min-h-0">
                            {mobileDrawer === 'sessions'
                                ? renderSessionsPanelContent()
                                : renderKbSelectorContent()}
                        </div>
                    </div>
                </div>
            )}

            {/* 删除会话确认弹窗 */}
            <DeleteConfirmDialog
                open={sessionDeleteConfirm !== null}
                item={sessionDeleteConfirm ? {id: sessionDeleteConfirm.id, title: sessionDeleteConfirm.title} : null}
                itemType="对话"
                loading={deletingSession}
                onConfirm={handleDeleteSession}
                onCancel={() => {
                    if (!deletingSession) setSessionDeleteConfirm(null);
                }}
            />

            {/* 编辑会话标题弹窗 */}
            <Modal
                open={editingSessionTitle !== null}
                onClose={() => {
                    if (!savingTitle) {
                        setEditingSessionTitle(null);
                        setNewSessionTitle('');
                    }
                }}
                title="重命名对话"
                description="为当前知识问答设置一个更便于检索的标题"
                maxWidthClassName="max-w-md"
                closeOnBackdrop={!savingTitle}
                footer={
                    <>
                        <Button
                            variant="ghost"
                            disabled={savingTitle}
                            onClick={() => {
                                setEditingSessionTitle(null);
                                setNewSessionTitle('');
                            }}
                        >
                            取消
                        </Button>
                        <Button
                            variant="primary"
                            loading={savingTitle}
                            disabled={!newSessionTitle.trim() || savingTitle}
                            onClick={() => void handleSaveSessionTitle()}
                        >
                            保存标题
                        </Button>
                    </>
                }
            >
                <form onSubmit={handleSaveSessionTitle}>
                    <Input
                        type="text"
                        value={newSessionTitle}
                        onChange={(e) => setNewSessionTitle(e.target.value)}
                        placeholder="输入新的对话标题..."
                        autoFocus
                    />
                </form>
            </Modal>
        </div>
    );
}
