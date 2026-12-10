import {
    type ComponentType,
    type FocusEvent,
    type MouseEvent,
    Suspense,
    useCallback,
    useEffect,
    useMemo,
    useRef,
    useState,
} from 'react';
import {Link, Outlet, useLocation, useNavigate} from 'react-router-dom';
import {
    BookOpen,
    Calendar,
    ClipboardCheck,
    Database,
    FileCheck2,
    Home,
    LogOut,
    Menu,
    MessageSquare,
    Moon,
    PanelLeftClose,
    PanelLeftOpen,
    Settings,
    SlidersHorizontal,
    Sparkles,
    Sun,
    X,
} from 'lucide-react';
import {type Density, useTheme} from '../hooks/useTheme';
import {useAuth} from '../context/AuthContext';
import {KnowledgeQaSidebarProvider} from '../context/KnowledgeQaSidebarContext';
import UnifiedInterviewModal, {type UnifiedInterviewConfig} from './UnifiedInterviewModal';
import KnowledgeQaSidebar from './KnowledgeQaSidebar';
import {ROUTES} from '../constants/routes';
import PageLoading from './PageLoading.tsx';
import {
    getSidebarShortcutHint,
    readSidebarCollapsed,
    shouldToggleSidebarShortcut,
    SIDEBAR_COLLAPSED_STORAGE_KEY,
    writeSidebarCollapsed,
} from './layoutSidebar';

interface NavItem {
    id: string;
    path: string;
    label: string;
    icon: ComponentType<{ className?: string }>;
}

interface NavGroup {
    id: string;
    title: string;
    items: NavItem[];
}

interface SidebarTooltipState {
    label: string;
    hint?: string;
    top: number;
    left: number;
}

const NAV_GROUPS: NavGroup[] = [
    {
        id: 'overview',
        title: '概览',
        items: [
            {id: 'home', path: ROUTES.home, label: '首页', icon: Home},
        ],
    },
    {
        id: 'interview',
        title: '面试准备',
        items: [
            {id: 'resumes', path: '/history', label: '简历诊断', icon: FileCheck2},
            {id: 'interview-hub', path: '/interview-hub', label: '模拟面试', icon: Sparkles},
            {id: 'interviews', path: '/interviews', label: '面试复盘', icon: ClipboardCheck},
            {id: 'interview-schedule', path: '/interview-schedule', label: '面试日程', icon: Calendar},
        ],
    },
    {
        id: 'knowledge',
        title: '知识库',
        items: [
            {id: 'kb-manage', path: '/knowledgebase', label: '知识库', icon: Database},
            {id: 'kb-interview', path: '/knowledgebase-interview', label: '专项面试', icon: BookOpen},
            {id: 'chat', path: '/knowledgebase/chat', label: '知识问答', icon: MessageSquare},
        ],
    },
    {
        id: 'system',
        title: '系统',
        items: [
            {id: 'settings', path: '/settings', label: 'AI 配置中心', icon: Settings},
        ],
    },
];

const DENSITY_LABEL: Record<Density, string> = {
    compact: '紧凑',
    comfortable: '舒适',
    spacious: '宽松',
};

function isNavActive(currentPath: string, itemPath: string): boolean {
    if (itemPath === ROUTES.home) {
        return currentPath === ROUTES.home;
    }
    if (itemPath === '/history') {
        return (
            currentPath === '/history'
            || currentPath.startsWith('/history/')
            || currentPath === '/upload'
        );
    }
    if (itemPath === '/interview-hub') {
        return (
            currentPath === '/interview-hub'
            || currentPath === ROUTES.interview
            || currentPath.startsWith('/interview/')
            || currentPath.startsWith('/voice-interview')
        );
    }
    if (itemPath === '/knowledgebase') {
        return currentPath === '/knowledgebase' || currentPath === '/knowledgebase/upload';
    }
    return currentPath.startsWith(itemPath);
}

function isKnowledgeQaPath(pathname: string): boolean {
    return pathname === '/knowledgebase/chat' || pathname.startsWith('/knowledgebase/chat/');
}

