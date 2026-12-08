import {type SubmitEvent, useEffect, useMemo, useState} from 'react';
import {Link, Navigate, useNavigate, useSearchParams} from 'react-router-dom';
import {AnimatePresence, motion} from 'framer-motion';
import {
    AlertCircle,
    ArrowLeft,
    ArrowRight,
    Check,
    CheckCircle2,
    Eye,
    EyeOff,
    Info,
    Loader2,
    Lock,
    Moon,
    Sparkles,
    Sun,
    User,
} from 'lucide-react';
import {getErrorMessage} from '../api/request';
import AuthShowcasePanel from '../components/auth/AuthShowcasePanel';
import {Button} from '../components/ui';
import {ROUTES} from '../constants/routes';
import {useAuth} from '../context/AuthContext';
import {useTheme} from '../hooks/useTheme';

type AuthMode = 'login' | 'register';

function sanitizeRedirect(raw: string | null): string {
    if (!raw || !raw.startsWith('/') || raw.startsWith('//') || raw.startsWith(ROUTES.login)) {
        return ROUTES.home;
    }
    return raw;
}

const ROUTE_LABELS: Record<string, string> = {
    '/home': '用户首页',
    '/history': '简历管理',
    '/upload': '简历上传',
    '/interview-hub': '模拟面试中心',
    '/interviews': '面试记录',
    '/voice-interview': '实时语音面试',
    '/knowledgebase': '知识库管理',
    '/knowledgebase-interview': '知识库面试',
    '/knowledgebase/chat': 'RAG 问答助手',
    '/interview-schedule': '面试日程',
    '/settings': 'AI 配置中心',
};

function formatRedirectLabel(target: string): string {
    const pathname = target.split('?')[0];
    return ROUTE_LABELS[pathname] ?? pathname;
}

