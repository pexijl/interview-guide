import {type FocusEvent, type MouseEvent, type RefObject, useMemo, useState} from 'react';
import {
    ArrowLeft,
    Database,
    Edit3,
    LogOut,
    MessageSquare,
    Moon,
    PanelLeftClose,
    PanelLeftOpen,
    Pin,
    Search,
    SlidersHorizontal,
    SquarePen,
    Sun,
    Trash2,
    Upload,
    X,
} from 'lucide-react';
import type {Density, Theme} from '../hooks/useTheme';
import {useKnowledgeQaSidebar} from '../context/KnowledgeQaSidebarContext';
import {groupSessionsByRecency} from '../pages/knowledgeQa';

export interface KnowledgeQaSidebarProps {
    collapsed: boolean;
    shortcutHint: string;
    theme: Theme;
    density: Density;
    densityLabel: string;
    userInitial: string;
    userName: string;
    userRoleLabel: string;
    isAdmin: boolean;
    searchInputRef?: RefObject<HTMLInputElement | null>;
    onBackToWorkspace: () => void;
    onToggleDesktopCollapsed: () => void;
    onExpandAndFocusSearch: () => void;
    onCloseMobileMenu: () => void;
    onToggleTheme: () => void;
    onCycleDensity: () => void;
    onLogout: () => void;
    onShowTooltip: (
        event: MouseEvent<HTMLElement> | FocusEvent<HTMLElement>,
        label: string,
        hint?: string,
    ) => void;
    onClearTooltip: () => void;
}

