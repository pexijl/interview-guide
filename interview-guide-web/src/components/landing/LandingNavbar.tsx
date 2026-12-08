import {useState} from 'react';
import {Link} from 'react-router-dom';
import {ArrowRight, Menu, Moon, Sun, X} from 'lucide-react';
import {ROUTES} from '../../constants/routes';
import {useAuth} from '../../context/AuthContext';
import {useTheme} from '../../hooks/useTheme';
import {Button} from '../ui';

const NAV_LINKS = [
    {href: '#features', label: '核心能力'},
    {href: '#workflow', label: '备考闭环'},
    {href: '#skills', label: '岗位方向'},
    {href: '#architecture', label: '隐私与底座'},
] as const;

export default function LandingNavbar() {
    const {status, user} = useAuth();
    const {theme, toggleTheme} = useTheme();
    const [mobileMenuOpen, setMobileMenuOpen] = useState(false);

    const isAuthenticated = status === 'authenticated';

    return (
        <header className="sticky top-0 z-(--z-sticky) border-b border-(--border-color-subtle) ui-material">
            <div
                className="mx-auto max-w-(--container-page) h-16 px-4 sm:px-6 lg:px-8 flex items-center justify-between gap-4">
                {/* 品牌标识 */}
                <Link
                    to={ROUTES.landing}
                    className="inline-flex items-center gap-2.5 shrink-0 group"
                >
                    <span
                        aria-hidden="true"
                        className="w-3 h-3 rounded-full shrink-0 transition-transform duration-200 group-hover:scale-110"
                        style={{background: 'var(--gradient-ai)'}}
                    />
                    <span className="font-semibold text-[16px] tracking-tight text-(--text)">
                        IntGuide
                    </span>
                    <span
                        className="hidden sm:inline-flex items-center px-2 py-0.5 rounded-full text-[11px] font-medium bg-(--surface-sunken) text-(--text-muted) border border-(--border)">
                        AI 面试官
                    </span>
                </Link>

                {/* 桌面端锚点导航 */}
                <nav aria-label="页面导览" className="hidden md:flex items-center gap-1">
                    {NAV_LINKS.map((item) => (
                        <a
                            key={item.href}
                            href={item.href}
                            className="px-3.5 py-2 rounded-full text-sm font-medium text-(--text-subtle) hover:text-(--text) hover:bg-(--state-hover-overlay) transition-colors"
                        >
                            {item.label}
                        </a>
                    ))}
                </nav>

                {/* 右侧操作区 */}
                <div className="flex items-center gap-2">
                    <button
                        type="button"
                        onClick={toggleTheme}
                        aria-label={theme === 'dark' ? '切换浅色模式' : '切换深色模式'}
                        title={theme === 'dark' ? '切换浅色模式' : '切换深色模式'}
                        className="w-9 h-9 rounded-full inline-flex items-center justify-center text-(--text-subtle) hover:text-(--text) hover:bg-(--state-hover-overlay) transition-colors cursor-pointer"
                    >
                        {theme === 'dark' ? <Sun className="w-4 h-4"/> : <Moon className="w-4 h-4"/>}
                    </button>

                    <div className="hidden sm:flex items-center gap-2">
                        {isAuthenticated ? (
                            <Link to={ROUTES.home}>
                                <Button variant="primary" size="sm">
                                    <span>进入工作台</span>
                                    {user?.username && (
                                        <span className="opacity-70 font-normal">· {user.username}</span>
                                    )}
                                    <ArrowRight className="w-3.5 h-3.5"/>
                                </Button>
                            </Link>
                        ) : (
                            <>
                                <Link to={ROUTES.login}>
                                    <Button variant="ghost" size="sm">登录</Button>
                                </Link>
                                <Link to={`${ROUTES.login}?mode=register`}>
                                    <Button variant="primary" size="sm">
                                        <span>免费开始</span>
                                        <ArrowRight className="w-3.5 h-3.5"/>
                                    </Button>
                                </Link>
                            </>
                        )}
                    </div>

                    <button
                        type="button"
                        onClick={() => setMobileMenuOpen((prev) => !prev)}
                        aria-label={mobileMenuOpen ? '关闭菜单' : '打开菜单'}
                        aria-expanded={mobileMenuOpen}
                        className="md:hidden w-9 h-9 rounded-full inline-flex items-center justify-center text-(--text-subtle) hover:text-(--text) hover:bg-(--surface-sunken) transition-colors cursor-pointer"
                    >
                        {mobileMenuOpen ? <X className="w-4 h-4"/> : <Menu className="w-4 h-4"/>}
                    </button>
                </div>
            </div>

            {/* 移动端展开菜单 */}
            {mobileMenuOpen && (
                <div className="md:hidden border-t border-(--border) bg-(--surface) px-4 py-4 space-y-3">
                    <nav aria-label="移动端导览" className="flex flex-col space-y-1">
                        {NAV_LINKS.map((item) => (
                            <a
                                key={item.href}
                                href={item.href}
                                onClick={() => setMobileMenuOpen(false)}
                                className="px-3 py-2.5 rounded-lg text-sm font-medium text-(--text-subtle) hover:text-(--text) hover:bg-(--surface-sunken) transition-colors"
                            >
                                {item.label}
                            </a>
                        ))}
                    </nav>

                    <div className="pt-3 border-t border-(--border) flex flex-col gap-2">
                        {isAuthenticated ? (
                            <Link to={ROUTES.home} onClick={() => setMobileMenuOpen(false)}>
                                <Button variant="primary" fullWidth>
                                    <span>进入工作台</span>
                                    <ArrowRight className="w-4 h-4"/>
                                </Button>
                            </Link>
                        ) : (
                            <>
                                <Link to={`${ROUTES.login}?mode=register`} onClick={() => setMobileMenuOpen(false)}>
                                    <Button variant="primary" fullWidth>
                                        <span>免费注册开始</span>
                                        <ArrowRight className="w-4 h-4"/>
                                    </Button>
                                </Link>
                                <Link to={ROUTES.login} onClick={() => setMobileMenuOpen(false)}>
                                    <Button variant="secondary" fullWidth>已有账号登录</Button>
                                </Link>
                            </>
                        )}
                    </div>
                </div>
            )}
        </header>
    );
}
