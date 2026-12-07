import type {AuthResponse, AuthUser} from '../types/auth';

export const AUTH_TOKEN_KEY = 'ig_auth_token';
export const AUTH_USER_KEY = 'ig_auth_user';

type UnauthorizedListener = () => void;

const unauthorizedListeners = new Set<UnauthorizedListener>();
let unauthorizedLock = false;
let unauthorizedLockTimer: ReturnType<typeof setTimeout> | null = null;

function getStorage(): Storage | null {
    try {
        if (typeof window !== 'undefined' && window.localStorage) {
            return window.localStorage;
        }
    } catch {
        // 忽略无痕/受限环境访问 localStorage 异常
    }
    return null;
}

export function getAccessToken(): string | null {
    const token = getStorage()?.getItem(AUTH_TOKEN_KEY);
    return token && token.trim() ? token.trim() : null;
}

export function getStoredUser(): AuthUser | null {
    const raw = getStorage()?.getItem(AUTH_USER_KEY);
    if (!raw) {
        return null;
    }
    try {
        const parsed = JSON.parse(raw) as Partial<AuthUser>;
        if (
            typeof parsed.userId === 'number'
            && typeof parsed.username === 'string'
            && (parsed.role === 'USER' || parsed.role === 'ADMIN')
        ) {
            return {
                userId: parsed.userId,
                username: parsed.username,
                role: parsed.role,
                admin: typeof parsed.admin === 'boolean' ? parsed.admin : parsed.role === 'ADMIN',
            };
        }
    } catch {
        // 忽略损坏缓存
    }
    return null;
}

export function setStoredUser(user: AuthUser): void {
    getStorage()?.setItem(AUTH_USER_KEY, JSON.stringify(user));
}

export function resetUnauthorizedNotification(): void {
    unauthorizedLock = false;
    if (unauthorizedLockTimer) {
        clearTimeout(unauthorizedLockTimer);
        unauthorizedLockTimer = null;
    }
}

export function setAuthSession(resp: AuthResponse): AuthUser {
    const user: AuthUser = {
        userId: resp.userId,
        username: resp.username,
        role: resp.role,
        admin: resp.role === 'ADMIN',
    };
    const storage = getStorage();
    storage?.setItem(AUTH_TOKEN_KEY, resp.token);
    storage?.setItem(AUTH_USER_KEY, JSON.stringify(user));
    resetUnauthorizedNotification();
    return user;
}

export function clearAuthSession(): void {
    const storage = getStorage();
    storage?.removeItem(AUTH_TOKEN_KEY);
    storage?.removeItem(AUTH_USER_KEY);
}

function decodeBase64Url(input: string): string | null {
    try {
        const base64 = input.replace(/-/g, '+').replace(/_/g, '/');
        const padded = base64.padEnd(base64.length + ((4 - (base64.length % 4)) % 4), '=');
        const binary = globalThis.atob(padded);
        const bytes = Uint8Array.from(binary, (char) => char.charCodeAt(0));
        return new TextDecoder().decode(bytes);
    } catch {
        return null;
    }
}

export function parseJwtPayload(token: string): Record<string, unknown> | null {
    const parts = token.split('.');
    if (parts.length !== 3 || !parts[1]) {
        return null;
    }
    const decoded = decodeBase64Url(parts[1]);
    if (!decoded) {
        return null;
    }
    try {
        const payload = JSON.parse(decoded) as unknown;
        return payload !== null && typeof payload === 'object'
            ? (payload as Record<string, unknown>)
            : null;
    } catch {
        return null;
    }
}

/**
 * 校验 JWT 是否缺失、格式非法或已过期（默认预留 30 秒时钟偏移）
 */
export function isTokenExpired(token: string | null | undefined, skewSeconds = 30): boolean {
    if (!token || !token.trim()) {
        return true;
    }
    const payload = parseJwtPayload(token.trim());
    if (!payload || typeof payload.exp !== 'number') {
        return true;
    }
    return payload.exp * 1000 <= Date.now() + skewSeconds * 1000;
}

export function onUnauthorized(listener: UnauthorizedListener): () => void {
    unauthorizedListeners.add(listener);
    return () => {
        unauthorizedListeners.delete(listener);
    };
}

/**
 * 通知全局登录态失效（带防抖，防止并发请求触发多次跳转）
 */
export function emitUnauthorized(): void {
    if (unauthorizedLock) {
        return;
    }
    unauthorizedLock = true;
    unauthorizedLockTimer = setTimeout(() => {
        unauthorizedLock = false;
        unauthorizedLockTimer = null;
    }, 500);

    for (const listener of unauthorizedListeners) {
        listener();
    }
}