export default function KnowledgeQaSidebar({
                                               collapsed,
                                               shortcutHint,
                                               theme,
                                               densityLabel,
                                               userInitial,
                                               userName,
                                               userRoleLabel,
                                               isAdmin,
                                               searchInputRef,
                                               onBackToWorkspace,
                                               onToggleDesktopCollapsed,
                                               onExpandAndFocusSearch,
                                               onCloseMobileMenu,
                                               onToggleTheme,
                                               onCycleDensity,
                                               onLogout,
                                               onShowTooltip,
                                               onClearTooltip,
                                           }: KnowledgeQaSidebarProps) {
    const {bridge, closeMobileDrawer} = useKnowledgeQaSidebar();
    const [query, setQuery] = useState('');

    const sections = useMemo(
        () => groupSessionsByRecency(bridge.sessions, query),
        [bridge.sessions, query],
    );

    const handleSelectSession = (sessionId: number) => {
        if (bridge.streaming) return;
        bridge.onSelectSession(sessionId);
        closeMobileDrawer();
    };

    const handleNewSession = () => {
        if (bridge.streaming) return;
        bridge.onNewSession();
        closeMobileDrawer();
    };

    const handleOpenSources = () => {
        if (bridge.streaming) return;
        bridge.onOpenSourcesModal();
        closeMobileDrawer();
    };

    const handleUpload = () => {
        bridge.onUpload();
        closeMobileDrawer();
    };

    return (
        <>
            {/* 顶栏：返回主导航 + 收起/展开按钮 */}
            <div
                className={[
                    'h-(--size-header) flex items-center border-b border-(--border) shrink-0',
                    collapsed ? 'justify-center px-2' : 'justify-between px-3',
                ].join(' ')}
            >
                {collapsed ? (
                    <button
                        type="button"
                        onClick={onToggleDesktopCollapsed}
                        onMouseEnter={(e) => onShowTooltip(e, '展开对话栏', shortcutHint)}
                        onMouseLeave={onClearTooltip}
                        onFocus={(e) => onShowTooltip(e, '展开对话栏', shortcutHint)}
                        onBlur={onClearTooltip}
                        aria-label="展开侧边栏"
                        aria-expanded={false}
                        className="w-10 h-10 inline-flex items-center justify-center rounded-sm text-(--text-subtle) hover:text-(--text) hover:bg-(--surface-sunken) transition-colors cursor-pointer"
                    >
                        <PanelLeftOpen className="w-4 h-4"/>
                    </button>
                ) : (
                    <>
                        <button
                            type="button"
                            onClick={onBackToWorkspace}
                            aria-label="返回主菜单"
                            className="inline-flex items-center gap-2 h-8 px-2 rounded-sm text-xs font-medium text-(--text-subtle) hover:text-(--text) hover:bg-(--surface-sunken) transition-colors min-w-0 cursor-pointer"
                        >
                            <ArrowLeft className="w-3.5 h-3.5 shrink-0"/>
                            <span
                                aria-hidden="true"
                                className="w-2 h-2 rounded-full shrink-0"
                                style={{background: 'var(--gradient-ai)'}}
                            />
                            <span className="text-[13px] font-semibold text-(--text) truncate">
                                知识问答
                            </span>
                        </button>

                        <button
                            type="button"
                            onClick={onToggleDesktopCollapsed}
                            aria-label="收起侧边栏"
                            aria-expanded={true}
                            title={`收起侧边栏 (${shortcutHint})`}
                            className="hidden lg:inline-flex w-8 h-8 items-center justify-center rounded-sm text-(--text-muted) hover:text-(--text) hover:bg-(--surface-sunken) transition-colors shrink-0 cursor-pointer"
                        >
                            <PanelLeftClose className="w-4 h-4"/>
                        </button>

                        <button
                            type="button"
                            onClick={onCloseMobileMenu}
                            aria-label="关闭导航菜单"
                            className="lg:hidden p-1.5 rounded-full text-(--text-muted) hover:text-(--text) hover:bg-(--surface-sunken) cursor-pointer"
                        >
                            <X className="w-4 h-4"/>
                        </button>
                    </>
                )}
            </div>

            {/* 中间区域：折叠态为 AI 快捷图标栏；展开态为新对话 + 搜索 + 历史对话列表 */}
            {collapsed ? (
                <nav
                    aria-label="知识问答快捷栏"
                    onScroll={onClearTooltip}
                    className="flex-1 px-2 py-3 overflow-y-auto scrollbar-thin flex flex-col items-center gap-1"
                >
                    <button
                        type="button"
                        onClick={onBackToWorkspace}
                        aria-label="返回主菜单"
                        onMouseEnter={(e) => onShowTooltip(e, '返回主菜单')}
                        onMouseLeave={onClearTooltip}
                        onFocus={(e) => onShowTooltip(e, '返回主菜单')}
                        onBlur={onClearTooltip}
                        className="w-10 h-10 inline-flex items-center justify-center rounded-sm text-(--text-subtle) hover:text-(--text) hover:bg-(--state-hover-overlay) transition-colors cursor-pointer"
                    >
                        <ArrowLeft className="w-4 h-4"/>
                    </button>

                    <div aria-hidden="true" className="w-6 h-px my-1.5 bg-(--border)"/>

                    <button
                        type="button"
                        onClick={handleNewSession}
                        disabled={bridge.streaming}
                        aria-label="新对话"
                        onMouseEnter={(e) => onShowTooltip(e, '新对话')}
                        onMouseLeave={onClearTooltip}
                        onFocus={(e) => onShowTooltip(e, '新对话')}
                        onBlur={onClearTooltip}
                        className="w-10 h-10 inline-flex items-center justify-center rounded-sm bg-(--surface-sunken) text-(--text) hover:bg-(--primary) hover:text-(--on-primary) transition-colors disabled:opacity-45 cursor-pointer"
                    >
                        <SquarePen className="w-4 h-4"/>
                    </button>

                    <button
                        type="button"
                        onClick={onExpandAndFocusSearch}
                        aria-label="搜索历史对话"
                        onMouseEnter={(e) => onShowTooltip(e, '搜索历史对话')}
                        onMouseLeave={onClearTooltip}
                        onFocus={(e) => onShowTooltip(e, '搜索历史对话')}
                        onBlur={onClearTooltip}
                        className="w-10 h-10 inline-flex items-center justify-center rounded-sm text-(--text-muted) hover:text-(--text) hover:bg-(--state-hover-overlay) transition-colors cursor-pointer"
                    >
                        <Search className="w-4 h-4"/>
                    </button>

                    <div aria-hidden="true" className="w-6 h-px my-1.5 bg-(--border)"/>

                    <button
                        type="button"
                        onClick={handleOpenSources}
                        disabled={bridge.streaming}
                        aria-label="知识来源"
                        onMouseEnter={(e) =>
                            onShowTooltip(
                                e,
                                '知识来源',
                                `${bridge.selectedKbCount}/${bridge.totalKbCount}`,
                            )
                        }
                        onMouseLeave={onClearTooltip}
                        onFocus={(e) =>
                            onShowTooltip(
                                e,
                                '知识来源',
                                `${bridge.selectedKbCount}/${bridge.totalKbCount}`,
                            )
                        }
                        onBlur={onClearTooltip}
                        className="w-10 h-10 inline-flex items-center justify-center rounded-sm text-(--text-muted) hover:text-(--text) hover:bg-(--state-hover-overlay) transition-colors disabled:opacity-45 cursor-pointer"
                    >
                        <Database className="w-4 h-4"/>
                    </button>

                    <button
                        type="button"
                        onClick={handleUpload}
                        aria-label="上传文档"
                        onMouseEnter={(e) => onShowTooltip(e, '上传文档')}
                        onMouseLeave={onClearTooltip}
                        onFocus={(e) => onShowTooltip(e, '上传文档')}
                        onBlur={onClearTooltip}
                        className="w-10 h-10 inline-flex items-center justify-center rounded-sm text-(--text-muted) hover:text-(--text) hover:bg-(--state-hover-overlay) transition-colors cursor-pointer"
                    >
                        <Upload className="w-4 h-4"/>
                    </button>
                </nav>
            ) : (
                <>
                    {/* 新对话 + 搜索 */}
                    <div className="px-3 pt-3 pb-2 space-y-2 shrink-0">
                        <button
                            type="button"
                            onClick={handleNewSession}
                            disabled={bridge.streaming}
                            className="w-full h-9 px-3 rounded-lg border border-(--border) bg-(--surface) hover:bg-(--surface-sunken) hover:border-(--border-color-strong) text-(--text) text-xs font-semibold flex items-center justify-between transition-colors disabled:opacity-45 cursor-pointer"
                        >
                            <span className="inline-flex items-center gap-2">
                                <SquarePen className="w-3.5 h-3.5"/>
                                新对话
                            </span>
                            <span className="font-mono text-[10px] text-(--text-muted) tabular-nums">
                                {bridge.sessions.length > 0 ? bridge.sessions.length : ''}
                            </span>
                        </button>

                        <div className="relative">
                            <Search
                                className="w-3.5 h-3.5 text-(--text-muted) absolute left-2.5 top-1/2 -translate-y-1/2 pointer-events-none"/>
                            <input
                                ref={searchInputRef}
                                type="text"
                                value={query}
                                onChange={(e) => setQuery(e.target.value)}
                                placeholder="搜索历史对话..."
                                aria-label="搜索历史对话"
                                className="w-full h-8 pl-8 pr-7 rounded-lg text-xs bg-(--surface-sunken) border border-transparent focus:border-(--border-color-strong) focus:bg-(--surface) text-(--text) placeholder:text-(--text-muted) focus:outline-none transition-colors"
                            />
                            {query && (
                                <button
                                    type="button"
                                    onClick={() => setQuery('')}
                                    aria-label="清空搜索"
                                    className="absolute right-2 top-1/2 -translate-y-1/2 text-(--text-muted) hover:text-(--text) cursor-pointer"
                                >
                                    <X className="w-3 h-3"/>
                                </button>
                            )}
                        </div>
                    </div>

                    {/* 历史对话时间轴列表 */}
                    <nav
                        aria-label="对话历史列表"
                        className="flex-1 overflow-y-auto scrollbar-thin px-2 py-1.5 space-y-4"
                    >
                        {bridge.loadingSessions && bridge.sessions.length === 0 ? (
                            <div className="px-1 space-y-1.5 animate-pulse">
                                {[0, 1, 2, 3, 4].map((i) => (
                                    <div key={i} className="h-8 rounded-lg bg-(--skeleton-bg)"/>
                                ))}
                            </div>
                        ) : sections.length === 0 ? (
                            <div className="px-3 py-10 text-center space-y-2">
                                <MessageSquare className="w-5 h-5 mx-auto text-(--text-disabled)"/>
                                <p className="text-xs text-(--text-muted)">
                                    {query ? '未找到匹配的对话' : '暂无历史对话'}
                                </p>
                                {!query && (
                                    <p className="text-[11px] text-(--text-disabled)">
                                        在右侧输入问题即可自动沉淀记录
                                    </p>
                                )}
                            </div>
                        ) : (
                            sections.map((section) => (
                                <div key={section.id} className="space-y-0.5">
                                    <div
                                        className="px-2.5 mb-1 text-[11px] font-medium text-(--text-muted) tracking-wide">
                                        {section.label}
                                    </div>
                                    {section.items.map((session) => {
                                        const isActive = bridge.currentSessionId === session.id;
                                        return (
                                            <div
                                                key={session.id}
                                                onClick={() => handleSelectSession(session.id)}
                                                role="button"
                                                tabIndex={0}
                                                onKeyDown={(e) => {
                                                    if (e.key === 'Enter' || e.key === ' ') {
                                                        e.preventDefault();
                                                        handleSelectSession(session.id);
                                                    }
                                                }}
                                                title={session.title}
                                                className={[
                                                    'group relative flex items-center h-9 px-2.5 rounded-lg text-[13px] transition-colors cursor-pointer select-none',
                                                    isActive
                                                        ? 'bg-(--surface-sunken) text-(--text) font-medium'
                                                        : 'text-(--text-subtle) hover:bg-(--state-hover-overlay) hover:text-(--text)',
                                                ].join(' ')}
                                            >
                                                {isActive && (
                                                    <span
                                                        aria-hidden="true"
                                                        className="absolute left-0 top-2 bottom-2 w-0.5 rounded-full bg-(--text)"
                                                    />
                                                )}

                                                <div className="flex items-center gap-1.5 min-w-0 flex-1 pr-1">
                                                    {session.isPinned && (
                                                        <Pin
                                                            className="w-3 h-3 text-(--text-muted) fill-current shrink-0"/>
                                                    )}
                                                    <span className="truncate">{session.title}</span>
                                                </div>

                                                {/* 悬停/激活浮现操作条，平时不挤压标题宽度 */}
                                                <div
                                                    className={[
                                                        'absolute right-1 top-1/2 -translate-y-1/2 flex items-center gap-0.5 pl-6 py-0.5 rounded-r-lg transition-opacity',
                                                        isActive
                                                            ? 'opacity-100 bg-gradient-to-l from-(--surface-sunken) from-80% to-transparent'
                                                            : 'opacity-0 group-hover:opacity-100 focus-within:opacity-100 bg-gradient-to-l from-(--surface) from-80% to-transparent',
                                                    ].join(' ')}
                                                >
                                                    <button
                                                        type="button"
                                                        onClick={(e) => {
                                                            e.stopPropagation();
                                                            bridge.onTogglePin(session.id);
                                                        }}
                                                        aria-label={session.isPinned ? '取消置顶' : '置顶对话'}
                                                        title={session.isPinned ? '取消置顶' : '置顶'}
                                                        className="w-6 h-6 inline-flex items-center justify-center rounded text-(--text-muted) hover:text-(--text) hover:bg-(--surface-sunken) cursor-pointer"
                                                    >
                                                        <Pin
                                                            className={`w-3 h-3 ${session.isPinned ? 'fill-current text-(--text)' : ''}`}
                                                        />
                                                    </button>
                                                    <button
                                                        type="button"
                                                        onClick={(e) => {
                                                            e.stopPropagation();
                                                            bridge.onRenameSession(session.id, session.title);
                                                        }}
                                                        aria-label="重命名对话"
                                                        title="重命名"
                                                        className="w-6 h-6 inline-flex items-center justify-center rounded text-(--text-muted) hover:text-(--text) hover:bg-(--surface-sunken) cursor-pointer"
                                                    >
                                                        <Edit3 className="w-3 h-3"/>
                                                    </button>
                                                    <button
                                                        type="button"
                                                        onClick={(e) => {
                                                            e.stopPropagation();
                                                            bridge.onDeleteSession(session.id, session.title);
                                                        }}
                                                        aria-label="删除对话"
                                                        title="删除"
                                                        className="w-6 h-6 inline-flex items-center justify-center rounded text-(--text-muted) hover:text-(--danger) hover:bg-(--danger-soft) cursor-pointer"
                                                    >
                                                        <Trash2 className="w-3 h-3"/>
                                                    </button>
                                                </div>
                                            </div>
                                        );
                                    })}
                                </div>
                            ))
                        )}
                    </nav>

                    {/* 知识来源快捷入口 */}
                    <div className="px-3 py-2 border-t border-(--border) shrink-0">
                        <div className="flex items-center gap-1.5">
                            <button
                                type="button"
                                onClick={handleOpenSources}
                                disabled={bridge.streaming}
                                className="flex-1 min-w-0 h-8 px-2.5 rounded-lg bg-(--surface-sunken) hover:bg-(--state-hover-overlay) text-xs font-medium text-(--text-subtle) hover:text-(--text) flex items-center justify-between gap-2 transition-colors disabled:opacity-45 cursor-pointer"
                            >
                                <span className="inline-flex items-center gap-1.5 truncate">
                                    <Database className="w-3.5 h-3.5 shrink-0"/>
                                    <span className="truncate">知识来源</span>
                                </span>
                                <span
                                    className="font-mono text-[11px] tabular-nums text-(--text) shrink-0">
                                    {bridge.selectedKbCount}/{bridge.totalKbCount}
                                </span>
                            </button>
                            <button
                                type="button"
                                onClick={handleUpload}
                                title="上传新文档"
                                aria-label="上传文档"
                                className="w-8 h-8 inline-flex items-center justify-center rounded-lg border border-(--border) text-(--text-subtle) hover:text-(--text) hover:bg-(--surface-sunken) transition-colors shrink-0 cursor-pointer"
                            >
                                <Upload className="w-3.5 h-3.5"/>
                            </button>
                        </div>
                    </div>
                </>
            )}

            {/* 底部账号与外观条（与主侧边栏保持视觉锚点一致） */}
            {collapsed ? (
                <div className="p-2 border-t border-(--border) flex flex-col items-center gap-1 shrink-0">
                    <div
                        tabIndex={0}
                        role="img"
                        aria-label={`${userName} (${userRoleLabel})`}
                        onMouseEnter={(e) => onShowTooltip(e, userName, isAdmin ? '管理员' : '个人')}
                        onMouseLeave={onClearTooltip}
                        onFocus={(e) => onShowTooltip(e, userName, isAdmin ? '管理员' : '个人')}
                        onBlur={onClearTooltip}
                        className="w-8 h-8 my-1 rounded-full bg-(--primary) text-(--on-primary) text-xs font-semibold flex items-center justify-center shrink-0 select-none"
                    >
                        {userInitial}
                    </div>

                    <div aria-hidden="true" className="w-6 h-px bg-(--border) my-0.5"/>

                    <button
                        type="button"
                        onClick={onToggleTheme}
                        aria-label={theme === 'dark' ? '切换浅色模式' : '切换深色模式'}
                        onMouseEnter={(e) =>
                            onShowTooltip(e, theme === 'dark' ? '切换浅色模式' : '切换深色模式')
                        }
                        onMouseLeave={onClearTooltip}
                        onFocus={(e) =>
                            onShowTooltip(e, theme === 'dark' ? '切换浅色模式' : '切换深色模式')
                        }
                        onBlur={onClearTooltip}
                        className="w-9 h-9 inline-flex items-center justify-center rounded-sm text-(--text-subtle) hover:text-(--text) hover:bg-(--surface-sunken) transition-colors cursor-pointer"
                    >
                        {theme === 'dark' ? <Sun className="w-4 h-4"/> : <Moon className="w-4 h-4"/>}
                    </button>

                    <button
                        type="button"
                        onClick={onCycleDensity}
                        aria-label={`界面密度：${densityLabel}，点击切换`}
                        onMouseEnter={(e) =>
                            onShowTooltip(e, `界面密度 · ${densityLabel}`, '点击切换')
                        }
                        onMouseLeave={onClearTooltip}
                        onFocus={(e) =>
                            onShowTooltip(e, `界面密度 · ${densityLabel}`, '点击切换')
                        }
                        onBlur={onClearTooltip}
                        className="w-9 h-9 inline-flex items-center justify-center rounded-sm text-(--text-subtle) hover:text-(--text) hover:bg-(--surface-sunken) transition-colors cursor-pointer"
                    >
                        <SlidersHorizontal className="w-4 h-4"/>
                    </button>

                    <button
                        type="button"
                        onClick={onLogout}
                        aria-label="退出登录"
                        onMouseEnter={(e) => onShowTooltip(e, '退出登录')}
                        onMouseLeave={onClearTooltip}
                        onFocus={(e) => onShowTooltip(e, '退出登录')}
                        onBlur={onClearTooltip}
                        className="w-9 h-9 inline-flex items-center justify-center rounded-sm text-(--text-muted) hover:text-(--danger) hover:bg-(--danger-soft) transition-colors cursor-pointer"
                    >
                        <LogOut className="w-4 h-4"/>
                    </button>
                </div>
            ) : (
                <div className="p-3 border-t border-(--border) space-y-2 shrink-0">
                    <div className="flex items-center gap-2.5 px-2 py-1">
                        <div
                            className="w-7 h-7 rounded-full bg-(--primary) text-(--on-primary) text-xs font-semibold flex items-center justify-center shrink-0">
                            {userInitial}
                        </div>
                        <div className="min-w-0 flex-1">
                            <p className="text-sm font-medium text-(--text) truncate leading-tight">
                                {userName}
                            </p>
                            <p className="text-[11px] text-(--text-muted) leading-tight mt-0.5">
                                {userRoleLabel}
                            </p>
                        </div>
                    </div>

                    <div className="flex items-center justify-between gap-1 px-1">
                        <button
                            type="button"
                            onClick={onToggleTheme}
                            title={theme === 'dark' ? '切换浅色模式' : '切换深色模式'}
                            className="flex-1 h-8 inline-flex items-center justify-center gap-1.5 rounded-sm text-xs text-(--text-subtle) hover:text-(--text) hover:bg-(--surface-sunken) transition-colors cursor-pointer"
                        >
                            {theme === 'dark' ? <Sun className="w-3.5 h-3.5"/> : <Moon className="w-3.5 h-3.5"/>}
                            <span>{theme === 'dark' ? '浅色' : '深色'}</span>
                        </button>

                        <button
                            type="button"
                            onClick={onCycleDensity}
                            title={`当前密度：${densityLabel}，点击切换`}
                            className="flex-1 h-8 inline-flex items-center justify-center gap-1.5 rounded-sm text-xs text-(--text-subtle) hover:text-(--text) hover:bg-(--surface-sunken) transition-colors cursor-pointer"
                        >
                            <SlidersHorizontal className="w-3.5 h-3.5"/>
                            <span>{densityLabel}</span>
                        </button>

                        <button
                            type="button"
                            onClick={onLogout}
                            title="退出登录"
                            aria-label="退出登录"
                            className="w-8 h-8 inline-flex items-center justify-center rounded-sm text-(--text-muted) hover:text-(--danger) hover:bg-(--danger-soft) transition-colors shrink-0 cursor-pointer"
                        >
                            <LogOut className="w-3.5 h-3.5"/>
                        </button>
                    </div>
                </div>
            )}
        </>
    );
}
