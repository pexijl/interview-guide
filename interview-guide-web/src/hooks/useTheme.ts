import {useSyncExternalStore} from 'react';

export type Theme = 'light' | 'dark';
export type ThemePreference = Theme | 'system';
export type Density = 'compact' | 'comfortable' | 'spacious';

interface ThemeSnapshot {
    preference: ThemePreference;
    theme: Theme;
    density: Density;
}

const THEME_KEY = 'theme';
const DENSITY_KEY = 'ig_density';

const listeners = new Set<() => void>();
let initialized = false;
let snapshot: ThemeSnapshot = {
    preference: 'system',
    theme: 'light',
    density: 'comfortable',
};

function getSystemTheme(): Theme {
    if (typeof window === 'undefined' || !window.matchMedia) {
        return 'light';
    }
    return window.matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light';
}

function readPreference(): ThemePreference {
    try {
        const raw = localStorage.getItem(THEME_KEY);
        if (raw === 'light' || raw === 'dark' || raw === 'system') {
            return raw;
        }
    } catch {
        // 忽略受限存储环境
    }
    return 'system';
}

function readDensity(): Density {
    try {
        const raw = localStorage.getItem(DENSITY_KEY);
        if (raw === 'compact' || raw === 'comfortable' || raw === 'spacious') {
            return raw;
        }
    } catch {
        // 忽略受限存储环境
    }
    return 'comfortable';
}

function applyToDom(next: ThemeSnapshot): void {
    if (typeof document === 'undefined') return;
    const root = document.documentElement;
    if (next.preference === 'system') {
        delete root.dataset.theme;
    } else {
        root.dataset.theme = next.preference;
    }
    root.classList.toggle('dark', next.theme === 'dark');
    root.dataset.density = next.density;
}

function emit(): void {
    for (const listener of listeners) {
        listener();
    }
}

function updateSnapshot(preference: ThemePreference, density: Density): void {
    const theme: Theme = preference === 'system' ? getSystemTheme() : preference;
    if (
        snapshot.preference === preference
        && snapshot.theme === theme
        && snapshot.density === density
    ) {
        return;
    }
    snapshot = {preference, theme, density};
    applyToDom(snapshot);
    emit();
}

function ensureInitialized(): void {
    if (initialized || typeof window === 'undefined') return;
    initialized = true;

    const pref = readPreference();
    const density = readDensity();
    snapshot = {
        preference: pref,
        theme: pref === 'system' ? getSystemTheme() : pref,
        density,
    };
    applyToDom(snapshot);

    const media = window.matchMedia('(prefers-color-scheme: dark)');
    media.addEventListener('change', () => {
        if (snapshot.preference === 'system') {
            updateSnapshot('system', snapshot.density);
        }
    });

    window.addEventListener('storage', (event) => {
        if (event.key === THEME_KEY || event.key === DENSITY_KEY || event.key === null) {
            updateSnapshot(readPreference(), readDensity());
        }
    });
}

function subscribe(listener: () => void): () => void {
    ensureInitialized();
    listeners.add(listener);
    return () => {
        listeners.delete(listener);
    };
}

function getSnapshot(): ThemeSnapshot {
    ensureInitialized();
    return snapshot;
}

export function setThemePreference(preference: ThemePreference): void {
    ensureInitialized();
    try {
        localStorage.setItem(THEME_KEY, preference);
    } catch {
        // 忽略写入异常
    }
    updateSnapshot(preference, snapshot.density);
}

export function setDensity(density: Density): void {
    ensureInitialized();
    try {
        localStorage.setItem(DENSITY_KEY, density);
    } catch {
        // 忽略写入异常
    }
    updateSnapshot(snapshot.preference, density);
}

export function toggleTheme(): void {
    ensureInitialized();
    setThemePreference(snapshot.theme === 'dark' ? 'light' : 'dark');
}

export function cycleDensity(): void {
    ensureInitialized();
    const order: Density[] = ['compact', 'comfortable', 'spacious'];
    const next = order[(order.indexOf(snapshot.density) + 1) % order.length];
    setDensity(next);
}

export function useTheme() {
    const state = useSyncExternalStore(subscribe, getSnapshot, getSnapshot);
    return {
        theme: state.theme,
        preference: state.preference,
        density: state.density,
        setTheme: setThemePreference,
        toggleTheme,
        setDensity,
        cycleDensity,
    };
}
