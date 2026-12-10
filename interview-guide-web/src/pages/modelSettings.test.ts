import assert from 'node:assert/strict';
import test from 'node:test';
import type {
    AiModelDTO,
    AvailableProviderModelsDTO,
    ProviderConfigDTO,
    UserAiPreferenceDTO,
} from '../types/aiConfig.ts';
import {
    filterAndSortModels,
    filterAvailableGroups,
    filterProviders,
    formatProtocolShortLabel,
    formatTokenCount,
    getVendorShortBadge,
    resolveActiveCapabilityRoute,
    summarizeProvidersHealth,
} from './modelSettings.ts';

function makeProvider(overrides: Partial<ProviderConfigDTO> & { id: number }): ProviderConfigDTO {
    return {
        scope: 'SYSTEM',
        ownerUserId: null,
        providerCode: `provider-${overrides.id}`,
        displayName: `供应商 ${overrides.id}`,
        vendorType: 'OPENAI',
        baseUrl: 'https://api.openai.com/v1',
        apiKeyMask: 'sk-****1234',
        hasApiKey: true,
        defaultProtocol: 'OPENAI_CHAT_COMPLETIONS',
        supportedProtocols: ['OPENAI_CHAT_COMPLETIONS'],
        protocolConfigs: null,
        extraHeaders: null,
        extraConfig: null,
        timeoutMs: 60000,
        maxRetries: 2,
        enabled: true,
        defaultProvider: false,
        priority: 100,
        lastTestedAt: null,
        lastTestStatus: 'UNTESTED',
        version: 1,
        createdAt: '2026-12-01T10:00:00',
        updatedAt: '2026-12-01T10:00:00',
        ...overrides,
    };
}

function makeModel(overrides: Partial<AiModelDTO> & { id: number }): AiModelDTO {
    return {
        providerId: 1,
        scope: 'SYSTEM',
        ownerUserId: null,
        modelName: `model-${overrides.id}`,
        displayName: `模型 ${overrides.id}`,
        modelType: 'CHAT',
        apiProtocol: null,
        effectiveProtocol: 'OPENAI_CHAT_COMPLETIONS',
        contextWindow: 128000,
        maxOutputTokens: 4096,
        capabilities: null,
        defaultParams: null,
        enabled: true,
        defaultModel: false,
        priority: 100,
        version: 1,
        createdAt: '2026-12-01T10:00:00',
        updatedAt: '2026-12-01T10:00:00',
        ...overrides,
    };
}

test('resolveActiveCapabilityRoute extracts active model, provider metadata, and override flag', () => {
    const groups: AvailableProviderModelsDTO[] = [
        {
            providerId: 1,
            providerCode: 'sys-bailian',
            displayName: '阿里云百炼',
            vendorType: 'ALIYUN_BAILIAN',
            scope: 'SYSTEM',
            models: [
                {
                    modelId: 10,
                    modelName: 'qwen-plus',
                    displayName: 'Qwen Plus',
                    modelType: 'CHAT',
                    effectiveProtocol: 'OPENAI_CHAT_COMPLETIONS',
                    scope: 'SYSTEM',
                    contextWindow: 128000,
                    maxOutputTokens: 8192,
                    capabilities: null,
                    defaultModel: true,
                    active: false,
                },
            ],
        },
        {
            providerId: 2,
            providerCode: 'my-deepseek',
            displayName: 'DeepSeek 私有',
            vendorType: 'DEEPSEEK',
            scope: 'USER',
            models: [
                {
                    modelId: 20,
                    modelName: 'deepseek-chat',
                    displayName: 'DeepSeek V3',
                    modelType: 'CHAT',
                    effectiveProtocol: 'OPENAI_CHAT_COMPLETIONS',
                    scope: 'USER',
                    contextWindow: 64000,
                    maxOutputTokens: 8192,
                    capabilities: null,
                    defaultModel: false,
                    active: true,
                },
            ],
        },
    ];
    const prefs: UserAiPreferenceDTO[] = [
        {
            id: 1,
            userId: 1,
            modelType: 'CHAT',
            scene: 'DEFAULT',
            providerId: 2,
            modelId: 20,
            updatedAt: '2026-12-10T10:00:00',
        },
    ];

    const route = resolveActiveCapabilityRoute('CHAT', groups, prefs);
    assert.equal(route.activeModel?.modelId, 20);
    assert.equal(route.providerName, 'DeepSeek 私有');
    assert.equal(route.providerScope, 'USER');
    assert.equal(route.isPersonalOverride, true);
    assert.equal(route.candidateCount, 2);

    const asrRoute = resolveActiveCapabilityRoute('ASR', [], prefs);
    assert.equal(asrRoute.activeModel, null);
    assert.equal(asrRoute.isPersonalOverride, false);
    assert.equal(asrRoute.candidateCount, 0);
});