export default function Layout() {
    const {pathname} = useLocation();
    const navigate = useNavigate();
    const {theme, toggleTheme, density, cycleDensity} = useTheme();
    const {user, isAdmin, logout} = useAuth();
    const [mobileMenuOpen, setMobileMenuOpen] = useState(false);
    const [desktopCollapsed, setDesktopCollapsed] = useState<boolean>(() =>
        typeof window === 'undefined' ? false : readSidebarCollapsed(window.localStorage),
    );
    const [tooltip, setTooltip] = useState<SidebarTooltipState | null>(null);

    const isKnowledgeQaRoute = isKnowledgeQaPath(pathname);
    const lastNonQaPathRef = useRef<string>(isKnowledgeQaRoute ? ROUTES.home : pathname);
    const prevIsQaRouteRef = useRef<boolean>(isKnowledgeQaRoute);
    const desktopQaSearchRef = useRef<HTMLInputElement>(null);

    const [interviewModalPreset, setInterviewModalPreset] = useState<{
        defaultMode: 'text' | 'voice';
        defaultResumeId?: number;
        title: string;
        subtitle: string;
        startButtonText: string;
    } | null>(null);

    const shortcutHint = useMemo(
        () => getSidebarShortcutHint(typeof navigator !== 'undefined' ? navigator.platform : undefined),
        [],
    );

    const toggleDesktopCollapsed = useCallback(() => {
        setTooltip(null);
        setDesktopCollapsed((prev) => {
            const next = !prev;
            if (typeof window !== 'undefined') {
                writeSidebarCollapsed(window.localStorage, next);
            }
            return next;
        });
    }, []);

    const expandAndFocusQaSearch = useCallback(() => {
        setTooltip(null);
        setDesktopCollapsed(false);
        if (typeof window !== 'undefined') {
            writeSidebarCollapsed(window.localStorage, false);
            window.setTimeout(() => {
                desktopQaSearchRef.current?.focus();
            }, 220);
        }
    }, []);

    const handleBackToWorkspace = useCallback(() => {
        setTooltip(null);
        navigate(lastNonQaPathRef.current || ROUTES.home);
    }, [navigate]);

    const openMobileDrawer = useCallback(() => {
        setMobileMenuOpen(true);
    }, []);

    const closeMobileDrawer = useCallback(() => {
        setMobileMenuOpen(false);
    }, []);

    useEffect(() => {
        setMobileMenuOpen(false);
        setTooltip(null);

        if (!isKnowledgeQaRoute) {
            lastNonQaPathRef.current = pathname;
        } else if (!prevIsQaRouteRef.current) {
            // 从主菜单进入「知识问答」时，若桌面侧边栏处于折叠态则自动展开以完整呈现 AI 对话侧边栏滑入
            setDesktopCollapsed((prev) => {
                if (!prev) return prev;
                if (typeof window !== 'undefined') {
                    writeSidebarCollapsed(window.localStorage, false);
                }
                return false;
            });
        }
        prevIsQaRouteRef.current = isKnowledgeQaRoute;
    }, [pathname, isKnowledgeQaRoute]);

    useEffect(() => {
        const handleKeyDown = (event: KeyboardEvent) => {
            const target = event.target instanceof HTMLElement
                ? {tagName: event.target.tagName, isContentEditable: event.target.isContentEditable}
                : null;
            if (!shouldToggleSidebarShortcut({
                key: event.key,
                ctrlKey: event.ctrlKey,
                metaKey: event.metaKey,
                altKey: event.altKey,
                shiftKey: event.shiftKey,
                target,
            })) {
                return;
            }
            event.preventDefault();
            toggleDesktopCollapsed();
        };

        const handleStorage = (event: StorageEvent) => {
            if (event.key === SIDEBAR_COLLAPSED_STORAGE_KEY || event.key === null) {
                setDesktopCollapsed(readSidebarCollapsed(window.localStorage));
            }
        };

        window.addEventListener('keydown', handleKeyDown);
        window.addEventListener('storage', handleStorage);
        return () => {
            window.removeEventListener('keydown', handleKeyDown);
            window.removeEventListener('storage', handleStorage);
        };
    }, [toggleDesktopCollapsed]);

    const showCollapsedTooltip = useCallback(
        (
            event: MouseEvent<HTMLElement> | FocusEvent<HTMLElement>,
            label: string,
            hint?: string,
        ) => {
            const rect = event.currentTarget.getBoundingClientRect();
            const asideRect = event.currentTarget.closest('aside')?.getBoundingClientRect();
            setTooltip({
                label,
                hint,
                top: rect.top + rect.height / 2,
                left: (asideRect ? asideRect.right : rect.right) + 10,
            });
        },
        [],
    );

    const clearTooltip = useCallback(() => {
        setTooltip(null);
    }, []);

    const openInterviewModalWithResume = (resumeId: number) => {
        setInterviewModalPreset({
            defaultMode: 'text',
            defaultResumeId: resumeId,
            title: '开始模拟面试',
            subtitle: '配置面试参数，开始练习',
            startButtonText: '开始面试',
        });
    };

    const handleInterviewStart = (config: UnifiedInterviewConfig) => {
        setInterviewModalPreset(null);
        if (config.mode === 'text') {
            navigate(ROUTES.interviewCreate(crypto.randomUUID()), {
                state: {
                    resumeId: config.resumeId,
                    interviewConfig: {
                        skillId: config.skillId,
                        difficulty: config.difficulty,
                        questionCount: config.questionCount,
                        aiProvider: config.aiProvider || undefined,
                    },
                },
            });
            return;
        }

        const params = new URLSearchParams({
            skillId: config.skillId,
            difficulty: config.difficulty,
        });
        navigate(`/voice-interview?${params.toString()}`, {
            state: {
                voiceConfig: {
                    skillId: config.skillId,
                    difficulty: config.difficulty,
                    techEnabled: true,
                    projectEnabled: true,
                    hrEnabled: true,
                    plannedDuration: config.plannedDuration,
                    resumeId: config.resumeId,
                    aiProvider: config.aiProvider || undefined,
                },
            },
        });
    };

    const userInitial = (user?.username?.[0] ?? 'U').toUpperCase();
    const userName = user?.username ?? '未登录';
    const userRoleLabel = isAdmin ? '管理员 · ADMIN' : '个人 · USER';

    const renderPrimarySidebarContent = (collapsed: boolean) => (
        <>
            {/* 品牌头 & 折叠切换 */}
            <div
                className={[
                    'h-(--size-header) flex items-center border-b border-(--border) shrink-0',
                    collapsed ? 'justify-center px-2' : 'justify-between px-4',
                ].join(' ')}
            >
                {collapsed ? (
                    <button
                        type="button"
                        onClick={toggleDesktopCollapsed}
                        onMouseEnter={(e) => showCollapsedTooltip(e, '展开侧边栏', shortcutHint)}
                        onMouseLeave={clearTooltip}
                        onFocus={(e) => showCollapsedTooltip(e, '展开侧边栏', shortcutHint)}
                        onBlur={clearTooltip}
                        aria-label="展开侧边栏"
                        aria-expanded={false}
                        className="w-10 h-10 inline-flex items-center justify-center rounded-sm text-(--text-subtle) hover:text-(--text) hover:bg-(--surface-sunken) transition-colors cursor-pointer"
                    >
                        <PanelLeftOpen className="w-4 h-4"/>
                    </button>
                ) : (
                    <>
                        <Link to={ROUTES.home} className="inline-flex items-center gap-2.5 min-w-0 pl-1">
                            <span
                                aria-hidden="true"
                                className="w-2.5 h-2.5 rounded-full shrink-0"
                                style={{background: 'var(--gradient-ai)'}}
                            />
                            <span className="font-semibold text-[15px] tracking-tight text-(--text) truncate">
                                IntGuide
                            </span>
                        </Link>

                        <button
                            type="button"
                            onClick={toggleDesktopCollapsed}
                            aria-label="收起侧边栏"
                            aria-expanded={true}
                            title={`收起侧边栏 (${shortcutHint})`}
                            className="hidden lg:inline-flex w-8 h-8 items-center justify-center rounded-sm text-(--text-muted) hover:text-(--text) hover:bg-(--surface-sunken) transition-colors shrink-0 cursor-pointer"
                        >
                            <PanelLeftClose className="w-4 h-4"/>
                        </button>

                        <button
                            type="button"
                            onClick={() => setMobileMenuOpen(false)}
                            aria-label="关闭导航菜单"
                            className="lg:hidden p-1.5 rounded-full text-(--text-muted) hover:text-(--text) hover:bg-(--surface-sunken) cursor-pointer"
                        >
                            <X className="w-4 h-4"/>
                        </button>
                    </>
                )}
            </div>

            {/* 单行克制导航 */}
            <nav
                aria-label="主导航"
                onScroll={collapsed ? clearTooltip : undefined}
                className={[
                    'flex-1 overflow-y-auto scrollbar-thin',
                    collapsed ? 'px-2 py-3 flex flex-col items-center' : 'px-3 py-4 space-y-5',
                ].join(' ')}
            >
                {NAV_GROUPS.map((group, groupIndex) => (
                    <div
                        key={group.id}
                        className={collapsed ? 'w-full flex flex-col items-center' : undefined}
                    >
                        {collapsed ? (
                            groupIndex > 0 && (
                                <div
                                    aria-hidden="true"
                                    className="w-6 h-px my-2 bg-(--border)"
                                />
                            )
                        ) : (
                            <div className="px-3 mb-1.5 text-[11px] font-medium text-(--text-muted) tracking-wide">
                                {group.title}
                            </div>
                        )}

                        <div className={collapsed ? 'space-y-1 w-full flex flex-col items-center' : 'space-y-0.5'}>
                            {group.items.map((item) => {
                                const active = isNavActive(pathname, item.path);
                                return (
                                    <Link
                                        key={item.id}
                                        to={item.path}
                                        aria-label={collapsed ? item.label : undefined}
                                        aria-current={active ? 'page' : undefined}
                                        onMouseEnter={
                                            collapsed
                                                ? (e) => showCollapsedTooltip(e, item.label)
                                                : undefined
                                        }
                                        onMouseLeave={collapsed ? clearTooltip : undefined}
                                        onFocus={
                                            collapsed
                                                ? (e) => showCollapsedTooltip(e, item.label)
                                                : undefined
                                        }
                                        onBlur={collapsed ? clearTooltip : undefined}
                                        className={[
                                            'relative flex items-center rounded-sm text-sm transition-colors',
                                            collapsed
                                                ? 'w-10 h-10 justify-center'
                                                : 'gap-2.5 h-9 px-3',
                                            active
                                                ? 'bg-(--surface-sunken) text-(--text) font-semibold'
                                                : 'text-(--text-subtle) hover:bg-(--state-hover-overlay) hover:text-(--text) font-normal',
                                        ].join(' ')}
                                    >
                                        {active && (
                                            <span
                                                aria-hidden="true"
                                                className="absolute left-0 top-2 bottom-2 w-0.5 rounded-full bg-(--text)"
                                            />
                                        )}
                                        <item.icon
                                            className={`w-4 h-4 shrink-0 ${active ? 'text-(--text)' : 'text-(--text-muted)'}`}
                                        />
                                        {!collapsed && (
                                            <span className="truncate">{item.label}</span>
                                        )}
                                    </Link>
                                );
                            })}
                        </div>
                    </div>
                ))}
            </nav>

            {/* 底部：用户信息 + 紧凑图标操作条 */}
            {collapsed ? (
                <div className="p-2 border-t border-(--border) flex flex-col items-center gap-1 shrink-0">
                    <div
                        tabIndex={0}
                        role="img"
                        aria-label={`${userName} (${userRoleLabel})`}
                        onMouseEnter={(e) => showCollapsedTooltip(e, userName, isAdmin ? '管理员' : '个人')}
                        onMouseLeave={clearTooltip}
                        onFocus={(e) => showCollapsedTooltip(e, userName, isAdmin ? '管理员' : '个人')}
                        onBlur={clearTooltip}
                        className="w-8 h-8 my-1 rounded-full bg-(--primary) text-(--on-primary) text-xs font-semibold flex items-center justify-center shrink-0 select-none"
                    >
                        {userInitial}
                    </div>

                    <div aria-hidden="true" className="w-6 h-px bg-(--border) my-0.5"/>

                    <button
                        type="button"
                        onClick={toggleTheme}
                        aria-label={theme === 'dark' ? '切换浅色模式' : '切换深色模式'}
                        onMouseEnter={(e) =>
                            showCollapsedTooltip(e, theme === 'dark' ? '切换浅色模式' : '切换深色模式')
                        }
                        onMouseLeave={clearTooltip}
                        onFocus={(e) =>
                            showCollapsedTooltip(e, theme === 'dark' ? '切换浅色模式' : '切换深色模式')
                        }
                        onBlur={clearTooltip}
                        className="w-9 h-9 inline-flex items-center justify-center rounded-sm text-(--text-subtle) hover:text-(--text) hover:bg-(--surface-sunken) transition-colors cursor-pointer"
                    >
                        {theme === 'dark' ? <Sun className="w-4 h-4"/> : <Moon className="w-4 h-4"/>}
                    </button>

                    <button
                        type="button"
                        onClick={cycleDensity}
                        aria-label={`界面密度：${DENSITY_LABEL[density]}，点击切换`}
                        onMouseEnter={(e) =>
                            showCollapsedTooltip(e, `界面密度 · ${DENSITY_LABEL[density]}`, '点击切换')
                        }
                        onMouseLeave={clearTooltip}
                        onFocus={(e) =>
                            showCollapsedTooltip(e, `界面密度 · ${DENSITY_LABEL[density]}`, '点击切换')
                        }
                        onBlur={clearTooltip}
                        className="w-9 h-9 inline-flex items-center justify-center rounded-sm text-(--text-subtle) hover:text-(--text) hover:bg-(--surface-sunken) transition-colors cursor-pointer"
                    >
                        <SlidersHorizontal className="w-4 h-4"/>
                    </button>

                    <button
                        type="button"
                        onClick={() => logout()}
                        aria-label="退出登录"
                        onMouseEnter={(e) => showCollapsedTooltip(e, '退出登录')}
                        onMouseLeave={clearTooltip}
                        onFocus={(e) => showCollapsedTooltip(e, '退出登录')}
                        onBlur={clearTooltip}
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
                            onClick={toggleTheme}
                            title={theme === 'dark' ? '切换浅色模式' : '切换深色模式'}
                            className="flex-1 h-8 inline-flex items-center justify-center gap-1.5 rounded-sm text-xs text-(--text-subtle) hover:text-(--text) hover:bg-(--surface-sunken) transition-colors cursor-pointer"
                        >
                            {theme === 'dark' ? <Sun className="w-3.5 h-3.5"/> : <Moon className="w-3.5 h-3.5"/>}
                            <span>{theme === 'dark' ? '浅色' : '深色'}</span>
                        </button>

                        <button
                            type="button"
                            onClick={cycleDensity}
                            title={`当前密度：${DENSITY_LABEL[density]}，点击切换`}
                            className="flex-1 h-8 inline-flex items-center justify-center gap-1.5 rounded-sm text-xs text-(--text-subtle) hover:text-(--text) hover:bg-(--surface-sunken) transition-colors cursor-pointer"
                        >
                            <SlidersHorizontal className="w-3.5 h-3.5"/>
                            <span>{DENSITY_LABEL[density]}</span>
                        </button>

                        <button
                            type="button"
                            onClick={() => logout()}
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

    const renderDualTrackSidebar = (collapsed: boolean, isDesktop: boolean) => (
        <div className="relative flex-1 overflow-hidden">
            {/* Layer 1: 主导航侧边栏（进入知识问答时向左滑出） */}
            <div
                aria-hidden={isKnowledgeQaRoute}
                inert={isKnowledgeQaRoute || undefined}
                data-sidebar-panel="workspace"
                className={[
                    'absolute inset-0 flex flex-col transition-[transform,opacity] duration-300 ease-(--ease-standard)',
                    isKnowledgeQaRoute
                        ? '-translate-x-full opacity-0 pointer-events-none'
                        : 'translate-x-0 opacity-100 pointer-events-auto',
                ].join(' ')}
            >
                {renderPrimarySidebarContent(collapsed)}
            </div>

            {/* Layer 2: 知识问答专属 AI 侧边栏（进入知识问答时从右滑入） */}
            <div
                aria-hidden={!isKnowledgeQaRoute}
                inert={!isKnowledgeQaRoute || undefined}
                data-sidebar-panel="knowledge-qa"
                className={[
                    'absolute inset-0 flex flex-col transition-[transform,opacity] duration-300 ease-(--ease-standard)',
                    isKnowledgeQaRoute
                        ? 'translate-x-0 opacity-100 pointer-events-auto'
                        : 'translate-x-full opacity-0 pointer-events-none',
                ].join(' ')}
            >
                <KnowledgeQaSidebar
                    collapsed={collapsed}
                    shortcutHint={shortcutHint}
                    theme={theme}
                    density={density}
                    densityLabel={DENSITY_LABEL[density]}
                    userInitial={userInitial}
                    userName={userName}
                    userRoleLabel={userRoleLabel}
                    isAdmin={isAdmin}
                    searchInputRef={isDesktop ? desktopQaSearchRef : undefined}
                    onBackToWorkspace={handleBackToWorkspace}
                    onToggleDesktopCollapsed={toggleDesktopCollapsed}
                    onExpandAndFocusSearch={expandAndFocusQaSearch}
                    onCloseMobileMenu={closeMobileDrawer}
                    onToggleTheme={toggleTheme}
                    onCycleDensity={cycleDensity}
                    onLogout={() => logout()}
                    onShowTooltip={showCollapsedTooltip}
                    onClearTooltip={clearTooltip}
                />
            </div>
        </div>
    );

    return (
        <KnowledgeQaSidebarProvider
            onOpenMobileDrawer={openMobileDrawer}
            onCloseMobileDrawer={closeMobileDrawer}
        >
            <div
                data-sidebar-collapsed={desktopCollapsed ? 'true' : 'false'}
                data-sidebar-mode={isKnowledgeQaRoute ? 'knowledge-qa' : 'workspace'}
                className="min-h-screen bg-(--bg) text-(--text) flex flex-col lg:flex-row"
            >
                {/* 移动端毛玻璃顶栏（< 1024px） */}
                <header
                    className="lg:hidden sticky top-0 z-(--z-sticky) h-(--size-header) px-4 flex items-center justify-between border-b border-(--border) ui-material">
                    <button
                        type="button"
                        onClick={() => setMobileMenuOpen(true)}
                        aria-label={isKnowledgeQaRoute ? '打开对话侧边栏' : '打开导航菜单'}
                        className="p-2 -ml-2 rounded-full text-(--text) hover:bg-(--surface-sunken) cursor-pointer"
                    >
                        <Menu className="w-5 h-5"/>
                    </button>
                    <Link to={ROUTES.home} className="inline-flex items-center gap-2 text-sm font-semibold">
                        <span
                            aria-hidden="true"
                            className="w-2 h-2 rounded-full"
                            style={{background: 'var(--gradient-ai)'}}
                        />
                        <span>{isKnowledgeQaRoute ? '知识问答' : 'IntGuide'}</span>
                    </Link>
                    <button
                        type="button"
                        onClick={toggleTheme}
                        aria-label="切换主题"
                        className="p-2 -mr-2 rounded-full text-(--text-muted) hover:text-(--text) cursor-pointer"
                    >
                        {theme === 'dark' ? <Sun className="w-4 h-4"/> : <Moon className="w-4 h-4"/>}
                    </button>
                </header>

                {/* 桌面端固定侧边栏（双轨滑动切换 + 展开 / 折叠 Icon Rail） */}
                <aside
                    aria-label="应用侧边栏"
                    className={[
                        'hidden lg:flex fixed left-0 top-0 z-(--z-sticky) h-screen bg-(--surface) border-r border-(--border) flex-col transition-[width] duration-200 ease-(--ease-standard)',
                        desktopCollapsed ? 'w-(--size-sidebar-collapsed)' : 'w-(--size-sidebar)',
                    ].join(' ')}
                >
                    {renderDualTrackSidebar(desktopCollapsed, true)}
                </aside>

                {/* 桌面端折叠态悬浮标签（固定层渲染，避免被 nav 滚动容器裁剪） */}
                {desktopCollapsed && tooltip && (
                    <div
                        role="tooltip"
                        style={{top: tooltip.top, left: tooltip.left}}
                        className="hidden lg:flex fixed z-(--z-tooltip) pointer-events-none -translate-y-1/2 items-center gap-2 px-2.5 py-1.5 rounded-sm bg-(--surface-inverse) text-(--text-inverse) text-xs font-medium shadow-(--shadow-md) whitespace-nowrap"
                    >
                        <span>{tooltip.label}</span>
                        {tooltip.hint && (
                            <span className="text-[11px] opacity-70 font-normal">
                                {tooltip.hint}
                            </span>
                        )}
                    </div>
                )}

                {/* 移动端抽屉侧边栏（始终展开态，同步双轨切换） */}
                {mobileMenuOpen && (
                    <>
                        <div
                            aria-hidden="true"
                            className="lg:hidden fixed inset-0 z-(--z-overlay) bg-(--scrim-default)"
                            onClick={() => setMobileMenuOpen(false)}
                        />
                        <aside
                            aria-label="移动端导航菜单"
                            className="lg:hidden fixed left-0 top-0 z-(--z-drawer) w-(--size-sidebar) h-screen bg-(--surface) border-r border-(--border) flex flex-col shadow-(--shadow-lg)">
                            {renderDualTrackSidebar(false, false)}
                        </aside>
                    </>
                )}

                {/* 主内容区 */}
                <main
                    className={[
                        'flex-1 min-h-screen px-4 py-6 sm:px-6 lg:px-10 lg:py-8 overflow-x-hidden transition-[margin-left] duration-200 ease-(--ease-standard)',
                        desktopCollapsed ? 'lg:ml-(--size-sidebar-collapsed)' : 'lg:ml-(--size-sidebar)',
                    ].join(' ')}
                >
                    <div className="mx-auto w-full max-w-(--container-page)">
                        <Suspense fallback={<PageLoading/>}>
                            <Outlet context={{openInterviewModalWithResume}}/>
                        </Suspense>
                    </div>
                </main>

                {/* 统一面试弹窗（保留现有 Outlet Context 契约，Milestone 4/5 再统一迁移） */}
                <UnifiedInterviewModal
                    isOpen={interviewModalPreset !== null}
                    onClose={() => setInterviewModalPreset(null)}
                    onStart={handleInterviewStart}
                    defaultMode={interviewModalPreset?.defaultMode || 'text'}
                    defaultResumeId={interviewModalPreset?.defaultResumeId}
                    hideModeSwitch={interviewModalPreset?.defaultResumeId == null}
                    title={interviewModalPreset?.title || '开始模拟面试'}
                    subtitle={interviewModalPreset?.subtitle || '选择面试模式和主题，快速开始'}
                    startButtonText={interviewModalPreset?.startButtonText || '开始面试'}
                />
            </div>
        </KnowledgeQaSidebarProvider>
    );
}
