import {type ComponentType, Suspense, useEffect, useState} from 'react';
import {Link, Outlet, useLocation, useNavigate} from 'react-router-dom';
import {motion} from 'framer-motion';
import {
    BookOpen,
    Calendar,
    ChevronRight,
    Database,
    FileStack,
    LogOut,
    Menu,
    MessageSquare,
    Moon,
    Settings,
    ShieldCheck,
    Sparkles,
    Sun,
    User as UserIcon,
    Users,
    X,
} from 'lucide-react';
import {type Density, useTheme} from '../hooks/useTheme';
import {useAuth} from '../context/AuthContext';
import {Badge, SegmentedControl} from './ui';
import UnifiedInterviewModal, {type UnifiedInterviewConfig} from './UnifiedInterviewModal';
import PageLoading from './PageLoading';
import {ROUTES} from '../constants/routes';

interface NavItem {
    id: string;
    path: string;
    label: string;
    icon: ComponentType<{ className?: string }>;
    description?: string;
}

interface NavGroup {
    id: string;
    title: string;
    items: NavItem[];
}

const DENSITY_OPTIONS: { value: Density; label: string }[] = [
    {value: 'compact', label: '紧凑'},
    {value: 'comfortable', label: '舒适'},
    {value: 'spacious', label: '宽松'},
];

