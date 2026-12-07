import {type ComponentType, Suspense, useEffect, useState} from 'react';
import {Link, Outlet, useLocation, useNavigate} from 'react-router-dom';
import {
    BookOpen,
    Calendar,
    Database,
    FileStack,
    LogOut,
    Menu,
    MessageSquare,
    Moon,
    Settings,
    SlidersHorizontal,
    Sparkles,
    Sun,
    Users,
    X,
} from 'lucide-react';
import {type Density, useTheme} from '../hooks/useTheme';
import {useAuth} from '../context/AuthContext';
import UnifiedInterviewModal, {type UnifiedInterviewConfig} from './UnifiedInterviewModal';
import {ROUTES} from '../constants/routes';
import PageLoading from "./PageLoading.tsx";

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

const NAV_GROUPS: NavGroup[] = [
    {
        id: 'interview',
        title: '面试准备',
        items: [
            {id: 'resumes', path: '/history', label: '简历管理', icon: FileStack},
            {id: 'interview-hub', path: '/interview-hub', label: '模拟面试', icon: Sparkles},
            {id: 'interviews', path: '/interviews', label: '面试记录', icon: Users},
            {id: 'interview-schedule', path: '/interview-schedule', label: '面试日程', icon: Calendar},
        ],
    },
    {
        id: 'knowledge',
        title: '知识库',
        items: [
            {id: 'kb-manage', path: '/knowledgebase', label: '知识库管理', icon: Database},
            {id: 'kb-interview', path: '/knowledgebase-interview', label: '知识库面试', icon: BookOpen},
            {id: 'chat', path: '/knowledgebase/chat', label: '问答助手', icon: MessageSquare},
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
    if (itemPath === '/history') {
        return (
            currentPath === '/'
            || currentPath === '/history'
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

export default function Layout() {
    const {pathname} = useLocation();
    const navigate = useNavigate();
    const {theme, toggleTheme, density, cycleDensity} = useTheme();
    const {user, isAdmin, logout} = useAuth();
    const [mobileMenuOpen, setMobileMenuOpen] = useState(false);

    const [interviewModalPreset, setInterviewModalPreset] = useState<{
        defaultMode: 'text' | 'voice';
        defaultResumeId?: number;
        title: string;
        subtitle: string;
        startButtonText: string;
    } | null>(null);

    useEffect(() => {
        setMobileMenuOpen(false);
    }, [pathname]);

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
                        llmProvider: config.llmProvider,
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
                    llmProvider: config.llmProvider,
                },
            },
        });
    };

    const userInitial = (user?.username?.[0] ?? 'U').toUpperCase();

    const sidebar = (
        <>
            {/* 品牌头 */}
            <div
                className="h-[var(--size-header)] px-5 flex items-center justify-between border-b border-[var(--border)]">
                <Link to="/history" className="inline-flex items-center gap-2.5 min-w-0">
          <span
              aria-hidden="true"
              className="w-2.5 h-2.5 rounded-full shrink-0"
              style={{background: 'var(--gradient-ai)'}}
          />
                    <span className="font-semibold text-[15px] tracking-tight text-[var(--text)] truncate">
            IntGuide
          </span>
                </Link>

                <button
                    type="button"
                    onClick={() => setMobileMenuOpen(false)}
                    aria-label="关闭导航菜单"
                    className="lg:hidden p-1.5 rounded-full text-[var(--text-muted)] hover:text-[var(--text)] hover:bg-[var(--surface-sunken)] cursor-pointer"
                >
                    <X className="w-4 h-4"/>
                </button>
            </div>

            {/* 单行克制导航 */}
            <nav aria-label="主导航" className="flex-1 px-3 py-4 overflow-y-auto scrollbar-thin space-y-5">
                {NAV_GROUPS.map((group) => (
                    <div key={group.id}>
                        <div className="px-3 mb-1.5 text-[11px] font-medium text-[var(--text-muted)] tracking-wide">
                            {group.title}
                        </div>
                        <div className="space-y-0.5">
                            {group.items.map((item) => {
                                const active = isNavActive(pathname, item.path);
                                return (
                                    <Link
                                        key={item.id}
                                        to={item.path}
                                        aria-current={active ? 'page' : undefined}
                                        className={[
                                            'relative flex items-center gap-2.5 h-9 px-3 rounded-[var(--radius-sm)] text-sm transition-colors',
                                            active
                                                ? 'bg-[var(--surface-sunken)] text-[var(--text)] font-semibold'
                                                : 'text-[var(--text-subtle)] hover:bg-[var(--state-hover-overlay)] hover:text-[var(--text)] font-normal',
                                        ].join(' ')}
                                    >
                                        {active && (
                                            <span
                                                aria-hidden="true"
                                                className="absolute left-0 top-2 bottom-2 w-0.5 rounded-full bg-[var(--text)]"
                                            />
                                        )}
                                        <item.icon
                                            className={`w-4 h-4 shrink-0 ${active ? 'text-[var(--text)]' : 'text-[var(--text-muted)]'}`}
                                        />
                                        <span className="truncate">{item.label}</span>
                                    </Link>
                                );
                            })}
                        </div>
                    </div>
                ))}
            </nav>

            {/* 底部：用户信息 + 紧凑图标操作条 */}
            <div className="p-3 border-t border-[var(--border)] space-y-2">
                <div className="flex items-center gap-2.5 px-2 py-1.5">
                    <div
                        className="w-7 h-7 rounded-full bg-[var(--primary)] text-[var(--on-primary)] text-xs font-semibold flex items-center justify-center shrink-0">
                        {userInitial}
                    </div>
                    <div className="min-w-0 flex-1">
                        <p className="text-sm font-medium text-[var(--text)] truncate leading-tight">
                            {user?.username ?? '未登录'}
                        </p>
                        <p className="text-[11px] text-[var(--text-muted)] leading-tight mt-0.5">
                            {isAdmin ? '管理员 · ADMIN' : '个人 · USER'}
                        </p>
                    </div>
                </div>

                <div className="flex items-center justify-between gap-1 px-1">
                    <button
                        type="button"
                        onClick={toggleTheme}
                        title={theme === 'dark' ? '切换浅色模式' : '切换深色模式'}
                        className="flex-1 h-8 inline-flex items-center justify-center gap-1.5 rounded-[var(--radius-sm)] text-xs text-[var(--text-subtle)] hover:text-[var(--text)] hover:bg-[var(--surface-sunken)] transition-colors cursor-pointer"
                    >
                        {theme === 'dark' ? <Sun className="w-3.5 h-3.5"/> : <Moon className="w-3.5 h-3.5"/>}
                        <span>{theme === 'dark' ? '浅色' : '深色'}</span>
                    </button>

                    <button
                        type="button"
                        onClick={cycleDensity}
                        title={`当前密度：${DENSITY_LABEL[density]}，点击切换`}
                        className="flex-1 h-8 inline-flex items-center justify-center gap-1.5 rounded-[var(--radius-sm)] text-xs text-[var(--text-subtle)] hover:text-[var(--text)] hover:bg-[var(--surface-sunken)] transition-colors cursor-pointer"
                    >
                        <SlidersHorizontal className="w-3.5 h-3.5"/>
                        <span>{DENSITY_LABEL[density]}</span>
                    </button>

                    <button
                        type="button"
                        onClick={() => logout()}
                        title="退出登录"
                        aria-label="退出登录"
                        className="w-8 h-8 inline-flex items-center justify-center rounded-[var(--radius-sm)] text-[var(--text-muted)] hover:text-[var(--danger)] hover:bg-[var(--danger-soft)] transition-colors shrink-0 cursor-pointer"
                    >
                        <LogOut className="w-3.5 h-3.5"/>
                    </button>
                </div>
            </div>
        </>
    );

    return (
        <div className="min-h-screen bg-[var(--bg)] text-[var(--text)] flex flex-col lg:flex-row">
            {/* 移动端毛玻璃顶栏（< 1024px） */}
            <header
                className="lg:hidden sticky top-0 z-[var(--z-sticky)] h-[var(--size-header)] px-4 flex items-center justify-between border-b border-[var(--border)] ui-material">
                <button
                    type="button"
                    onClick={() => setMobileMenuOpen(true)}
                    aria-label="打开导航菜单"
                    className="p-2 -ml-2 rounded-full text-[var(--text)] hover:bg-[var(--surface-sunken)] cursor-pointer"
                >
                    <Menu className="w-5 h-5"/>
                </button>
                <Link to="/history" className="inline-flex items-center gap-2 text-sm font-semibold">
          <span
              aria-hidden="true"
              className="w-2 h-2 rounded-full"
              style={{background: 'var(--gradient-ai)'}}
          />
                    <span>IntGuide</span>
                </Link>
                <button
                    type="button"
                    onClick={toggleTheme}
                    aria-label="切换主题"
                    className="p-2 -mr-2 rounded-full text-[var(--text-muted)] hover:text-[var(--text)] cursor-pointer"
                >
                    {theme === 'dark' ? <Sun className="w-4 h-4"/> : <Moon className="w-4 h-4"/>}
                </button>
            </header>

            {/* 桌面端固定侧边栏 */}
            <aside
                className="hidden lg:flex fixed left-0 top-0 z-[var(--z-sticky)] w-[var(--size-sidebar)] h-screen bg-[var(--surface)] border-r border-[var(--border)] flex-col">
                {sidebar}
            </aside>

            {/* 移动端抽屉侧边栏 */}
            {mobileMenuOpen && (
                <>
                    <div
                        aria-hidden="true"
                        className="lg:hidden fixed inset-0 z-[var(--z-overlay)] bg-[var(--scrim-default)]"
                        onClick={() => setMobileMenuOpen(false)}
                    />
                    <aside
                        className="lg:hidden fixed left-0 top-0 z-[var(--z-drawer)] w-[var(--size-sidebar)] h-screen bg-[var(--surface)] border-r border-[var(--border)] flex flex-col shadow-[var(--shadow-lg)]">
                        {sidebar}
                    </aside>
                </>
            )}

            {/* 主内容区 */}
            <main
                className="flex-1 lg:ml-[var(--size-sidebar)] min-h-screen px-4 py-6 sm:px-6 lg:px-10 lg:py-8 overflow-x-hidden">
                <div className="mx-auto w-full max-w-[var(--container-page)]">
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
    );
}
