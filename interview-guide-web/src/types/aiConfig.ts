export type AiScope = 'SYSTEM' | 'USER';

export type AiVendorType =
    | 'OPENAI'
    | 'ANTHROPIC'
    | 'ALIYUN_BAILIAN'
    | 'DEEPSEEK'
    | 'OLLAMA'
    | 'CUSTOM';

export type AiModelType = 'CHAT' | 'EMBEDDING' | 'RERANK' | 'IMAGE' | 'ASR' | 'TTS';

export type ProviderTestStatus = 'UNTESTED' | 'SUCCESS' | 'FAILED';

export type AiProtocol =
    | 'OPENAI_CHAT_COMPLETIONS'
    | 'OPENAI_RESPONSES'
    | 'OPENAI_EMBEDDINGS'
    | 'ANTHROPIC_MESSAGES'
    | 'OLLAMA_CHAT'
    | 'OLLAMA_EMBED'
    | 'ALIYUN_ASR_REALTIME'
    | 'ALIYUN_TTS_REALTIME';

export interface ProtocolEndpointConfig {
    endpoint_path?: string;
    headers?: Record<string, string>;
}

export interface ProtocolDescriptor {
    protocol: string;
    displayName: string;
    apiKeyRequired: boolean;
    defaultBaseUrl: string | null;
    defaultEndpointPath: string | null;
    supportedModelTypes: AiModelType[];
    allowedSchemes: string[];
}

export interface ProviderConfigDTO {
    id: number;
    scope: AiScope;
    ownerUserId: number | null;
    providerCode: string;
    displayName: string;
    vendorType: AiVendorType;
    baseUrl: string;
    apiKeyMask: string | null;
    hasApiKey: boolean;
    defaultProtocol: string;
    supportedProtocols: string[];
    protocolConfigs: Record<string, ProtocolEndpointConfig> | null;
    extraHeaders: Record<string, string> | null;
    extraConfig: Record<string, unknown> | null;
    timeoutMs: number;
    maxRetries: number;
    enabled: boolean;
    defaultProvider: boolean;
    priority: number;
    lastTestedAt: string | null;
    lastTestStatus: ProviderTestStatus | null;
    version: number;
    createdAt: string;
    updatedAt: string;
}

export type ProviderApiStyle = 'OPENAI_COMPATIBLE' | 'ANTHROPIC_COMPATIBLE' | 'OLLAMA_NATIVE';

export interface CreateProviderConfigRequest {
    scope?: AiScope;
    presetId?: string;
    apiStyle?: ProviderApiStyle;
    providerCode?: string;
    displayName?: string;
    vendorType?: AiVendorType;
    baseUrl?: string;
    apiKey?: string;
    defaultProtocol?: string;
    supportedProtocols?: string[];
    protocolConfigs?: Record<string, ProtocolEndpointConfig>;
    extraHeaders?: Record<string, string>;
    extraConfig?: Record<string, unknown>;
    timeoutMs?: number;
    maxRetries?: number;
    enabled?: boolean;
    defaultProvider?: boolean;
    priority?: number;
}

export interface UpdateProviderConfigRequest {
    displayName?: string;
    vendorType?: AiVendorType;
    baseUrl?: string;
    apiKey?: string;
    clearApiKey?: boolean;
    defaultProtocol?: string;
    supportedProtocols?: string[];
    protocolConfigs?: Record<string, ProtocolEndpointConfig>;
    extraHeaders?: Record<string, string>;
    extraConfig?: Record<string, unknown>;
    timeoutMs?: number;
    maxRetries?: number;
    enabled?: boolean;
    priority?: number;
}

export interface AiModelDTO {
    id: number;
    providerId: number;
    scope: AiScope;
    ownerUserId: number | null;
    modelName: string;
    displayName: string;
    modelType: AiModelType;
    apiProtocol: string | null;
    effectiveProtocol: string;
    contextWindow: number | null;
    maxOutputTokens: number | null;
    capabilities: Record<string, unknown> | null;
    defaultParams: Record<string, unknown> | null;
    enabled: boolean;
    defaultModel: boolean;
    priority: number;
    version: number;
    createdAt: string;
    updatedAt: string;
}