export default function Layout() {
    const location = useLocation();
    const currentPath = location.pathname;
    const navigate = useNavigate();
    const {theme, toggleTheme, density, setDensity} = useTheme();
    const {user, isAdmin, logout} = useAuth();
    const [mobileMenuOpen, setMobileMenuOpen] = useState(false);

    const [interviewModalPreset, setInterviewModalPreset] = useState<{
        defaultMode: 'text' | 'voice';
        defaultResumeId?: number;
        title: string;
        subtitle: string;
        startButtonText: string;
    } | null>(null);

    // 路由切换时自动关闭移动端抽屉
    useEffect(() => {
        setMobileMenuOpen(false);
    }, [currentPath]);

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

    const navGroups: NavGroup[] = [
        {
            id: 'interview',
            title: '面试准备',
            items: [
                {id: 'resumes', path: '/history', label: '简历管理', icon: FileStack, description: '管理简历，AI 分析'},
                {
                    id: 'interview-hub',
                    path: '/interview-hub',
                    label: '模拟面试',
                    icon: Sparkles,
                    description: '文字/语音面试练习'
                },
                {id: 'interviews', path: '/interviews', label: '面试记录', icon: Users, description: '查看面试历史'},
                {
                    id: 'interview-schedule',
                    path: '/interview-schedule',
                    label: '面试日程',
                    icon: Calendar,
                    description: '管理面试安排'
                },
            ],
        },
        {
            id: 'knowledge',
            title: '知识库',
            items: [
                {
                    id: 'kb-manage',
                    path: '/knowledgebase',
                    label: '知识库管理',
                    icon: Database,
                    description: '管理知识文档'
                },
                {
                    id: 'kb-interview',
                    path: '/knowledgebase-interview',
                    label: '知识库面试',
                    icon: BookOpen,
                    description: '题库维护与面试'
                },
                {
                    id: 'chat',
                    path: '/knowledgebase/chat',
                    label: '问答助手',
                    icon: MessageSquare,
                    description: '基于知识库问答'
                },
            ],
        },
        {
            id: 'system',
            title: '系统',
            items: [
                {
                    id: 'settings',
                    path: '/settings',
                    label: 'AI 配置中心',
                    icon: Settings,
                    description: '供应商、模型与偏好'
                },
            ],
        },
    ];

    const isActive = (path: string) => {
        if (path.startsWith('#')) return false;
        if (path === '/history') {
            return currentPath === '/history'
                || currentPath === '/'
                || currentPath.startsWith('/history/')
                || currentPath === '/upload';
        }
        if (path === '/interview-hub') {
            return currentPath === '/interview-hub'
                || currentPath === ROUTES.interview
                || currentPath.startsWith('/interview/')
                || currentPath.startsWith('/voice-interview');
        }
        if (path === '/knowledgebase') {
            return currentPath === '/knowledgebase' || currentPath === '/knowledgebase/upload';
        }
        return currentPath.startsWith(path);
    };

    const sidebarContent = (
        <>
            {/* Brand Header */}
            <div className="px-5 py-5 border-b border-(--border) flex items-center justify-between">
                <Link to="/history" className="flex items-center gap-3 min-w-0">
                    <div
                        className="w-9 h-9 rounded-xl flex items-center justify-center text-white shrink-0 shadow-(--shadow-sm)"
                        style={{background: 'var(--gradient-ai)'}}
                    >
                        <Sparkles className="w-4 h-4"/>
                    </div>
                    <div className="min-w-0">
            <span className="text-base font-bold text-(--text) tracking-tight block truncate">
              IntGuide
            </span>
                        <span className="text-xs text-(--text-muted) block truncate">
              AI 智能面试助手
            </span>
                    </div>
                </Link>

                <button
                    type="button"
                    onClick={() => setMobileMenuOpen(false)}
                    aria-label="关闭导航菜单"
                    className="lg:hidden p-1.5 rounded-lg text-(--text-muted) hover:bg-(--surface-sunken)"
                >
                    <X className="w-5 h-5"/>
                </button>
            </div>

            {/* 导航菜单 */}
            <nav className="flex-1 p-3.5 overflow-y-auto scrollbar-thin">
                <div className="space-y-5">
                    {navGroups.map((group) => (
                        <div key={group.id}>
                            <div className="px-3 mb-1.5">
                <span className="text-[11px] font-semibold text-(--text-muted) uppercase tracking-wider">
                  {group.title}
                </span>
                            </div>
                            <div className="space-y-1">
                                {group.items.map((item) => {
                                    const active = isActive(item.path);
                                    return (
                                        <Link
                                            key={item.id}
                                            to={item.path}
                                            className={[
                                                'group relative flex items-center gap-3 px-3 py-2 rounded-md transition-colors',
                                                active
                                                    ? 'bg-(--primary) text-(--on-primary)'
                                                    : 'text-(--text-subtle) hover:bg-(--surface-sunken) hover:text-(--text)',
                                            ].join(' ')}
                                        >
                                            <div
                                                className={[
                                                    'w-8 h-8 rounded-sm flex items-center justify-center shrink-0 transition-colors',
                                                    active
                                                        ? 'bg-white/15 text-(--on-primary)'
                                                        : 'bg-(--surface-sunken) text-(--text-muted) group-hover:text-(--text)',
                                                ].join(' ')}
                                            >
                                                <item.icon className="w-4 h-4"/>
                                            </div>
                                            <div className="flex-1 min-w-0">
                        <span className={`text-sm block truncate ${active ? 'font-semibold' : 'font-medium'}`}>
                          {item.label}
                        </span>
                                                {item.description && (
                                                    <span
                                                        className={[
                                                            'text-xs truncate block',
                                                            active ? 'opacity-75' : 'text-(--text-muted)',
                                                        ].join(' ')}
                                                    >
                            {item.description}
                          </span>
                                                )}
                                            </div>
                                            {active && <ChevronRight className="w-4 h-4 opacity-70 shrink-0"/>}
                                        </Link>
                                    );
                                })}
                            </div>
                        </div>
                    ))}
                </div>
            </nav>

            {/* 底部：用户账户与快捷偏好区 */}
            <div className="p-3.5 border-t border-(--border) space-y-3 bg-(--surface)">
                {/* 快捷外观与密度 */}
                <div className="space-y-2">
                    <div className="flex items-center justify-between gap-2">
                        <span className="text-xs text-(--text-muted)">界面外观</span>
                        <button
                            type="button"
                            onClick={toggleTheme}
                            className="inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full text-xs font-medium bg-(--surface-sunken) text-(--text) border border-(--border) hover:opacity-85 transition-opacity cursor-pointer"
                        >
                            {theme === 'dark' ? (
                                <>
                                    <Sun className="w-3.5 h-3.5"/>
                                    <span>浅色</span>
                                </>
                            ) : (
                                <>
                                    <Moon className="w-3.5 h-3.5"/>
                                    <span>深色</span>
                                </>
                            )}
                        </button>
                    </div>
                    <SegmentedControl
                        size="sm"
                        fullWidth
                        value={density}
                        options={DENSITY_OPTIONS}
                        onChange={setDensity}
                    />
                </div>

                {/* 用户卡片与退出登录 */}
                <div
                    className="p-2.5 rounded-md bg-(--surface-sunken) border border-(--border) flex items-center justify-between gap-2">
                    <div className="flex items-center gap-2.5 min-w-0">
                        <div
                            className="w-8 h-8 rounded-full bg-(--primary) text-(--on-primary) flex items-center justify-center shrink-0">
                            {isAdmin ? <ShieldCheck className="w-4 h-4"/> : <UserIcon className="w-4 h-4"/>}
                        </div>
                        <div className="min-w-0">
                            <p className="text-sm font-semibold text-(--text) truncate">
                                {user?.username ?? '未登录'}
                            </p>
                            <Badge variant={isAdmin ? 'ai' : 'neutral'}
                                   className="mt-0.5 min-h-5! px-2! text-[10px]!">
                                {isAdmin ? 'ADMIN 管理员' : 'USER 个人'}
                            </Badge>
                        </div>
                    </div>

                    <button
                        type="button"
                        onClick={() => logout()}
                        title="退出登录"
                        aria-label="退出登录"
                        className="p-2 rounded-full text-(--text-muted) hover:text-(--danger) hover:bg-(--danger-soft) transition-colors shrink-0 cursor-pointer"
                    >
                        <LogOut className="w-4 h-4"/>
                    </button>
                </div>
            </div>
        </>
    );

    return (
        <div className="min-h-screen bg-(--bg) text-(--text) flex flex-col lg:flex-row">
            {/* 移动端顶栏（< 1024px） */}
            <header
                style={{height: 'var(--size-header)', zIndex: 'var(--z-sticky)'}}
                className="lg:hidden sticky top-0 flex items-center justify-between px-4 bg-(--surface) border-b border-(--border)"
            >
                <button
                    type="button"
                    onClick={() => setMobileMenuOpen(true)}
                    aria-label="打开导航菜单"
                    className="p-2 -ml-2 rounded-lg text-(--text) hover:bg-(--surface-sunken)"
                >
                    <Menu className="w-5 h-5"/>
                </button>
                <Link to="/history" className="flex items-center gap-2 font-semibold text-sm">
                    <Sparkles className="w-4 h-4"/>
                    <span>IntGuide</span>
                </Link>
                <button
                    type="button"
                    onClick={toggleTheme}
                    aria-label="切换主题"
                    className="p-2 -mr-2 rounded-lg text-(--text-muted) hover:text-(--text)"
                >
                    {theme === 'dark' ? <Sun className="w-4 h-4"/> : <Moon className="w-4 h-4"/>}
                </button>
            </header>

            {/* 桌面端固定侧边栏（>= 1024px） */}
            <aside
                style={{width: 'var(--size-sidebar)', zIndex: 'var(--z-sticky)'}}
                className="hidden lg:flex fixed left-0 top-0 h-screen bg-(--surface) border-r border-(--border) flex-col"
            >
                {sidebarContent}
            </aside>

            {/* 移动端抽屉侧边栏 */}
            {mobileMenuOpen && (
                <div className="lg:hidden fixed inset-0" style={{zIndex: 'var(--z-drawer)'}}>
                    <div
                        className="fixed inset-0"
                        style={{zIndex: 'var(--z-overlay)', backgroundColor: 'var(--scrim-default)'}}
                        onClick={() => setMobileMenuOpen(false)}
                    />
                    <aside
                        style={{width: 'var(--size-sidebar)', zIndex: 'var(--z-drawer)'}}
                        className="fixed left-0 top-0 h-screen bg-(--surface) border-r border-(--border) flex flex-col shadow-(--shadow-lg)"
                    >
                        {sidebarContent}
                    </aside>
                </div>
            )}

            {/* 主内容区 */}
            <main
                className="flex-1 lg:ml-(--size-sidebar) min-h-screen px-4 py-6 sm:px-6 lg:px-8 lg:py-8 overflow-x-hidden">
                <div className="mx-auto w-full" style={{maxWidth: 'var(--container-page)'}}>
                    <motion.div
                        key={currentPath}
                        initial={{opacity: 0, y: 12}}
                        animate={{opacity: 1, y: 0}}
                        transition={{duration: 0.2}}
                    >
                        <Suspense fallback={<PageLoading/>}>
                            <Outlet context={{openInterviewModalWithResume}}/>
                        </Suspense>
                    </motion.div>
                </div>
            </main>

            {/* 统一面试弹窗 */}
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
