import type {
    AiModelDTO,
    AiModelType,
    AiScope,
    AiVendorType,
    AvailableModelItem,
    AvailableProviderModelsDTO,
    ProviderConfigDTO,
    UserAiPreferenceDTO,
} from '../types/aiConfig.ts';

export type ProviderScopeFilter = 'ALL' | AiScope;
export type ModelTypeFilter = 'ALL' | AiModelType;

export interface CapabilityDescriptor {
    type: AiModelType;
    shortTitle: string;
    title: string;
    usage: string;
    readOnly?: boolean;
}

export const CORE_CAPABILITIES: CapabilityDescriptor[] = [
    {
        type: 'CHAT',
        shortTitle: '对话模型',
        title: '对话与评审',
        usage: '简历诊断 · 模拟面试 · 专项出题 · 知识问答',
    },
    {
        type: 'EMBEDDING',
        shortTitle: '向量模型',
        title: '语义向量',
        usage: '知识库切片向量化与语义检索',
        readOnly: true,
    },
    {
        type: 'ASR',
        shortTitle: '语音识别',
        title: '实时语音识别',
        usage: '语音面试实时转写与 VAD 断句',
    },
    {
        type: 'TTS',
        shortTitle: '语音合成',
        title: '实时语音合成',
        usage: 'AI 语音面试官实时语音播报',
    },
];

export const MODEL_TYPE_LABELS: Record<AiModelType, string> = {
    CHAT: '对话',
    EMBEDDING: '向量',
    ASR: '语音识别',
    TTS: '语音合成',
    RERANK: '重排序',
    IMAGE: '图像',
};

export interface ActiveCapabilityRoute {
    type: AiModelType;
    activeModel: AvailableModelItem | null;
    providerId: number | null;
    providerName: string | null;
    providerCode: string | null;
    providerScope: AiScope | null;
    isPersonalOverride: boolean;
    candidateCount: number;
}

export interface ProviderHealthSummary {
    total: number;
    enabled: number;
    personal: number;
    system: number;
    healthy: number;
    failed: number;
}

const VENDOR_BADGE_MAP: Record<AiVendorType, string> = {
    OPENAI: 'OAI',
    ANTHROPIC: 'ANT',
    ALIYUN_BAILIAN: '百炼',
    DEEPSEEK: 'DS',
    OLLAMA: 'OLL',
    CUSTOM: 'API',
};

export function getVendorShortBadge(vendorType: AiVendorType): string {
    return VENDOR_BADGE_MAP[vendorType] ?? 'API';
}

export function resolveActiveCapabilityRoute(
    type: AiModelType,
    groups: AvailableProviderModelsDTO[],
    preferences: UserAiPreferenceDTO[],
): ActiveCapabilityRoute {
    let activeModel: AvailableModelItem | null = null;
    let providerId: number | null = null;
    let providerName: string | null = null;
    let providerCode: string | null = null;
    let providerScope: AiScope | null = null;
    let candidateCount = 0;

    for (const group of groups) {
        candidateCount += group.models.length;
        if (!activeModel) {
            const matched = group.models.find((m) => m.active);
            if (matched) {
                activeModel = matched;
                providerId = group.providerId;
                providerName = group.displayName;
                providerCode = group.providerCode;
                providerScope = group.scope;
            }
        }
    }

    const isPersonalOverride = preferences.some(
        (p) => p.modelType === type && p.scene === 'DEFAULT',
    );

    return {
        type,
        activeModel,
        providerId,
        providerName,
        providerCode,
        providerScope,
        isPersonalOverride,
        candidateCount,
    };
}