export interface CreateAiModelRequest {
    providerId: number;
    modelName: string;
    displayName: string;
    modelType: AiModelType;
    apiProtocol?: string | null;
    contextWindow?: number | null;
    maxOutputTokens?: number | null;
    capabilities?: Record<string, unknown>;
    defaultParams?: Record<string, unknown>;
    enabled?: boolean;
    defaultModel?: boolean;
    priority?: number;
}

export interface UpdateAiModelRequest {
    modelName?: string;
    displayName?: string;
    /** 空字符串 "" 表示清空并回退到供应商 defaultProtocol */
    apiProtocol?: string | null;
    contextWindow?: number | null;
    maxOutputTokens?: number | null;
    capabilities?: Record<string, unknown>;
    defaultParams?: Record<string, unknown>;
    enabled?: boolean;
    priority?: number;
}

export interface AvailableModelItem {
    modelId: number;
    modelName: string;
    displayName: string;
    modelType: AiModelType;
    effectiveProtocol: string;
    scope: AiScope;
    contextWindow: number | null;
    maxOutputTokens: number | null;
    capabilities: Record<string, unknown> | null;
    defaultModel: boolean;
    active: boolean;
}

export interface AvailableProviderModelsDTO {
    providerId: number;
    providerCode: string;
    displayName: string;
    vendorType: AiVendorType;
    scope: AiScope;
    models: AvailableModelItem[];
}

export interface UserAiPreferenceDTO {
    id: number;
    userId: number;
    modelType: AiModelType;
    scene: string;
    providerId: number;
    modelId: number;
    updatedAt: string;
}

export interface SwitchActiveModelRequest {
    modelType: AiModelType;
    scene?: string;
    modelId: number;
}

export interface ProviderTestResult {
    success: boolean;
    message: string;
    model: string | null;
}

export interface PresetModelItem {
    modelName: string;
    displayName: string;
    modelType: AiModelType;
    apiProtocol: string | null;
    contextWindow: number | null;
    maxOutputTokens: number | null;
    defaultParams: Record<string, unknown> | null;
}

export interface ProviderPresetDTO {
    presetId: string;
    official: boolean;
    vendorType: AiVendorType;
    displayName: string;
    description: string;
    defaultBaseUrl: string;
    defaultProtocol: string;
    supportedProtocols: string[];
    apiKeyRequired: boolean;
    systemOnly: boolean;
    supportsRemoteDiscovery: boolean;
    presetModels: PresetModelItem[];
}

export interface DiscoveredModelItem {
    modelName: string;
    displayName: string;
    group: string;
    modelType: AiModelType;
    apiProtocol: string | null;
    contextWindow: number | null;
    maxOutputTokens: number | null;
    capabilities: Record<string, unknown> | null;
    defaultParams: Record<string, unknown> | null;
    recommended: boolean;
    alreadyAdded: boolean;
    selectable: boolean;
    disabledReason: string | null;
}

export interface RemoteModelDiscoveryDTO {
    providerId: number;
    source: 'REMOTE' | 'PRESET' | 'FALLBACK_PRESET' | 'FAILED';
    notice: string | null;
    models: DiscoveredModelItem[];
}

export interface BatchCreateModelItem {
    modelName: string;
    displayName?: string;
    modelType: AiModelType;
    apiProtocol?: string | null;
    contextWindow?: number | null;
    maxOutputTokens?: number | null;
    capabilities?: Record<string, unknown>;
    defaultParams?: Record<string, unknown>;
}

export interface BatchCreateModelsRequest {
    models: BatchCreateModelItem[];
}

export interface BatchCreateModelsResultDTO {
    created: AiModelDTO[];
    createdCount: number;
    skippedCount: number;
}
