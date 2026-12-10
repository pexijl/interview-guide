import React, {useCallback, useEffect, useMemo, useRef, useState, useTransition} from 'react';
import ReactMarkdown from 'react-markdown';
import remarkGfm from 'remark-gfm';
import {Virtuoso, type VirtuosoHandle} from 'react-virtuoso';
import {
    ArrowUp,
    BookOpen,
    Check,
    Copy,
    Database,
    Edit3,
    History,
    Layers,
    Loader2,
    MessageSquare,
    Pin,
    Plus,
    Search,
    SlidersHorizontal,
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

export default function KnowledgeBaseQueryPage({onUpload}: KnowledgeBaseQueryPageProps) {
    const toast = useToast();

    // 知识库列表与选择
    const [knowledgeBases, setKnowledgeBases] = useState<KnowledgeBaseItem[]>([]);
    const [selectedKbIds, setSelectedKbIds] = useState<Set<number>>(new Set());
    const [loadingList, setLoadingList] = useState(true);
    const [kbKeyword, setKbKeyword] = useState('');
    const [sortBy, setSortBy] = useState<SortOption>('time');
    const autoSelectedRef = useRef(false);

    // 抽屉与弹窗状态
    const [historyDrawerOpen, setHistoryDrawerOpen] = useState(false);
    const [sourcesModalOpen, setSourcesModalOpen] = useState(false);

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

    // 消息与输入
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
            // 首次进入且无已选时，自动挂载最新 1 份文档让用户开箱即可提问
            if (!autoSelectedRef.current && list.length > 0) {
                autoSelectedRef.current = true;
                setSelectedKbIds((prev) => (prev.size === 0 ? new Set([list[0].id]) : prev));
            }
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

    // Escape 关闭历史抽屉
    useEffect(() => {
        if (!historyDrawerOpen) return;
        const onKeyDown = (event: KeyboardEvent) => {
            if (event.key === 'Escape') setHistoryDrawerOpen(false);
        };
        window.addEventListener('keydown', onKeyDown);
        return () => window.removeEventListener('keydown', onKeyDown);
    }, [historyDrawerOpen]);

    // 输入框高度自适应
    useEffect(() => {
        const el = textareaRef.current;
        if (!el) return;
        el.style.height = 'auto';
        el.style.height = `${Math.min(el.scrollHeight, 180)}px`;
    }, [question, messages.length]);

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

    const recentQuickSessions = useMemo(
        () => [...sessionBuckets.pinned, ...sessionBuckets.recent].slice(0, 3),
        [sessionBuckets]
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
                toast.info('至少需要保留 1 份知识库才能继续当前对话');
                return;
            }
            try {
                await ragChatApi.updateKnowledgeBases(currentSessionId, Array.from(nextIds));
                await loadSessions();
            } catch (err) {
                console.error('更新会话知识库失败', err);
                toast.error('同步知识来源失败');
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

    const handleToggleCategoryAll = (items: KnowledgeBaseItem[]) => {
        if (streaming || items.length === 0) return;
        const allChecked = items.every((item) => selectedKbIds.has(item.id));
        const nextSet = new Set(selectedKbIds);
        items.forEach((item) => {
            if (allChecked) nextSet.delete(item.id);
            else nextSet.add(item.id);
        });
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

    const handleNewSession = () => {
        if (streaming) return;
        setCurrentSessionId(null);
        setCurrentSessionTitle('');
        setMessages([]);
        setHistoryDrawerOpen(false);
        window.setTimeout(() => textareaRef.current?.focus(), 30);
    };

    const handleLoadSession = async (sessionId: number) => {
        if (streaming) return;
        setLoadingSessionDetail(true);
        setHistoryDrawerOpen(false);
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

    const handleSaveSessionTitle = async (e?: React.SubmitEvent) => {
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
        if (!textToSend || streaming) return;

        if (selectedKbIds.size === 0) {
            setSourcesModalOpen(true);
            toast.info('请先选择至少 1 份知识库来源');
            return;
        }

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

    const isConversationActive = messages.length > 0 || loadingSessionDetail;

    // 共用输入框组件（首页居中大号 vs 对话底部紧凑悬浮）
    const renderComposer = (variant: 'hero' | 'docked') => {
        const isHero = variant === 'hero';
        return (
            <div
                className={`rounded-2xl border bg-(--surface) transition-all ${
                    isHero
                        ? 'border-(--border-color-strong) shadow-(--shadow-md) focus-within:border-(--text) p-3.5 sm:p-4'
                        : 'border-(--border-color-strong) shadow-(--shadow-sm) focus-within:border-(--text) p-3'
                }`}
            >
                <textarea
                    ref={textareaRef}
                    rows={isHero ? 2 : 1}
                    value={question}
                    onChange={(e) => setQuestion(e.target.value)}
                    onKeyDown={handleComposerKeyDown}
                    disabled={streaming}
                    placeholder={
                        knowledgeBases.length === 0
                            ? '先上传一份学习资料或面试笔记，即可开始知识问答...'
                            : selectedKbIds.size === 0
                                ? '点击下方「选择来源」挂载知识库，输入你想深挖的问题...'
                                : '向已挂载的知识库提问（Enter 发送，Shift + Enter 换行）...'
                    }
                    className={`w-full resize-none bg-transparent text-(--text) placeholder:text-(--text-muted) focus:outline-none leading-relaxed ${
                        isHero ? 'text-sm sm:text-[15px] min-h-[60px] max-h-44' : 'text-sm max-h-36'
                    }`}
                />

                {/* 底部整合栏：已挂载来源胶囊 + 发送按钮 */}
                <div
                    className="flex flex-wrap items-center justify-between gap-2 pt-2.5 mt-2 border-t border-(--border)">
                    <div className="flex flex-wrap items-center gap-1.5 min-w-0 flex-1">
                        <button
                            type="button"
                            onClick={() => setSourcesModalOpen(true)}
                            disabled={streaming}
                            className={`inline-flex items-center gap-1.5 h-7 px-2.5 rounded-full text-xs font-medium border transition-colors whitespace-nowrap shrink-0 cursor-pointer disabled:opacity-50 ${
                                selectedKbs.length > 0
                                    ? 'bg-(--surface-sunken) border-(--border) text-(--text) hover:border-(--text)'
                                    : 'bg-(--warning-soft) border-[color-mix(in_srgb,var(--warning)_35%,transparent)] text-(--warning)'
                            }`}
                        >
                            <SlidersHorizontal className="w-3 h-3"/>
                            <span>
                                {selectedKbs.length > 0
                                    ? `来源 ${selectedKbs.length}/${knowledgeBases.length}`
                                    : '选择知识库'}
                            </span>
                        </button>

                        {selectedKbs.slice(0, isHero ? 3 : 2).map((kb) => (
                            <span
                                key={kb.id}
                                className={`${isHero ? 'inline-flex' : 'hidden sm:inline-flex'} items-center gap-1 h-7 pl-2.5 pr-1.5 rounded-full text-xs bg-(--surface-sunken) border border-(--border) text-(--text-subtle) max-w-[170px]`}
                            >
                                <span className="truncate">{kb.name}</span>
                                {!streaming && (
                                    <button
                                        type="button"
                                        onClick={() => handleToggleKb(kb.id)}
                                        aria-label={`移除 ${kb.name}`}
                                        className="p-0.5 rounded-full text-(--text-muted) hover:text-(--text) cursor-pointer shrink-0"
                                    >
                                        <X className="w-3 h-3"/>
                                    </button>
                                )}
                            </span>
                        ))}

                        {selectedKbs.length > (isHero ? 3 : 2) && (
                            <button
                                type="button"
                                onClick={() => setSourcesModalOpen(true)}
                                className={`${isHero ? 'inline-flex' : 'hidden sm:inline-flex'} items-center h-7 px-2 rounded-full text-[11px] font-mono tabular-nums text-(--text-muted) hover:text-(--text) hover:bg-(--surface-sunken) cursor-pointer`}
                            >
                                +{selectedKbs.length - (isHero ? 3 : 2)}
                            </button>
                        )}
                    </div>

                    <div className="flex items-center gap-2 shrink-0">
                        {selectedTotalChunks > 0 && (
                            <span
                                className="hidden sm:inline-flex items-center gap-1 text-[11px] font-mono tabular-nums text-(--text-muted)">
                                <Layers className="w-3 h-3"/>
                                {selectedTotalChunks.toLocaleString()} 切片
                            </span>
                        )}
                        <Button
                            variant={question.trim() && selectedKbIds.size > 0 ? 'ai' : 'primary'}
                            size="sm"
                            loading={streaming}
                            disabled={!question.trim() || streaming}
                            onClick={() => void handleSubmitQuestion()}
                        >
                            {!streaming && <ArrowUp className="w-3.5 h-3.5"/>}
                            {streaming ? '回答中' : '发送'}
                        </Button>
                    </div>
                </div>
            </div>
        );
    };

    const renderSessionRow = (session: RagChatSessionListItem) => {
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
                className={`group rounded-xl p-3 border transition-all cursor-pointer ${
                    isActive
                        ? 'bg-(--surface-sunken) border-(--text)'
                        : 'bg-(--surface) border-transparent hover:bg-(--surface-sunken) hover:border-(--border)'
                }`}
            >
                <div className="flex items-start justify-between gap-2">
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
                                        className="px-1.5 py-0.5 rounded bg-(--surface-sunken) border border-(--border) text-[10px] text-(--text-subtle) truncate max-w-[130px]"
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
                            className="p-1.5 rounded-md text-(--text-muted) hover:text-(--text) hover:bg-(--surface) cursor-pointer"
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
                            className="p-1.5 rounded-md text-(--text-muted) hover:text-(--text) hover:bg-(--surface) cursor-pointer"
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
                            className="p-1.5 rounded-md text-(--text-muted) hover:text-(--danger) hover:bg-(--danger-soft) cursor-pointer"
                        >
                            <Trash2 className="w-3.5 h-3.5"/>
                        </button>
                    </div>
                </div>
            </div>
        );
    };

    return (
        <div className="flex flex-col h-[calc(100dvh-6.5rem)] lg:h-[calc(100dvh-4rem)] min-h-[540px]">
            {/* ==================== 1. 极简单一顶栏（无盒套盒） ==================== */}
            <header className="flex items-center justify-between gap-3 pb-3 border-b border-(--border) shrink-0">
                <div className="flex items-center gap-2 min-w-0">
                    <button
                        type="button"
                        onClick={() => setHistoryDrawerOpen(true)}
                        className="inline-flex items-center gap-1.5 h-8 px-3 rounded-full border border-(--border) bg-(--surface) text-xs font-medium text-(--text-subtle) hover:text-(--text) hover:bg-(--surface-sunken) transition-colors shrink-0 cursor-pointer"
                    >
                        <History className="w-3.5 h-3.5"/>
                        <span>对话历史</span>
                        {sessions.length > 0 && (
                            <span className="font-mono text-[11px] tabular-nums text-(--text-muted)">
                                {sessions.length}
                            </span>
                        )}
                    </button>

                    {isConversationActive && (
                        <button
                            type="button"
                            onClick={handleNewSession}
                            disabled={streaming}
                            className="inline-flex items-center gap-1 h-8 px-3 rounded-full border border-(--border) bg-(--surface) text-xs font-medium text-(--text) hover:bg-(--surface-sunken) transition-colors shrink-0 disabled:opacity-45 cursor-pointer"
                        >
                            <Plus className="w-3.5 h-3.5"/>
                            <span className="hidden sm:inline">新对话</span>
                        </button>
                    )}

                    {/* 对话进行中显示当前标题 */}
                    {isConversationActive && currentSessionTitle && (
                        <div className="hidden md:flex items-center gap-1.5 min-w-0 pl-2 border-l border-(--border)">
                            <span className="text-sm font-semibold text-(--text) truncate max-w-[340px]">
                                {currentSessionTitle}
                            </span>
                            {currentSessionId && (
                                <button
                                    type="button"
                                    onClick={() => handleEditSessionTitle(currentSessionId, currentSessionTitle)}
                                    aria-label="重命名当前对话"
                                    title="重命名对话"
                                    className="p-1 rounded-md text-(--text-muted) hover:text-(--text) hover:bg-(--surface-sunken) cursor-pointer shrink-0"
                                >
                                    <Edit3 className="w-3.5 h-3.5"/>
                                </button>
                            )}
                        </div>
                    )}
                </div>

                <div className="flex items-center gap-2 shrink-0">
                    <button
                        type="button"
                        onClick={() => setSourcesModalOpen(true)}
                        disabled={streaming}
                        className="inline-flex items-center gap-1.5 h-8 px-3 rounded-full border border-(--border) bg-(--surface) text-xs font-medium text-(--text-subtle) hover:text-(--text) hover:bg-(--surface-sunken) transition-colors cursor-pointer disabled:opacity-50"
                    >
                        <Database className="w-3.5 h-3.5"/>
                        <span className="hidden sm:inline">知识来源</span>
                        <span
                            className="font-mono text-[11px] tabular-nums px-1.5 py-0.2 rounded-full bg-(--surface-sunken) text-(--text)">
                            {selectedKbIds.size}/{knowledgeBases.length}
                        </span>
                    </button>

                    <button
                        type="button"
                        onClick={onUpload}
                        title="上传新知识库文档"
                        className="inline-flex items-center gap-1.5 h-8 px-3 rounded-full bg-(--primary) text-(--on-primary) hover:bg-(--primary-hover) text-xs font-semibold transition-colors cursor-pointer"
                    >
                        <Upload className="w-3.5 h-3.5"/>
                        <span className="hidden sm:inline">上传文档</span>
                    </button>
                </div>
            </header>

            {/* ==================== 2. 主舞台（完全通透，居中 max-w-3xl） ==================== */}
            {!isConversationActive ? (
                /* 状态 A：新建空白对话 — 居中启动舞台 */
                <div className="flex-1 overflow-y-auto flex flex-col justify-center py-6 sm:py-10">
                    <div className="w-full max-w-3xl mx-auto space-y-6">
                        {/* 居中主标题 */}
                        <div className="text-center space-y-2.5">
                            <div
                                className="inline-flex items-center gap-2 px-3 py-1 rounded-full bg-(--surface) border border-(--border) text-xs font-medium text-(--text-subtle)">
                                <span
                                    className="w-2 h-2 rounded-full"
                                    style={{background: 'var(--gradient-ai)'}}
                                />
                                <span>RAG 知识问答</span>
                            </div>
                            <h1 className="text-2xl sm:text-3xl font-bold tracking-tight text-(--text)">
                                {knowledgeBases.length > 0
                                    ? '有什么想从知识库里深挖的？'
                                    : '上传资料，开启个人知识问答'}
                            </h1>
                            <p className="text-xs sm:text-sm text-(--text-subtle) text-balance">
                                {loadingList
                                    ? '正在加载已就绪的知识库索引...'
                                    : knowledgeBases.length > 0
                                        ? `已就绪 ${knowledgeBases.length} 份知识库文档 · 自由组合多文档联合检索，流式拆解考点与原理`
                                        : '上传 PDF / Markdown / Word / TXT 学习笔记并完成向量化后，即可基于原文提问'}
                            </p>
                        </div>

                        {/* 居中大号提问工作框 */}
                        {knowledgeBases.length > 0 ? (
                            renderComposer('hero')
                        ) : (
                            !loadingList && (
                                <div className="ui-card ui-card--ai p-6 sm:p-8 text-center space-y-4">
                                    <div
                                        className="w-11 h-11 mx-auto rounded-2xl bg-(--surface-sunken) border border-(--border) flex items-center justify-center text-(--text)">
                                        <Database className="w-5 h-5"/>
                                    </div>
                                    <div className="space-y-1">
                                        <h2 className="text-base font-semibold text-(--text)">还没有可用的知识库文档</h2>
                                        <p className="text-xs text-(--text-subtle)">
                                            先上传你的面经、八股文或架构文档，向量化完成后即可回来提问。
                                        </p>
                                    </div>
                                    <div>
                                        <Button variant="ai" onClick={onUpload}>
                                            <Upload className="w-4 h-4"/>
                                            上传第一份文档
                                        </Button>
                                    </div>
                                </div>
                            )
                        )}

                        {/* 快捷提问建议（已挂载来源时展示） */}
                        {selectedKbs.length > 0 && (
                            <div className="grid grid-cols-1 sm:grid-cols-2 gap-2.5">
                                {starterPrompts.map((item) => (
                                    <button
                                        key={item.title}
                                        type="button"
                                        onClick={() => void handleSubmitQuestion(item.prompt)}
                                        className="group text-left px-4 py-3 rounded-xl border border-(--border) bg-(--surface) hover:border-(--text) hover:bg-(--surface-sunken) transition-all space-y-1 cursor-pointer"
                                    >
                                        <div className="flex items-center justify-between gap-2">
                                            <span className="text-xs font-semibold text-(--text)">
                                                {item.title}
                                            </span>
                                            <ArrowUp
                                                className="w-3.5 h-3.5 text-(--text-muted) rotate-45 group-hover:text-(--text) transition-colors shrink-0"/>
                                        </div>
                                        <p className="text-xs text-(--text-subtle) line-clamp-1">
                                            {item.prompt}
                                        </p>
                                    </button>
                                ))}
                            </div>
                        )}

                        {/* 未选来源但已有知识库：快速点选胶囊 */}
                        {selectedKbs.length === 0 && knowledgeBases.length > 0 && (
                            <div className="flex flex-wrap items-center justify-center gap-2">
                                {knowledgeBases.slice(0, 5).map((kb) => (
                                    <button
                                        key={kb.id}
                                        type="button"
                                        onClick={() => handleToggleKb(kb.id)}
                                        className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-full text-xs font-medium bg-(--surface) border border-(--border) text-(--text-subtle) hover:text-(--text) hover:border-(--text) transition-colors cursor-pointer"
                                    >
                                        <Plus className="w-3 h-3"/>
                                        <span className="truncate max-w-[180px]">{kb.name}</span>
                                    </button>
                                ))}
                                <button
                                    type="button"
                                    onClick={handleSelectAllKbs}
                                    className="inline-flex items-center gap-1 px-3 py-1.5 rounded-full text-xs font-semibold text-(--text) hover:bg-(--surface-sunken) transition-colors cursor-pointer"
                                >
                                    全部挂载
                                </button>
                            </div>
                        )}

                        {/* 最近对话快捷续聊（最多 3 条，减少打开抽屉的频率） */}
                        {recentQuickSessions.length > 0 && (
                            <div className="pt-2 space-y-2.5">
                                <div className="flex items-center justify-between px-0.5">
                                    <span className="text-xs font-medium text-(--text-muted)">
                                        最近对话
                                    </span>
                                    {sessions.length > 3 && (
                                        <button
                                            type="button"
                                            onClick={() => setHistoryDrawerOpen(true)}
                                            className="text-xs font-medium text-(--text-subtle) hover:text-(--text) transition-colors cursor-pointer"
                                        >
                                            查看全部 {sessions.length} 条 →
                                        </button>
                                    )}
                                </div>
                                <div className="grid grid-cols-1 sm:grid-cols-3 gap-2.5">
                                    {recentQuickSessions.map((session) => (
                                        <button
                                            key={session.id}
                                            type="button"
                                            onClick={() => void handleLoadSession(session.id)}
                                            className="text-left p-3 rounded-xl border border-(--border) bg-(--surface) hover:border-(--border-color-strong) hover:bg-(--surface-sunken) transition-all space-y-1.5 cursor-pointer"
                                        >
                                            <div className="flex items-center gap-1.5">
                                                {session.isPinned && (
                                                    <Pin className="w-3 h-3 text-(--text) fill-current shrink-0"/>
                                                )}
                                                <span className="text-xs font-semibold text-(--text) truncate">
                                                    {session.title}
                                                </span>
                                            </div>
                                            <div
                                                className="text-[11px] font-mono tabular-nums text-(--text-muted) flex items-center justify-between gap-2">
                                                <span>{session.messageCount} 条消息</span>
                                                <span>{formatRelativeTime(session.updatedAt)}</span>
                                            </div>
                                        </button>
                                    ))}
                                </div>
                            </div>
                        )}
                    </div>
                </div>
            ) : (
                /* 状态 B：进行中对话 — 无外框宽阔阅读长廊 + 底部居中 Composer */
                <div className="flex-1 min-h-0 flex flex-col">
                    <div className="flex-1 min-h-0">
                        {loadingSessionDetail ? (
                            <div className="h-full flex items-center justify-center gap-2 text-sm text-(--text-muted)">
                                <Loader2 className="w-4 h-4 animate-spin"/>
                                正在加载对话记录...
                            </div>
                        ) : (
                            <Virtuoso
                                ref={virtuosoRef}
                                data={messages}
                                initialTopMostItemIndex={Math.max(0, messages.length - 1)}
                                followOutput="smooth"
                                className="h-full w-full"
                                itemContent={(index, msg) => {
                                    const isStreamingLast = streaming && index === messages.length - 1;
                                    return (
                                        <div className="max-w-3xl mx-auto px-1 sm:px-2 pb-6 first:pt-6">
                                            {msg.type === 'user' ? (
                                                <div className="flex justify-end">
                                                    <div className="max-w-[85%] sm:max-w-[78%] space-y-1">
                                                        <div
                                                            className="rounded-2xl rounded-tr-sm px-4 py-3 bg-(--primary) text-(--on-primary) shadow-(--shadow-xs)">
                                                            <p className="whitespace-pre-wrap leading-relaxed text-sm sm:text-[15px]">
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
                                                /* 无笨重边框的文档级阅读流 */
                                                <div className="flex items-start gap-3.5">
                                                    <div
                                                        className="w-7 h-7 rounded-lg flex items-center justify-center text-white shrink-0 mt-0.5 shadow-(--shadow-xs)"
                                                        style={{background: 'var(--gradient-ai)'}}
                                                    >
                                                        <Sparkles className="w-3.5 h-3.5"/>
                                                    </div>
                                                    <div className="min-w-0 flex-1 space-y-2">
                                                        {msg.content ? (
                                                            <div
                                                                className="text-sm sm:text-[15px] leading-7 space-y-3 text-(--text) break-words">
                                                                <ReactMarkdown
                                                                    remarkPlugins={[remarkGfm]}
                                                                    components={{
                                                                        h1: ({children}) => (
                                                                            <h1 className="text-lg font-bold text-(--text) mt-4 mb-2">{children}</h1>
                                                                        ),
                                                                        h2: ({children}) => (
                                                                            <h2 className="text-base font-bold text-(--text) mt-4 mb-1.5">{children}</h2>
                                                                        ),
                                                                        h3: ({children}) => (
                                                                            <h3 className="text-sm sm:text-[15px] font-semibold text-(--text) mt-3 mb-1">{children}</h3>
                                                                        ),
                                                                        p: ({children}) => (
                                                                            <p className="text-(--text) leading-7">{children}</p>
                                                                        ),
                                                                        ul: ({children}) => (
                                                                            <ul className="list-disc pl-5 space-y-1.5 text-(--text)">{children}</ul>
                                                                        ),
                                                                        ol: ({children}) => (
                                                                            <ol className="list-decimal pl-5 space-y-1.5 text-(--text)">{children}</ol>
                                                                        ),
                                                                        li: ({children}) => (
                                                                            <li className="leading-7">{children}</li>
                                                                        ),
                                                                        strong: ({children}) => (
                                                                            <strong
                                                                                className="font-semibold text-(--text)">{children}</strong>
                                                                        ),
                                                                        blockquote: ({children}) => (
                                                                            <blockquote
                                                                                className="border-l-2 border-(--border-color-strong) pl-4 py-0.5 text-(--text-subtle) my-3">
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
                                                                            <div
                                                                                className="overflow-x-auto my-3 rounded-xl border border-(--border)">
                                                                                <table
                                                                                    className="w-full text-xs sm:text-sm border-collapse">
                                                                                    {children}
                                                                                </table>
                                                                            </div>
                                                                        ),
                                                                        th: ({children}) => (
                                                                            <th className="border-b border-(--border) bg-(--surface-sunken) px-3 py-2 text-left font-semibold text-(--text)">
                                                                                {children}
                                                                            </th>
                                                                        ),
                                                                        td: ({children}) => (
                                                                            <td className="border-t border-(--border) px-3 py-2 text-(--text-subtle)">
                                                                                {children}
                                                                            </td>
                                                                        ),
                                                                        code: ({className, children}) => {
                                                                            const match = /language-(\w+)/.exec(className || '');
                                                                            if (!match) {
                                                                                return (
                                                                                    <code
                                                                                        className="px-1.5 py-0.5 rounded-md bg-(--surface-sunken) border border-(--border) font-mono text-[13px] text-(--text)">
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
                                                                className="inline-flex items-center gap-2 py-1 text-xs text-(--text-muted)">
                                                                <Loader2 className="w-3.5 h-3.5 animate-spin"/>
                                                                正在检索知识库切片并生成回答...
                                                            </div>
                                                        )}

                                                        {!isStreamingLast && msg.content && (
                                                            <div className="flex items-center gap-3 pt-1">
                                                                <button
                                                                    type="button"
                                                                    onClick={() => void handleCopyMessage(msg.content, index)}
                                                                    className="inline-flex items-center gap-1 px-2 py-1 rounded-lg text-xs text-(--text-muted) hover:text-(--text) hover:bg-(--surface-sunken) transition-colors cursor-pointer"
                                                                >
                                                                    {copiedMsgIndex === index ? (
                                                                        <>
                                                                            <Check
                                                                                className="w-3.5 h-3.5 text-(--success)"/>
                                                                            已复制
                                                                        </>
                                                                    ) : (
                                                                        <>
                                                                            <Copy className="w-3.5 h-3.5"/>
                                                                            复制回答
                                                                        </>
                                                                    )}
                                                                </button>
                                                                <span
                                                                    className="font-mono text-[11px] text-(--text-muted) tabular-nums">
                                                                    {formatMessageTime(msg.timestamp)}
                                                                </span>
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

                    {/* 底部居中悬浮输入区 */}
                    <div className="pt-3 shrink-0">
                        <div className="max-w-3xl mx-auto">
                            {renderComposer('docked')}
                        </div>
                    </div>
                </div>
            )}

            {/* ==================== 3. 对话历史侧滑抽屉（按需呼出） ==================== */}
            {historyDrawerOpen && (
                <div className="fixed inset-0 z-(--z-drawer)">
                    <button
                        type="button"
                        aria-label="关闭对话历史抽屉"
                        onClick={() => setHistoryDrawerOpen(false)}
                        className="absolute inset-0 bg-(--scrim-default) backdrop-blur-[2px]"
                    />
                    <aside
                        className="absolute left-0 top-0 bottom-0 w-[min(88vw,340px)] bg-(--surface) border-r border-(--border) shadow-(--shadow-lg) flex flex-col">
                        <div
                            className="px-4 py-3.5 border-b border-(--border) flex items-center justify-between gap-2 shrink-0">
                            <div className="flex items-center gap-2">
                                <History className="w-4 h-4 text-(--text)"/>
                                <h2 className="text-sm font-semibold text-(--text)">对话历史</h2>
                                <span className="font-mono text-xs tabular-nums text-(--text-muted)">
                                    {sessions.length}
                                </span>
                            </div>
                            <div className="flex items-center gap-1.5">
                                <Button
                                    variant="primary"
                                    size="sm"
                                    disabled={streaming}
                                    onClick={handleNewSession}
                                >
                                    <Plus className="w-3.5 h-3.5"/>
                                    新对话
                                </Button>
                                <button
                                    type="button"
                                    onClick={() => setHistoryDrawerOpen(false)}
                                    aria-label="关闭"
                                    className="p-1.5 rounded-full text-(--text-muted) hover:text-(--text) hover:bg-(--surface-sunken) cursor-pointer"
                                >
                                    <X className="w-4 h-4"/>
                                </button>
                            </div>
                        </div>

                        <div className="p-3 border-b border-(--border) shrink-0">
                            <div className="relative">
                                <Search
                                    className="w-3.5 h-3.5 text-(--text-muted) absolute left-3 top-1/2 -translate-y-1/2 pointer-events-none"/>
                                <input
                                    type="text"
                                    value={sessionQuery}
                                    onChange={(e) => setSessionQuery(e.target.value)}
                                    placeholder="搜索对话标题或知识库..."
                                    aria-label="搜索历史对话"
                                    className="w-full h-8 pl-8 pr-7 rounded-lg text-xs bg-(--surface-sunken) border border-(--border) text-(--text) placeholder:text-(--text-muted) focus:outline-none focus:border-(--text) transition-colors"
                                />
                                {sessionQuery && (
                                    <button
                                        type="button"
                                        onClick={() => setSessionQuery('')}
                                        aria-label="清空搜索"
                                        className="absolute right-2 top-1/2 -translate-y-1/2 text-(--text-muted) hover:text-(--text) cursor-pointer"
                                    >
                                        <X className="w-3 h-3"/>
                                    </button>
                                )}
                            </div>
                        </div>

                        <div className="flex-1 overflow-y-auto p-3 space-y-4">
                            {loadingSessions ? (
                                <div className="space-y-2 animate-pulse">
                                    {[0, 1, 2, 3].map((i) => (
                                        <div key={i} className="h-16 rounded-xl bg-(--skeleton-bg)"/>
                                    ))}
                                </div>
                            ) : sessionBuckets.pinned.length === 0 && sessionBuckets.recent.length === 0 ? (
                                <div className="py-12 text-center space-y-2">
                                    <MessageSquare className="w-7 h-7 mx-auto text-(--text-disabled)"/>
                                    <p className="text-xs text-(--text-muted)">
                                        {sessionQuery ? '未找到匹配的历史对话' : '暂无历史对话记录'}
                                    </p>
                                </div>
                            ) : (
                                <>
                                    {sessionBuckets.pinned.length > 0 && (
                                        <div className="space-y-1.5">
                                            <div
                                                className="px-1 text-[10px] font-semibold uppercase tracking-wider text-(--text-muted)">
                                                置顶对话
                                            </div>
                                            {sessionBuckets.pinned.map(renderSessionRow)}
                                        </div>
                                    )}
                                    {sessionBuckets.recent.length > 0 && (
                                        <div className="space-y-1.5">
                                            {sessionBuckets.pinned.length > 0 && (
                                                <div
                                                    className="px-1 text-[10px] font-semibold uppercase tracking-wider text-(--text-muted)">
                                                    近期对话
                                                </div>
                                            )}
                                            {sessionBuckets.recent.map(renderSessionRow)}
                                        </div>
                                    )}
                                </>
                            )}
                        </div>
                    </aside>
                </div>
            )}

            {/* ==================== 4. 知识来源选择弹窗（宽敞 2 列分组） ==================== */}
            <Modal
                open={sourcesModalOpen}
                onClose={() => setSourcesModalOpen(false)}
                title="选择知识检索来源"
                description="可自由勾选 1 份或多份已向量化文档，AI 将联合检索相关切片回答你的问题"
                maxWidthClassName="max-w-2xl"
                footer={
                    <div className="flex flex-wrap items-center justify-between gap-2 w-full">
                        <div className="text-xs text-(--text-muted) font-mono tabular-nums">
                            已选 <strong className="text-(--text)">{selectedKbs.length}</strong> 份文档 · 共{' '}
                            <strong className="text-(--text)">{selectedTotalChunks.toLocaleString()}</strong> 个向量切片
                        </div>
                        <div className="flex items-center gap-2">
                            <Button variant="secondary" size="sm" onClick={onUpload}>
                                <Upload className="w-3.5 h-3.5"/>
                                上传新文档
                            </Button>
                            <Button variant="primary" size="sm" onClick={() => setSourcesModalOpen(false)}>
                                完成选择
                            </Button>
                        </div>
                    </div>
                }
            >
                <div className="space-y-4">
                    {/* 搜索 + 排序 + 全选 */}
                    <div className="flex flex-wrap items-center gap-2">
                        <div className="relative flex-1 min-w-[200px]">
                            <Search
                                className="w-3.5 h-3.5 text-(--text-muted) absolute left-3 top-1/2 -translate-y-1/2 pointer-events-none"/>
                            <input
                                type="text"
                                value={kbKeyword}
                                onChange={(e) => setKbKeyword(e.target.value)}
                                placeholder="按名称、文件名或分类筛选..."
                                aria-label="筛选知识来源"
                                className="w-full h-9 pl-8 pr-7 rounded-xl text-xs bg-(--surface-sunken) border border-(--border) text-(--text) placeholder:text-(--text-muted) focus:outline-none focus:border-(--text) transition-colors"
                            />
                            {kbKeyword && (
                                <button
                                    type="button"
                                    onClick={() => setKbKeyword('')}
                                    aria-label="清空筛选"
                                    className="absolute right-2.5 top-1/2 -translate-y-1/2 text-(--text-muted) hover:text-(--text) cursor-pointer"
                                >
                                    <X className="w-3.5 h-3.5"/>
                                </button>
                            )}
                        </div>

                        <select
                            value={sortBy}
                            onChange={(e) => setSortBy(e.target.value as SortOption)}
                            aria-label="排序方式"
                            className="h-9 px-3 rounded-xl text-xs font-medium bg-(--surface-sunken) border border-(--border) text-(--text-subtle) focus:outline-none cursor-pointer"
                        >
                            <option value="time">最新上传</option>
                            <option value="question">常问优先</option>
                            <option value="access">访问最多</option>
                            <option value="size">体积最大</option>
                        </select>

                        {knowledgeBases.length > 0 && (
                            <Button variant="secondary" size="sm" onClick={handleSelectAllKbs}>
                                {selectedKbIds.size === knowledgeBases.length ? '全部取消' : '全选全部'}
                            </Button>
                        )}
                    </div>

                    {/* 分类 2 列网格选择 */}
                    {loadingList ? (
                        <div className="grid grid-cols-1 sm:grid-cols-2 gap-2.5 animate-pulse">
                            {[0, 1, 2, 3].map((i) => (
                                <div key={i} className="h-16 rounded-xl bg-(--skeleton-bg)"/>
                            ))}
                        </div>
                    ) : knowledgeBases.length === 0 ? (
                        <div className="py-10 text-center space-y-3">
                            <BookOpen className="w-8 h-8 mx-auto text-(--text-disabled)"/>
                            <p className="text-sm text-(--text-muted)">暂无已就绪的知识库文档</p>
                        </div>
                    ) : groupedKnowledgeBases.length === 0 ? (
                        <div className="py-10 text-center space-y-2">
                            <p className="text-xs text-(--text-muted)">没有匹配的知识库文档</p>
                            <Button variant="ghost" size="sm" onClick={() => setKbKeyword('')}>
                                清空搜索条件
                            </Button>
                        </div>
                    ) : (
                        <div className="space-y-4">
                            {groupedKnowledgeBases.map((group) => {
                                const allInGroupChecked = group.items.every((item) =>
                                    selectedKbIds.has(item.id)
                                );
                                return (
                                    <div key={group.name} className="space-y-2">
                                        <div className="flex items-center justify-between px-0.5">
                                            <div className="flex items-center gap-2">
                                                <span className="text-xs font-semibold text-(--text)">
                                                    {group.name}
                                                </span>
                                                <Badge variant="neutral" className="font-mono tabular-nums">
                                                    {group.items.length}
                                                </Badge>
                                            </div>
                                            <button
                                                type="button"
                                                onClick={() => handleToggleCategoryAll(group.items)}
                                                className="text-xs font-medium text-(--text-subtle) hover:text-(--text) cursor-pointer"
                                            >
                                                {allInGroupChecked ? '取消本类' : '全选本类'}
                                            </button>
                                        </div>

                                        <div className="grid grid-cols-1 sm:grid-cols-2 gap-2">
                                            {group.items.map((kb) => {
                                                const checked = selectedKbIds.has(kb.id);
                                                const formatInfo = getFileFormatInfo(
                                                    kb.originalFilename,
                                                    kb.contentType
                                                );
                                                return (
                                                    <button
                                                        key={kb.id}
                                                        type="button"
                                                        onClick={() => handleToggleKb(kb.id)}
                                                        className={`text-left p-3 rounded-xl border transition-all flex items-start gap-2.5 cursor-pointer ${
                                                            checked
                                                                ? 'border-(--text) bg-(--surface-sunken)'
                                                                : 'border-(--border) bg-(--surface) hover:border-(--border-color-strong) hover:bg-(--surface-sunken)'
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
                                                                    className="text-xs font-semibold text-(--text) truncate">
                                                                    {kb.name}
                                                                </span>
                                                            </div>
                                                            <div
                                                                className="flex items-center gap-2 mt-1 text-[11px] font-mono tabular-nums text-(--text-muted)">
                                                                <span>{kb.chunkCount > 0 ? `${kb.chunkCount} 切片` : '已索引'}</span>
                                                                <span>·</span>
                                                                <span>{formatBytes(kb.fileSize)}</span>
                                                            </div>
                                                        </div>
                                                    </button>
                                                );
                                            })}
                                        </div>
                                    </div>
                                );
                            })}
                        </div>
                    )}
                </div>
            </Modal>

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

            {/* 重命名会话弹窗 */}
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
