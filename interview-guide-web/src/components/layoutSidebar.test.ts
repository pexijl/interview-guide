import assert from 'node:assert/strict';
import test from 'node:test';
import {
    getSidebarShortcutHint,
    readSidebarCollapsed,
    shouldToggleSidebarShortcut,
    SIDEBAR_COLLAPSED_STORAGE_KEY,
    writeSidebarCollapsed,
} from './layoutSidebar.ts';

function createMemoryStorage(initial: Record<string, string> = {}) {
    const map = new Map<string, string>(Object.entries(initial));
    return {
        getItem(key: string) {
            return map.has(key) ? (map.get(key) ?? null) : null;
        },
        setItem(key: string, value: string) {
            map.set(key, value);
        },
    };
}

test('readSidebarCollapsed defaults to false and parses persisted values safely', () => {
    assert.equal(readSidebarCollapsed(null), false);
    assert.equal(readSidebarCollapsed(createMemoryStorage()), false);
    assert.equal(readSidebarCollapsed(createMemoryStorage({[SIDEBAR_COLLAPSED_STORAGE_KEY]: '0'})), false);
    assert.equal(readSidebarCollapsed(createMemoryStorage({[SIDEBAR_COLLAPSED_STORAGE_KEY]: '1'})), true);
    assert.equal(readSidebarCollapsed(createMemoryStorage({[SIDEBAR_COLLAPSED_STORAGE_KEY]: 'true'})), true);

    const throwingStorage = {
        getItem() {
            throw new Error('blocked');
        },
    };
    assert.equal(readSidebarCollapsed(throwingStorage), false);
});

test('writeSidebarCollapsed persists normalized flag and tolerates storage errors', () => {
    const storage = createMemoryStorage();
    writeSidebarCollapsed(storage, true);
    assert.equal(storage.getItem(SIDEBAR_COLLAPSED_STORAGE_KEY), '1');
    assert.equal(readSidebarCollapsed(storage), true);

    writeSidebarCollapsed(storage, false);
    assert.equal(storage.getItem(SIDEBAR_COLLAPSED_STORAGE_KEY), '0');
    assert.equal(readSidebarCollapsed(storage), false);

    assert.doesNotThrow(() => {
        writeSidebarCollapsed({
            setItem() {
                throw new Error('quota exceeded');
            },
        }, true);
    });
});

test('shouldToggleSidebarShortcut matches Ctrl/Cmd+B outside editable elements', () => {
    assert.equal(
        shouldToggleSidebarShortcut({
            key: 'b',
            ctrlKey: true,
            metaKey: false,
            altKey: false,
            shiftKey: false,
            target: {tagName: 'BODY'},
        }),
        true,
    );
    assert.equal(
        shouldToggleSidebarShortcut({
            key: 'B',
            ctrlKey: false,
            metaKey: true,
            altKey: false,
            shiftKey: false,
            target: null,
        }),
        true,
    );
    assert.equal(
        shouldToggleSidebarShortcut({
            key: 'b',
            ctrlKey: true,
            metaKey: false,
            altKey: false,
            shiftKey: true,
            target: {tagName: 'DIV'},
        }),
        false,
    );
    assert.equal(
        shouldToggleSidebarShortcut({
            key: 'b',
            ctrlKey: true,
            metaKey: false,
            altKey: false,
            shiftKey: false,
            target: {tagName: 'TEXTAREA'},
        }),
        false,
    );
    assert.equal(
        shouldToggleSidebarShortcut({
            key: 'b',
            ctrlKey: true,
            metaKey: false,
            altKey: false,
            shiftKey: false,
            target: {tagName: 'DIV', isContentEditable: true},
        }),
        false,
    );
});

test('getSidebarShortcutHint returns platform-appropriate shortcut label', () => {
    assert.equal(getSidebarShortcutHint('MacIntel'), '⌘B');
    assert.equal(getSidebarShortcutHint('Win32'), 'Ctrl+B');
    assert.equal(getSidebarShortcutHint(undefined), 'Ctrl+B');
});
