import {createContext, type ReactNode, useCallback, useContext, useMemo, useState} from 'react';
import type {RagChatSessionListItem} from '../api/ragChat';

export interface KnowledgeQaSidebarBridge {
    sessions: RagChatSessionListItem[];
    loadingSessions: boolean;
    currentSessionId: number | null;
    streaming: boolean;
    selectedKbCount: number;
    totalKbCount: number;
    onNewSession: () => void;
    onSelectSession: (sessionId: number) => void;
    onTogglePin: (sessionId: number) => void;
    onRenameSession: (sessionId: number, currentTitle: string) => void;
    onDeleteSession: (sessionId: number, title: string) => void;
    onOpenSourcesModal: () => void;
    onUpload: () => void;
}

const DEFAULT_BRIDGE: KnowledgeQaSidebarBridge = {
    sessions: [],
    loadingSessions: false,
    currentSessionId: null,
    streaming: false,
    selectedKbCount: 0,
    totalKbCount: 0,
    onNewSession: () => {
    },
    onSelectSession: () => {
    },
    onTogglePin: () => {
    },
    onRenameSession: () => {
    },
    onDeleteSession: () => {
    },
    onOpenSourcesModal: () => {
    },
    onUpload: () => {
    },
};

interface KnowledgeQaSidebarContextValue {
    bridge: KnowledgeQaSidebarBridge;
    setBridge: (next: KnowledgeQaSidebarBridge) => void;
    openMobileDrawer: () => void;
    closeMobileDrawer: () => void;
}

const KnowledgeQaSidebarContext = createContext<KnowledgeQaSidebarContextValue | null>(null);

export function KnowledgeQaSidebarProvider({
                                               children,
                                               onOpenMobileDrawer,
                                               onCloseMobileDrawer,
                                           }: {
    children: ReactNode;
    onOpenMobileDrawer: () => void;
    onCloseMobileDrawer: () => void;
}) {
    const [bridge, setBridgeState] = useState<KnowledgeQaSidebarBridge>(DEFAULT_BRIDGE);

    const setBridge = useCallback((next: KnowledgeQaSidebarBridge) => {
        setBridgeState(next);
    }, []);

    const value = useMemo<KnowledgeQaSidebarContextValue>(
        () => ({
            bridge,
            setBridge,
            openMobileDrawer: onOpenMobileDrawer,
            closeMobileDrawer: onCloseMobileDrawer,
        }),
        [bridge, setBridge, onOpenMobileDrawer, onCloseMobileDrawer],
    );

    return (
        <KnowledgeQaSidebarContext.Provider value={value}>
            {children}
        </KnowledgeQaSidebarContext.Provider>
    );
}

export function useKnowledgeQaSidebar() {
    const ctx = useContext(KnowledgeQaSidebarContext);
    if (!ctx) {
        throw new Error('useKnowledgeQaSidebar must be used within KnowledgeQaSidebarProvider');
    }
    return ctx;
}
