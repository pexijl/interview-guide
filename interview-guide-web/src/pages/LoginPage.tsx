import {type SubmitEvent, useEffect, useMemo, useState} from 'react';
import {Link, Navigate, useNavigate, useSearchParams} from 'react-router-dom';
import {ArrowLeft, Eye, EyeOff, Loader2, Lock, Sparkles, User} from 'lucide-react';
import {getErrorMessage} from '../api/request';
import {ROUTES} from '../constants/routes';
import {useAuth} from '../context/AuthContext';

type AuthMode = 'login' | 'register';

function sanitizeRedirect(raw: string | null): string {
    if (!raw || !raw.startsWith('/') || raw.startsWith('//') || raw.startsWith(ROUTES.login)) {
        return ROUTES.resumeHistory;
    }
    return raw;
}

export default function LoginPage() {
    const navigate = useNavigate();
    const [searchParams] = useSearchParams();
    const {status, login, register} = useAuth();

    const redirectTarget = useMemo(
        () => sanitizeRedirect(searchParams.get('redirect')),
        [searchParams]
    );

    const [mode, setMode] = useState<AuthMode>(() =>
        searchParams.get('mode') === 'register' ? 'register' : 'login'
    );

    useEffect(() => {
        const requestedMode = searchParams.get('mode');
        if (requestedMode === 'register' || requestedMode === 'login') {
            setMode(requestedMode);
            setErrorMessage('');
        }
    }, [searchParams]);
    const [username, setUsername] = useState('');
    const [password, setPassword] = useState('');
    const [confirmPassword, setConfirmPassword] = useState('');
    const [showPassword, setShowPassword] = useState(false);
    const [submitting, setSubmitting] = useState(false);
    const [errorMessage, setErrorMessage] = useState('');

    if (status === 'authenticated') {
        return <Navigate to={redirectTarget} replace/>;
    }

    const trimmedUsername = username.trim();

    const validate = (): string | null => {
        if (!trimmedUsername) {
            return '请输入用户名';
        }
        if (mode === 'register' && (trimmedUsername.length < 3 || trimmedUsername.length > 64)) {
            return '用户名长度需在 3~64 位之间';
        }
        if (!password) {
            return '请输入密码';
        }
        if (mode === 'register' && password.length < 6) {
            return '密码长度至少 6 位';
        }
        if (mode === 'register' && password !== confirmPassword) {
            return '两次输入的密码不一致';
        }
        return null;
    };

    const handleModeChange = (nextMode: AuthMode) => {
        setMode(nextMode);
        setErrorMessage('');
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

    return (
        <div
            className="min-h-screen flex flex-col items-center justify-center px-4 py-10 bg-neutral-50 dark:bg-neutral-950"
            style={{backgroundColor: 'var(--bg, undefined)'}}
        >
            <div className="w-full mb-4" style={{maxWidth: 'var(--container-form, 440px)'}}>
                <Link
                    to={ROUTES.landing}
                    className="inline-flex items-center gap-1.5 text-xs font-medium text-neutral-500 hover:text-neutral-900 dark:text-neutral-400 dark:hover:text-neutral-100 transition-colors"
                >
                    <ArrowLeft className="w-3.5 h-3.5"/>
                    <span>返回产品首页</span>
                </Link>
            </div>

            <div
                className="w-full overflow-hidden rounded-2xl border border-neutral-200 dark:border-neutral-800 bg-white dark:bg-neutral-900 shadow-lg"
                style={{maxWidth: 'var(--container-form, 440px)'}}
            >
                {/* AI 虹彩顶部指示条 */}
                <div
                    className="h-1 w-full"
                    style={{
                        background:
                            'var(--gradient-ai, linear-gradient(90deg, #ff9a5a 0%, #ff6aa2 52%, #5ce1b8 100%))',
                    }}
                />

                <div className="p-8">
                    <div className="flex items-center gap-3 mb-6">
                        <div
                            className="w-10 h-10 rounded-xl bg-neutral-900 dark:bg-neutral-100 text-white dark:text-neutral-900 flex items-center justify-center">
                            <Sparkles className="w-5 h-5"/>
                        </div>
                        <div>
                            <h1 className="text-xl font-bold text-neutral-900 dark:text-neutral-50">
                                IntGuide 智能面试官
                            </h1>
                            <p className="text-xs text-neutral-500 dark:text-neutral-400">
                                {mode === 'login' ? '登录以访问你的简历、知识库与面试记录' : '创建个人账号，数据按用户独立隔离'}
                            </p>
                        </div>
                    </div>

                    {/* 登录 / 注册 Tab 切换 */}
                    <div className="grid grid-cols-2 p-1 mb-6 rounded-xl bg-neutral-100 dark:bg-neutral-800">
                        <button
                            type="button"
                            onClick={() => handleModeChange('login')}
                            className={`py-2 text-sm font-medium rounded-lg transition-colors ${
                                mode === 'login'
                                    ? 'bg-white dark:bg-neutral-900 text-neutral-900 dark:text-neutral-50 shadow-sm'
                                    : 'text-neutral-500 dark:text-neutral-400 hover:text-neutral-800 dark:hover:text-neutral-200'
                            }`}
                        >
                            登录
                        </button>
                        <button
                            type="button"
                            onClick={() => handleModeChange('register')}
                            className={`py-2 text-sm font-medium rounded-lg transition-colors ${
                                mode === 'register'
                                    ? 'bg-white dark:bg-neutral-900 text-neutral-900 dark:text-neutral-50 shadow-sm'
                                    : 'text-neutral-500 dark:text-neutral-400 hover:text-neutral-800 dark:hover:text-neutral-200'
                            }`}
                        >
                            注册
                        </button>
                    </div>

                    {errorMessage && (
                        <div
                            role="alert"
                            className="mb-4 px-3.5 py-2.5 rounded-xl text-sm bg-red-50 dark:bg-red-950/50 border border-red-200 dark:border-red-900 text-red-700 dark:text-red-300"
                        >
                            {errorMessage}
                        </div>
                    )}

                    <form onSubmit={handleSubmit} className="space-y-4">
                        <div>
                            <label
                                htmlFor="auth-username"
                                className="block text-sm font-medium text-neutral-700 dark:text-neutral-300 mb-1.5"
                            >
                                用户名
                            </label>
                            <div className="relative">
                                <User
                                    className="w-4 h-4 text-neutral-400 absolute left-3.5 top-1/2 -translate-y-1/2 pointer-events-none"/>
                                <input
                                    id="auth-username"
                                    type="text"
                                    autoComplete="username"
                                    value={username}
                                    onChange={(e) => setUsername(e.target.value)}
                                    placeholder="请输入用户名（3~64 位）"
                                    maxLength={64}
                                    disabled={submitting}
                                    className="w-full h-11 pl-10 pr-3.5 rounded-xl border border-neutral-200 dark:border-neutral-700 bg-white dark:bg-neutral-800 text-sm text-neutral-900 dark:text-neutral-100 placeholder:text-neutral-400 focus:outline-none focus:ring-2 focus:ring-neutral-900/15 dark:focus:ring-neutral-100/20 focus:border-neutral-900 dark:focus:border-neutral-200"
                                />
                            </div>
                        </div>

                        <div>
                            <label
                                htmlFor="auth-password"
                                className="block text-sm font-medium text-neutral-700 dark:text-neutral-300 mb-1.5"
                            >
                                密码
                            </label>
                            <div className="relative">
                                <Lock
                                    className="w-4 h-4 text-neutral-400 absolute left-3.5 top-1/2 -translate-y-1/2 pointer-events-none"/>
                                <input
                                    id="auth-password"
                                    type={showPassword ? 'text' : 'password'}
                                    autoComplete={mode === 'login' ? 'current-password' : 'new-password'}
                                    value={password}
                                    onChange={(e) => setPassword(e.target.value)}
                                    placeholder={mode === 'register' ? '至少 6 位密码' : '请输入密码'}
                                    disabled={submitting}
                                    className="w-full h-11 pl-10 pr-10 rounded-xl border border-neutral-200 dark:border-neutral-700 bg-white dark:bg-neutral-800 text-sm text-neutral-900 dark:text-neutral-100 placeholder:text-neutral-400 focus:outline-none focus:ring-2 focus:ring-neutral-900/15 dark:focus:ring-neutral-100/20 focus:border-neutral-900 dark:focus:border-neutral-200"
                                />
                                <button
                                    type="button"
                                    onClick={() => setShowPassword((prev) => !prev)}
                                    aria-label={showPassword ? '隐藏密码' : '显示密码'}
                                    className="absolute right-3 top-1/2 -translate-y-1/2 text-neutral-400 hover:text-neutral-600 dark:hover:text-neutral-200"
                                >
                                    {showPassword ? <EyeOff className="w-4 h-4"/> : <Eye className="w-4 h-4"/>}
                                </button>
                            </div>
                        </div>

                        {mode === 'register' && (
                            <div>
                                <label
                                    htmlFor="auth-confirm-password"
                                    className="block text-sm font-medium text-neutral-700 dark:text-neutral-300 mb-1.5"
                                >
                                    确认密码
                                </label>
                                <div className="relative">
                                    <Lock
                                        className="w-4 h-4 text-neutral-400 absolute left-3.5 top-1/2 -translate-y-1/2 pointer-events-none"/>
                                    <input
                                        id="auth-confirm-password"
                                        type={showPassword ? 'text' : 'password'}
                                        autoComplete="new-password"
                                        value={confirmPassword}
                                        onChange={(e) => setConfirmPassword(e.target.value)}
                                        placeholder="请再次输入密码"
                                        disabled={submitting}
                                        className="w-full h-11 pl-10 pr-3.5 rounded-xl border border-neutral-200 dark:border-neutral-700 bg-white dark:bg-neutral-800 text-sm text-neutral-900 dark:text-neutral-100 placeholder:text-neutral-400 focus:outline-none focus:ring-2 focus:ring-neutral-900/15 dark:focus:ring-neutral-100/20 focus:border-neutral-900 dark:focus:border-neutral-200"
                                    />
                                </div>
                            </div>
                        )}

                        <button
                            type="submit"
                            disabled={submitting}
                            className="w-full h-11 mt-2 rounded-full font-medium text-sm bg-neutral-900 hover:bg-neutral-800 text-white dark:bg-neutral-100 dark:hover:bg-neutral-200 dark:text-neutral-900 disabled:opacity-60 flex items-center justify-center gap-2 transition-all active:scale-[0.98]"
                        >
                            {submitting && <Loader2 className="w-4 h-4 animate-spin"/>}
                            <span>{mode === 'login' ? '立即登录' : '注册并登录'}</span>
                        </button>
                    </form>
                </div>
            </div>
        </div>
    );
}
