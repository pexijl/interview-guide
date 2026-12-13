export const SIDEBAR_COLLAPSED_STORAGE_KEY = 'ig_sidebar_collapsed';

export interface StorageLike {
    getItem(key: string): string | null;

    setItem(key: string, value: string): void;
}

export interface SidebarShortcutEventLike {
    key: string;
    ctrlKey: boolean;
    metaKey: boolean;
    altKey: boolean;
    shiftKey: boolean;
    target?: {
        tagName?: string;
        isContentEditable?: boolean;
    } | null;
}

export function readSidebarCollapsed(storage: Pick<StorageLike, 'getItem'> | null | undefined): boolean {
    if (!storage) return false;
    try {
        const raw = storage.getItem(SIDEBAR_COLLAPSED_STORAGE_KEY);
        return raw === '1' || raw === 'true';
    } catch {
        return false;
    }
}

export function writeSidebarCollapsed(
    storage: Pick<StorageLike, 'setItem'> | null | undefined,
    collapsed: boolean,
): void {
    if (!storage) return;
    try {
        storage.setItem(SIDEBAR_COLLAPSED_STORAGE_KEY, collapsed ? '1' : '0');
    } catch {
        // 忽略受限存储环境异常
    }
}

export function isEditableEventTarget(
    target: SidebarShortcutEventLike['target'],
): boolean {
    if (!target) return false;
    if (target.isContentEditable) return true;
    const tag = target.tagName?.toUpperCase();
    return tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT';
}

export function shouldToggleSidebarShortcut(event: SidebarShortcutEventLike): boolean {
    if (event.altKey || event.shiftKey) return false;
    if (!event.ctrlKey && !event.metaKey) return false;
    if (event.key.toLowerCase() !== 'b') return false;
    if (isEditableEventTarget(event.target)) return false;
    return true;
}

export function getSidebarShortcutHint(platform?: string): string {
    const isApple = typeof platform === 'string' && /mac|iphone|ipad|ipod/i.test(platform);
    return isApple ? '⌘B' : 'Ctrl+B';
}
