import {useEffect, useState} from 'react';

export type Theme = 'light' | 'dark';
export type Density = 'compact' | 'comfortable' | 'spacious';

const THEME_STORAGE_KEY = 'theme';
const DENSITY_STORAGE_KEY = 'ig_density';

function getInitialTheme(): Theme {
    try {
        const stored = localStorage.getItem(THEME_STORAGE_KEY);
        if (stored === 'light' || stored === 'dark') {
            return stored;
        }
        if (window.matchMedia('(prefers-color-scheme: dark)').matches) {
            return 'dark';
        }
    } catch {
        // 忽略受限存储环境
    }
    return 'light';
}

function getInitialDensity(): Density {
    try {
        const stored = localStorage.getItem(DENSITY_STORAGE_KEY);
        if (stored === 'compact' || stored === 'comfortable' || stored === 'spacious') {
            return stored;
        }
    } catch {
        // 忽略受限存储环境
    }
    return 'comfortable';
}

export function useTheme() {
    const [theme, setTheme] = useState<Theme>(getInitialTheme);
    const [density, setDensity] = useState<Density>(getInitialDensity);

    useEffect(() => {
        const root = document.documentElement;
        root.dataset.theme = theme;
        root.classList.toggle('dark', theme === 'dark');
        try {
            localStorage.setItem(THEME_STORAGE_KEY, theme);
        } catch {
            // 忽略写入失败
        }
    }, [theme]);

    useEffect(() => {
        const root = document.documentElement;
        root.dataset.density = density;
        try {
            localStorage.setItem(DENSITY_STORAGE_KEY, density);
        } catch {
            // 忽略写入失败
        }
    }, [density]);

    const toggleTheme = () => {
        setTheme((prev) => (prev === 'light' ? 'dark' : 'light'));
    };

    return {
        theme,
        setTheme,
        toggleTheme,
        density,
        setDensity,
    };
}