export default function LoginPage() {
    const navigate = useNavigate();
    const [searchParams, setSearchParams] = useSearchParams();
    const {status, login, register} = useAuth();
    const {theme, toggleTheme} = useTheme();

    const rawRedirect = searchParams.get('redirect');
    const redirectTarget = useMemo(() => sanitizeRedirect(rawRedirect), [rawRedirect]);
    const showRedirectNotice = Boolean(rawRedirect && redirectTarget !== ROUTES.home);

    const [mode, setMode] = useState<AuthMode>(() =>
        searchParams.get('mode') === 'register' ? 'register' : 'login'
    );
    const [username, setUsername] = useState('');
    const [password, setPassword] = useState('');
    const [confirmPassword, setConfirmPassword] = useState('');
    const [showPassword, setShowPassword] = useState(false);
    const [submitting, setSubmitting] = useState(false);
    const [errorMessage, setErrorMessage] = useState('');

    useEffect(() => {
        const requestedMode = searchParams.get('mode');
        if (requestedMode === 'register' || requestedMode === 'login') {
            setMode(requestedMode);
            setErrorMessage('');
        }
    }, [searchParams]);

    if (status === 'authenticated') {
        return <Navigate to={redirectTarget} replace/>;
    }

    const trimmedUsername = username.trim();
    const isUsernameValid = trimmedUsername.length >= 3 && trimmedUsername.length <= 64;
    const isPasswordLengthValid = password.length >= 6;
    const isPasswordMatched = confirmPassword.length > 0 && password === confirmPassword;
    const isPasswordMismatch = confirmPassword.length > 0 && password !== confirmPassword;

    const validate = (): string | null => {
        if (!trimmedUsername) {
            return '请输入用户名';
        }
        if (mode === 'register' && !isUsernameValid) {
            return '用户名长度需在 3~64 位之间';
        }
        if (!password) {
            return '请输入密码';
        }
        if (mode === 'register' && !isPasswordLengthValid) {
            return '密码长度至少 6 位';
        }
        if (mode === 'register' && password !== confirmPassword) {
            return '两次输入的密码不一致';
        }
        return null;
    };

    const handleModeChange = (nextMode: AuthMode) => {
        if (nextMode === mode) return;
        setMode(nextMode);
        setErrorMessage('');
        const nextParams = new URLSearchParams(searchParams);
        nextParams.set('mode', nextMode);
        setSearchParams(nextParams, {replace: true});
    };

    const handleSubmit = async (event: SubmitEvent) => {
        event.preventDefault();
        const validationError = validate();
        if (validationError) {
            setErrorMessage(validationError);
            return;
        }

        setSubmitting(true);
        setErrorMessage('');
        try {
            if (mode === 'login') {
                await login({username: trimmedUsername, password});
            } else {
                await register({username: trimmedUsername, password});
            }
            navigate(redirectTarget, {replace: true});
        } catch (error) {
            setErrorMessage(getErrorMessage(error));
        } finally {
            setSubmitting(false);
        }
    };

    const registerChecks = [
        {label: '用户名 3~64 位', ok: isUsernameValid},
        {label: '密码至少 6 位', ok: isPasswordLengthValid},
        {label: '两次密码一致', ok: isPasswordMatched},
    ];

    return (
        <div className="min-h-screen grid grid-cols-1 lg:grid-cols-12 bg-(--bg) text-(--text)">
            {/* 左侧品牌与产品叙事面板（桌面端展示） */}
            <AuthShowcasePanel mode={mode}/>

            {/* 右侧认证工作区 */}
            <main
                className="lg:col-span-6 xl:col-span-5 flex flex-col justify-between min-h-screen px-5 py-6 sm:px-8 lg:px-12 relative">
                {/* 顶部工具栏：返回首页 + 移动端品牌 + 主题切换 */}
                <header className="flex items-center justify-between gap-3">
                    <Link
                        to={ROUTES.landing}
                        className="inline-flex items-center gap-2 text-xs font-medium text-(--text-subtle) hover:text-(--text) transition-colors group"
                    >
                        <ArrowLeft
                            className="w-3.5 h-3.5 transition-transform duration-150 group-hover:-translate-x-0.5"/>
                        <span>返回产品首页</span>
                    </Link>

                    <div className="flex items-center gap-2.5">
                        <Link
                            to={ROUTES.landing}
                            className="lg:hidden inline-flex items-center gap-2"
                        >
                            <span
                                aria-hidden="true"
                                className="w-2.5 h-2.5 rounded-full shrink-0"
                                style={{background: 'var(--gradient-ai)'}}
                            />
                            <span className="text-sm font-semibold tracking-tight text-(--text)">
                                IntGuide
                            </span>
                        </Link>

                        <button
                            type="button"
                            onClick={toggleTheme}
                            aria-label={theme === 'dark' ? '切换浅色模式' : '切换深色模式'}
                            title={theme === 'dark' ? '切换浅色模式' : '切换深色模式'}
                            className="w-9 h-9 rounded-full inline-flex items-center justify-center border border-(--border) bg-(--surface) text-(--text-subtle) hover:text-(--text) hover:bg-(--surface-sunken) transition-colors cursor-pointer"
                        >
                            {theme === 'dark' ? <Sun className="w-4 h-4"/> : <Moon className="w-4 h-4"/>}
                        </button>
                    </div>
                </header>

                {/* 中部认证表单卡片 */}
                <div className="my-auto py-8 w-full mx-auto max-w-108">
                    <div
                        className="rounded-3xl border border-(--border) bg-(--surface) shadow-(--shadow-md) overflow-hidden">
                        {/* 顶部 AI 虹彩细线 */}
                        <div
                            aria-hidden="true"
                            className="h-0.75 w-full"
                            style={{background: 'var(--gradient-ai)'}}
                        />

                        <div className="p-6 sm:p-8 space-y-6">
                            {/* 标题区 */}
                            <div className="space-y-1.5">
                                <h1 className="text-2xl font-bold tracking-tight text-(--text)">
                                    {mode === 'login' ? '登录你的账号' : '创建个人账号'}
                                </h1>
                                <p className="text-sm text-(--text-muted)">
                                    {mode === 'login'
                                        ? '进入简历诊断、模拟面试与私有知识库工作台'
                                        : '注册后即刻拥有独立隔离的 AI 面试准备空间'}
                                </p>
                            </div>

                            {/* 重定向来源提示 */}
                            {showRedirectNotice && (
                                <div
                                    className="px-3.5 py-2.5 rounded-xl bg-(--info-soft) border border-(--info)/20 text-(--info) text-xs flex items-center gap-2">
                                    <Info className="w-4 h-4 shrink-0"/>
                                    <span>
                                        认证完成后将继续前往「{formatRedirectLabel(redirectTarget)}」
                                    </span>
                                </div>
                            )}

                            {/* 丝滑分段模式切换 */}
                            <div
                                role="tablist"
                                aria-label="认证模式切换"
                                className="relative grid grid-cols-2 p-1 rounded-full bg-(--surface-sunken) border border-(--border)"
                            >
                                {(['login', 'register'] as const).map((tab) => {
                                    const active = mode === tab;
                                    return (
                                        <button
                                            key={tab}
                                            type="button"
                                            role="tab"
                                            aria-selected={active}
                                            onClick={() => handleModeChange(tab)}
                                            className={[
                                                'relative z-10 h-9 rounded-full text-sm font-medium transition-colors cursor-pointer',
                                                active
                                                    ? 'text-(--text)'
                                                    : 'text-(--text-muted) hover:text-(--text-subtle)',
                                            ].join(' ')}
                                        >
                                            {active && (
                                                <motion.span
                                                    layoutId="auth-mode-pill"
                                                    transition={{
                                                        type: 'spring',
                                                        stiffness: 420,
                                                        damping: 32,
                                                    }}
                                                    className="absolute inset-0 rounded-full bg-(--surface) shadow-xs border border-(--border-color-subtle)"
                                                />
                                            )}
                                            <span className="relative z-10">
                                                {tab === 'login' ? '登录' : '注册'}
                                            </span>
                                        </button>
                                    );
                                })}
                            </div>

                            {/* 错误提示 */}
                            <AnimatePresence initial={false}>
                                {errorMessage && (
                                    <motion.div
                                        role="alert"
                                        initial={{opacity: 0, y: -6}}
                                        animate={{opacity: 1, y: 0}}
                                        exit={{opacity: 0, y: -4}}
                                        transition={{duration: 0.18}}
                                        className="px-3.5 py-2.5 rounded-xl text-sm bg-(--danger-soft) border border-(--danger)/25 text-(--danger) flex items-start gap-2.5"
                                    >
                                        <AlertCircle className="w-4 h-4 shrink-0 mt-0.5"/>
                                        <span className="leading-snug">{errorMessage}</span>
                                    </motion.div>
                                )}
                            </AnimatePresence>

                            {/* 表单主体 */}
                            <form onSubmit={handleSubmit} className="space-y-4" noValidate>
                                {/* 用户名 */}
                                <div className="space-y-1.5">
                                    <div className="flex items-center justify-between">
                                        <label
                                            htmlFor="auth-username"
                                            className="text-sm font-medium text-(--text)"
                                        >
                                            用户名
                                        </label>
                                        {mode === 'register' && trimmedUsername.length > 0 && (
                                            <span
                                                className={[
                                                    'text-[11px] font-mono tabular-nums',
                                                    isUsernameValid ? 'text-(--success)' : 'text-(--text-muted)',
                                                ].join(' ')}
                                            >
                                                {trimmedUsername.length} / 64
                                            </span>
                                        )}
                                    </div>
                                    <div className="relative">
                                        <User
                                            className="w-4 h-4 text-(--text-muted) absolute left-3.5 top-1/2 -translate-y-1/2 pointer-events-none"/>
                                        <input
                                            id="auth-username"
                                            type="text"
                                            autoComplete="username"
                                            autoFocus
                                            value={username}
                                            onChange={(e) => {
                                                setUsername(e.target.value);
                                                if (errorMessage) setErrorMessage('');
                                            }}
                                            placeholder={
                                                mode === 'register'
                                                    ? '请设置用户名（3~64 位）'
                                                    : '请输入用户名'
                                            }
                                            maxLength={64}
                                            disabled={submitting}
                                            className="ui-field pl-10 pr-3.5 h-11"
                                        />
                                    </div>
                                </div>

                                {/* 密码 */}
                                <div className="space-y-1.5">
                                    <label
                                        htmlFor="auth-password"
                                        className="block text-sm font-medium text-(--text)"
                                    >
                                        密码
                                    </label>
                                    <div className="relative">
                                        <Lock
                                            className="w-4 h-4 text-(--text-muted) absolute left-3.5 top-1/2 -translate-y-1/2 pointer-events-none"/>
                                        <input
                                            id="auth-password"
                                            type={showPassword ? 'text' : 'password'}
                                            autoComplete={
                                                mode === 'login' ? 'current-password' : 'new-password'
                                            }
                                            value={password}
                                            onChange={(e) => {
                                                setPassword(e.target.value);
                                                if (errorMessage) setErrorMessage('');
                                            }}
                                            placeholder={
                                                mode === 'register' ? '至少 6 位密码' : '请输入密码'
                                            }
                                            disabled={submitting}
                                            className="ui-field pl-10 pr-10 h-11"
                                        />
                                        <button
                                            type="button"
                                            onClick={() => setShowPassword((prev) => !prev)}
                                            aria-label={showPassword ? '隐藏密码' : '显示密码'}
                                            className="absolute right-2.5 top-1/2 -translate-y-1/2 w-7 h-7 rounded-lg inline-flex items-center justify-center text-(--text-muted) hover:text-(--text) hover:bg-(--surface-sunken) transition-colors cursor-pointer"
                                        >
                                            {showPassword ? (
                                                <EyeOff className="w-4 h-4"/>
                                            ) : (
                                                <Eye className="w-4 h-4"/>
                                            )}
                                        </button>
                                    </div>
                                </div>

                                {/* 注册专属：确认密码 + 实时规则进度 */}
                                <AnimatePresence initial={false}>
                                    {mode === 'register' && (
                                        <motion.div
                                            key="register-extra"
                                            initial={{opacity: 0, height: 0}}
                                            animate={{opacity: 1, height: 'auto'}}
                                            exit={{opacity: 0, height: 0}}
                                            transition={{duration: 0.22, ease: [0.32, 0.72, 0, 1]}}
                                            className="overflow-hidden space-y-4"
                                        >
                                            <div className="space-y-1.5 pt-0.5">
                                                <label
                                                    htmlFor="auth-confirm-password"
                                                    className="block text-sm font-medium text-(--text)"
                                                >
                                                    确认密码
                                                </label>
                                                <div className="relative">
                                                    <Lock
                                                        className="w-4 h-4 text-(--text-muted) absolute left-3.5 top-1/2 -translate-y-1/2 pointer-events-none"/>
                                                    <input
                                                        id="auth-confirm-password"
                                                        type={showPassword ? 'text' : 'password'}
                                                        autoComplete="new-password"
                                                        value={confirmPassword}
                                                        onChange={(e) => {
                                                            setConfirmPassword(e.target.value);
                                                            if (errorMessage) setErrorMessage('');
                                                        }}
                                                        placeholder="请再次输入密码"
                                                        disabled={submitting}
                                                        className={[
                                                            'ui-field pl-10 pr-10 h-11',
                                                            isPasswordMismatch ? 'ui-field--error' : '',
                                                        ].join(' ')}
                                                    />
                                                    {isPasswordMatched && (
                                                        <CheckCircle2
                                                            aria-label="两次密码一致"
                                                            className="w-4 h-4 text-(--success) absolute right-3.5 top-1/2 -translate-y-1/2 pointer-events-none"
                                                        />
                                                    )}
                                                </div>
                                            </div>

                                            {/* 实时校验规则胶囊 */}
                                            <div className="flex flex-wrap gap-1.5 pt-0.5">
                                                {registerChecks.map((rule) => (
                                                    <span
                                                        key={rule.label}
                                                        className={[
                                                            'inline-flex items-center gap-1 px-2.5 py-1 rounded-full text-[11px] font-medium border transition-colors',
                                                            rule.ok
                                                                ? 'bg-(--success-soft) text-(--success) border-(--success)/25'
                                                                : 'bg-(--surface-sunken) text-(--text-muted) border-(--border)',
                                                        ].join(' ')}
                                                    >
                                                        <Check
                                                            className={[
                                                                'w-3 h-3 transition-opacity',
                                                                rule.ok ? 'opacity-100' : 'opacity-35',
                                                            ].join(' ')}
                                                        />
                                                        <span>{rule.label}</span>
                                                    </span>
                                                ))}
                                            </div>
                                        </motion.div>
                                    )}
                                </AnimatePresence>

                                {/* 主提交按钮 */}
                                <div className="pt-2">
                                    <Button
                                        type="submit"
                                        variant={mode === 'register' ? 'ai' : 'primary'}
                                        size="lg"
                                        fullWidth
                                        disabled={submitting}
                                    >
                                        {submitting ? (
                                            <Loader2 className="w-4 h-4 animate-spin"/>
                                        ) : mode === 'register' ? (
                                            <Sparkles className="w-4 h-4"/>
                                        ) : null}
                                        <span>{mode === 'login' ? '立即登录' : '注册并登录'}</span>
                                        {!submitting && <ArrowRight className="w-4 h-4"/>}
                                    </Button>
                                </div>
                            </form>

                            {/* 底部模式快捷切换 */}
                            <div
                                className="pt-4 border-t border-(--border-color-subtle) text-center text-xs text-(--text-muted)">
                                {mode === 'login' ? (
                                    <>
                                        还没有账号？{' '}
                                        <button
                                            type="button"
                                            onClick={() => handleModeChange('register')}
                                            className="font-semibold text-(--text) hover:opacity-75 transition-opacity cursor-pointer"
                                        >
                                            立即免费注册
                                        </button>
                                    </>
                                ) : (
                                    <>
                                        已经有账号了？{' '}
                                        <button
                                            type="button"
                                            onClick={() => handleModeChange('login')}
                                            className="font-semibold text-(--text) hover:opacity-75 transition-opacity cursor-pointer"
                                        >
                                            直接登录
                                        </button>
                                    </>
                                )}
                            </div>
                        </div>
                    </div>
                </div>

                {/* 底部简洁提示 */}
                <footer
                    className="text-center text-xs text-(--text-muted) flex flex-wrap items-center justify-center gap-x-3 gap-y-1">
                    <span>个人简历、知识库与面试记录按账号独立隔离</span>
                    <span className="hidden sm:inline opacity-40">·</span>
                    <span className="font-mono">© {new Date().getFullYear()} IntGuide</span>
                </footer>
            </main>
        </div>
    );
}
