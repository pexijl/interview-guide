import {createContext, type ReactNode, useCallback, useContext, useEffect, useMemo, useRef, useState,} from 'react';
import {useLocation, useNavigate} from 'react-router-dom';
import {authApi} from '../api/auth';
import {ApiError} from '../api/request';
import {ROUTES} from '../constants/routes';
import type {AuthCredentialsRequest, AuthUser} from '../types/auth';
import {
    AUTH_TOKEN_KEY,
    clearAuthSession,
    getAccessToken,
    getStoredUser,
    isTokenExpired,
    onUnauthorized,
    setAuthSession,
    setStoredUser,
} from '../utils/authStorage';

export type AuthStatus = 'initializing' | 'authenticated' | 'unauthenticated';

interface AuthContextValue {
    user: AuthUser | null;
    token: string | null;
    status: AuthStatus;
    isAdmin: boolean;
    login: (credentials: AuthCredentialsRequest) => Promise<AuthUser>;
    register: (credentials: AuthCredentialsRequest) => Promise<AuthUser>;
    logout: (options?: { redirectToCurrent?: boolean }) => void;
    refreshUser: () => Promise<AuthUser | null>;
}

const AuthContext = createContext<AuthContextValue | null>(null);

export function AuthProvider({children}: { children: ReactNode }) {
    const navigate = useNavigate();
    const location = useLocation();
    const locationRef = useRef(location);
    locationRef.current = location;

    const [token, setToken] = useState<string | null>(() => getAccessToken());
    const [user, setUser] = useState<AuthUser | null>(() => getStoredUser());
    const [status, setStatus] = useState<AuthStatus>(() => {
        const initialToken = getAccessToken();
        return initialToken && !isTokenExpired(initialToken) ? 'initializing' : 'unauthenticated';
    });

    const redirectToLogin = useCallback(
        (preserveCurrentPath: boolean) => {
            const current = locationRef.current;
            if (current.pathname === ROUTES.login || current.pathname === ROUTES.landing) {
                return;
            }
            if (preserveCurrentPath) {
                const target = `${current.pathname}${current.search}${current.hash}`;
                navigate(`${ROUTES.login}?redirect=${encodeURIComponent(target)}`, {replace: true});
            } else {
                navigate(ROUTES.login, {replace: true});
            }
        },
        [navigate]
    );

    const logout = useCallback(
        (options?: { redirectToCurrent?: boolean }) => {
            clearAuthSession();
            setToken(null);
            setUser(null);
            setStatus('unauthenticated');
            redirectToLogin(Boolean(options?.redirectToCurrent));
        },
        [redirectToLogin]
    );

    const refreshUser = useCallback(async (): Promise<AuthUser | null> => {
        const currentToken = getAccessToken();
        if (!currentToken || isTokenExpired(currentToken)) {
            clearAuthSession();
            setToken(null);
            setUser(null);
            setStatus('unauthenticated');
            return null;
        }

        try {
            const me = await authApi.me();
            setStoredUser(me);
            setToken(currentToken);
            setUser(me);
            setStatus('authenticated');
            return me;
        } catch (error) {
            if (error instanceof ApiError && error.code === 401) {
                clearAuthSession();
                setToken(null);
                setUser(null);
                setStatus('unauthenticated');
                return null;
            }
            const cached = getStoredUser();
            if (cached) {
                setToken(currentToken);
                setUser(cached);
                setStatus('authenticated');
                return cached;
            }
            clearAuthSession();
            setToken(null);
            setUser(null);
            setStatus('unauthenticated');
            return null;
        }
    }, []);

    // 应用启动水合：本地 token 未过期时请求 /api/auth/me 校验并刷新角色
    useEffect(() => {
        let active = true;
        const currentToken = getAccessToken();
        if (!currentToken || isTokenExpired(currentToken)) {
            clearAuthSession();
            setToken(null);
            setUser(null);
            setStatus('unauthenticated');
            return;
        }

        authApi.me()
            .then((me) => {
                if (!active) return;
                setStoredUser(me);
                setToken(currentToken);
                setUser(me);
                setStatus('authenticated');
            })
            .catch((error) => {
                if (!active) return;
                if (error instanceof ApiError && error.code === 401) {
                    clearAuthSession();
                    setToken(null);
                    setUser(null);
                    setStatus('unauthenticated');
                    return;
                }
                const cached = getStoredUser();
                if (cached) {
                    setToken(currentToken);
                    setUser(cached);
                    setStatus('authenticated');
                } else {
                    clearAuthSession();
                    setToken(null);
                    setUser(null);
                    setStatus('unauthenticated');
                }
            });

        return () => {
            active = false;
        };
    }, []);

    // 订阅 HTTP / SSE / WS 触发的全局 401 事件
    useEffect(() => {
        return onUnauthorized(() => {
            logout({redirectToCurrent: true});
        });
    }, [logout]);

    // 跨标签页登录态同步（其他标签页登出或切换账号）
    useEffect(() => {
        const handleStorage = (event: StorageEvent) => {
            if (event.key !== AUTH_TOKEN_KEY && event.key !== null) {
                return;
            }
            const nextToken = getAccessToken();
            if (!nextToken || isTokenExpired(nextToken)) {
                setToken(null);
                setUser(null);
                setStatus('unauthenticated');
                redirectToLogin(true);
            } else {
                void refreshUser();
            }
        };

        window.addEventListener('storage', handleStorage);
        return () => window.removeEventListener('storage', handleStorage);
    }, [redirectToLogin, refreshUser]);

    const login = useCallback(async (credentials: AuthCredentialsRequest): Promise<AuthUser> => {
        const resp = await authApi.login(credentials);
        const nextUser = setAuthSession(resp);
        setToken(resp.token);
        setUser(nextUser);
        setStatus('authenticated');
        return nextUser;
    }, []);

    const register = useCallback(async (credentials: AuthCredentialsRequest): Promise<AuthUser> => {
        const resp = await authApi.register(credentials);
        const nextUser = setAuthSession(resp);
        setToken(resp.token);
        setUser(nextUser);
        setStatus('authenticated');
        return nextUser;
    }, []);

    const isAdmin = Boolean(user?.admin || user?.role === 'ADMIN');

    const value = useMemo<AuthContextValue>(
        () => ({
            user,
            token,
            status,
            isAdmin,
            login,
            register,
            logout,
            refreshUser,
        }),
        [user, token, status, isAdmin, login, register, logout, refreshUser]
    );

    return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthContextValue {
    const ctx = useContext(AuthContext);
    if (!ctx) {
        throw new Error('useAuth 必须在 AuthProvider 内使用');
    }
    return ctx;
}