test('filterProviders and summarizeProvidersHealth sort enabled/personal first and compute counts', () => {
    const providers = [
        makeProvider({id: 1, scope: 'SYSTEM', enabled: false, lastTestStatus: 'FAILED', displayName: '停用系统'}),
        makeProvider({
            id: 2,
            scope: 'SYSTEM',
            enabled: true,
            lastTestStatus: 'SUCCESS',
            displayName: '阿里云百炼',
            vendorType: 'ALIYUN_BAILIAN'
        }),
        makeProvider({
            id: 3,
            scope: 'USER',
            enabled: true,
            lastTestStatus: 'SUCCESS',
            displayName: '我的 DeepSeek',
            vendorType: 'DEEPSEEK'
        }),
    ];

    const sortedAll = filterProviders(providers, 'ALL', '');
    assert.deepEqual(sortedAll.map((p) => p.id), [3, 2, 1]);

    const onlyUser = filterProviders(providers, 'USER', 'deepseek');
    assert.deepEqual(onlyUser.map((p) => p.id), [3]);

    const summary = summarizeProvidersHealth(providers);
    assert.deepEqual(summary, {
        total: 3,
        enabled: 2,
        personal: 1,
        system: 2,
        healthy: 2,
        failed: 1,
    });
});

test('filterAndSortModels and filterAvailableGroups handle type filters and keyword search', () => {
    const models = [
        makeModel({id: 1, modelType: 'CHAT', enabled: false, displayName: '旧模型'}),
        makeModel({id: 2, modelType: 'CHAT', enabled: true, defaultModel: true, displayName: '默认对话'}),
        makeModel({
            id: 3,
            modelType: 'TTS',
            enabled: true,
            modelName: 'qwen3-tts-flash-realtime',
            displayName: 'Qwen3 TTS'
        }),
    ];

    const chatModels = filterAndSortModels(models, 'CHAT', '');
    assert.deepEqual(chatModels.map((m) => m.id), [2, 1]);

    const ttsSearch = filterAndSortModels(models, 'ALL', 'qwen3-tts');
    assert.deepEqual(ttsSearch.map((m) => m.id), [3]);

    const groups: AvailableProviderModelsDTO[] = [
        {
            providerId: 1,
            providerCode: 'openai-main',
            displayName: 'OpenAI 官方',
            vendorType: 'OPENAI',
            scope: 'USER',
            models: [
                {
                    modelId: 1,
                    modelName: 'gpt-4o',
                    displayName: 'GPT-4o',
                    modelType: 'CHAT',
                    effectiveProtocol: 'OPENAI_CHAT_COMPLETIONS',
                    scope: 'USER',
                    contextWindow: 128000,
                    maxOutputTokens: 16384,
                    capabilities: null,
                    defaultModel: false,
                    active: true,
                },
                {
                    modelId: 2,
                    modelName: 'o3-mini',
                    displayName: 'o3-mini',
                    modelType: 'CHAT',
                    effectiveProtocol: 'OPENAI_RESPONSES',
                    scope: 'USER',
                    contextWindow: 200000,
                    maxOutputTokens: 32000,
                    capabilities: null,
                    defaultModel: false,
                    active: false,
                },
            ],
        },
    ];

    const matched = filterAvailableGroups(groups, 'responses');
    assert.equal(matched.length, 1);
    assert.deepEqual(matched[0].models.map((m) => m.modelId), [2]);
});

test('formatTokenCount, formatProtocolShortLabel, and getVendorShortBadge format concisely', () => {
    assert.equal(formatTokenCount(128000), '128K');
    assert.equal(formatTokenCount(1000000), '1M');
    assert.equal(formatTokenCount(1500000), '1.5M');
    assert.equal(formatTokenCount(512), '512');
    assert.equal(formatTokenCount(null), null);
    assert.equal(formatProtocolShortLabel('OPENAI_CHAT_COMPLETIONS'), 'OpenAI Chat');
    assert.equal(formatProtocolShortLabel('CUSTOM_PROTO'), 'CUSTOM_PROTO');
    assert.equal(getVendorShortBadge('ALIYUN_BAILIAN'), '百炼');
    assert.equal(getVendorShortBadge('DEEPSEEK'), 'DS');
});