export function filterProviders(
    providers: ProviderConfigDTO[],
    scopeFilter: ProviderScopeFilter,
    keyword: string,
): ProviderConfigDTO[] {
    const trimmed = keyword.trim().toLowerCase();
    const filtered = providers.filter((provider) => {
        if (scopeFilter !== 'ALL' && provider.scope !== scopeFilter) {
            return false;
        }
        if (!trimmed) return true;
        const haystack = [
            provider.displayName,
            provider.providerCode,
            provider.vendorType,
            provider.baseUrl,
            ...provider.supportedProtocols,
        ]
            .join(' ')
            .toLowerCase();
        return haystack.includes(trimmed);
    });

    return filtered.sort((a, b) => {
        if (a.enabled !== b.enabled) return a.enabled ? -1 : 1;
        if (a.scope !== b.scope) return a.scope === 'USER' ? -1 : 1;
        if (a.priority !== b.priority) return a.priority - b.priority;
        return a.displayName.localeCompare(b.displayName, 'zh-CN');
    });
}

export function summarizeProvidersHealth(providers: ProviderConfigDTO[]): ProviderHealthSummary {
    let enabled = 0;
    let personal = 0;
    let system = 0;
    let healthy = 0;
    let failed = 0;

    for (const provider of providers) {
        if (provider.enabled) enabled += 1;
        if (provider.scope === 'USER') personal += 1;
        else system += 1;
        if (provider.lastTestStatus === 'SUCCESS') healthy += 1;
        else if (provider.lastTestStatus === 'FAILED') failed += 1;
    }

    return {
        total: providers.length,
        enabled,
        personal,
        system,
        healthy,
        failed,
    };
}

export function filterAndSortModels(
    models: AiModelDTO[],
    typeFilter: ModelTypeFilter,
    keyword: string,
): AiModelDTO[] {
    const trimmed = keyword.trim().toLowerCase();
    const filtered = models.filter((model) => {
        if (typeFilter !== 'ALL' && model.modelType !== typeFilter) return false;
        if (!trimmed) return true;
        const haystack = [
            model.displayName,
            model.modelName,
            model.modelType,
            model.effectiveProtocol,
        ]
            .join(' ')
            .toLowerCase();
        return haystack.includes(trimmed);
    });

    return filtered.sort((a, b) => {
        if (a.defaultModel !== b.defaultModel) return a.defaultModel ? -1 : 1;
        if (a.enabled !== b.enabled) return a.enabled ? -1 : 1;
        if (a.priority !== b.priority) return a.priority - b.priority;
        return a.displayName.localeCompare(b.displayName, 'zh-CN');
    });
}

export function filterAvailableGroups(
    groups: AvailableProviderModelsDTO[],
    keyword: string,
): AvailableProviderModelsDTO[] {
    const trimmed = keyword.trim().toLowerCase();
    if (!trimmed) return groups;

    return groups
        .map((group) => {
            const providerMatch = [group.displayName, group.providerCode, group.vendorType]
                .join(' ')
                .toLowerCase()
                .includes(trimmed);
            if (providerMatch) return group;
            const matchedModels = group.models.filter((item) =>
                [item.displayName, item.modelName, item.effectiveProtocol]
                    .join(' ')
                    .toLowerCase()
                    .includes(trimmed),
            );
            return {...group, models: matchedModels};
        })
        .filter((group) => group.models.length > 0);
}

export function formatTokenCount(tokens: number | null | undefined): string | null {
    if (tokens == null || !Number.isFinite(tokens) || tokens <= 0) return null;
    if (tokens >= 1_000_000) {
        const m = tokens / 1_000_000;
        return `${Number.isInteger(m) ? m : m.toFixed(1)}M`;
    }
    if (tokens >= 1_000) {
        const k = Math.round(tokens / 1_000);
        return `${k}K`;
    }
    return String(tokens);
}

export function formatProtocolShortLabel(protocol: string): string {
    const map: Record<string, string> = {
        OPENAI_CHAT_COMPLETIONS: 'OpenAI Chat',
        OPENAI_RESPONSES: 'OpenAI Responses',
        OPENAI_EMBEDDINGS: 'OpenAI Embed',
        ANTHROPIC_MESSAGES: 'Anthropic',
        OLLAMA_CHAT: 'Ollama Chat',
        OLLAMA_EMBED: 'Ollama Embed',
        ALIYUN_ASR_REALTIME: 'Aliyun ASR WS',
        ALIYUN_TTS_REALTIME: 'Aliyun TTS WS',
    };
    return map[protocol] ?? protocol;
}
