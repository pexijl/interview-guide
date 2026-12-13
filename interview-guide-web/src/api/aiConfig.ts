import {request} from './request';
import type {
    AiModelDTO,
    AiModelType,
    AiScope,
    AvailableProviderModelsDTO,
    BatchCreateModelsRequest,
    BatchCreateModelsResultDTO,
    CreateAiModelRequest,
    CreateProviderConfigRequest,
    ProtocolDescriptor,
    ProviderConfigDTO,
    ProviderPresetDTO,
    ProviderTestResult,
    RemoteModelDiscoveryDTO,
    SwitchActiveModelRequest,
    UpdateAiModelRequest,
    UpdateProviderConfigRequest,
    UserAiPreferenceDTO,
} from '../types/aiConfig';

export const aiConfigApi = {
    // ==================== 协议元数据与用户偏好（5 个） ====================
    listProtocols: () => request.get<ProtocolDescriptor[]>('/api/ai/protocols'),

    listProviderPresets: () => request.get<ProviderPresetDTO[]>('/api/ai/provider-presets'),

    listAvailableModels: (modelType: AiModelType = 'CHAT', scene = 'DEFAULT') =>
        request.get<AvailableProviderModelsDTO[]>('/api/ai/models/available', {
            params: {modelType, scene},
        }),

    listMyPreferences: (modelType?: AiModelType) =>
        request.get<UserAiPreferenceDTO[]>('/api/ai/preferences', {
            params: modelType ? {modelType} : undefined,
        }),

    switchActiveModel: (data: SwitchActiveModelRequest) =>
        request.put<UserAiPreferenceDTO>('/api/ai/preferences/active', data),

    resetActiveModel: (modelType: AiModelType, scene = 'DEFAULT') =>
        request.delete<void>('/api/ai/preferences/active', {
            params: {modelType, scene},
        }),

    // ==================== 供应商管理（9 个） ====================
    listProviders: (scope?: AiScope) =>
        request.get<ProviderConfigDTO[]>('/api/ai/providers', {
            params: scope ? {scope} : undefined,
        }),

    getProvider: (id: number) => request.get<ProviderConfigDTO>(`/api/ai/providers/${id}`),

    createProvider: (data: CreateProviderConfigRequest) =>
        request.post<ProviderConfigDTO>('/api/ai/providers', data),

    updateProvider: (id: number, data: UpdateProviderConfigRequest) =>
        request.put<ProviderConfigDTO>(`/api/ai/providers/${id}`, data),

    setProviderEnabled: (id: number, enabled: boolean) =>
        request.put<void>(`/api/ai/providers/${id}/enabled`, undefined, {
            params: {enabled},
        }),

    setDefaultProvider: (id: number) => request.put<void>(`/api/ai/providers/${id}/default`),

    deleteProvider: (id: number) => request.delete<void>(`/api/ai/providers/${id}`),

    testProvider: (id: number, modelId?: number) =>
        request.post<ProviderTestResult>(`/api/ai/providers/${id}/test`, undefined, {
            params: modelId != null ? {modelId} : undefined,
        }),

    reloadProviders: () => request.post<void>('/api/ai/providers/reload'),

    // ==================== 模型目录管理（7 个，含管理员默认） ====================
    listModelsByProvider: (providerId: number) =>
        request.get<AiModelDTO[]>(`/api/ai/providers/${providerId}/models`),

    discoverRemoteModels: (providerId: number) =>
        request.get<RemoteModelDiscoveryDTO>(`/api/ai/providers/${providerId}/remote-models`),

    batchCreateModels: (providerId: number, data: BatchCreateModelsRequest) =>
        request.post<BatchCreateModelsResultDTO>(`/api/ai/providers/${providerId}/models/batch`, data),

    getModel: (id: number) => request.get<AiModelDTO>(`/api/ai/models/${id}`),

    createModel: (data: CreateAiModelRequest) => request.post<AiModelDTO>('/api/ai/models', data),

    updateModel: (id: number, data: UpdateAiModelRequest) =>
        request.put<AiModelDTO>(`/api/ai/models/${id}`, data),

    setModelEnabled: (id: number, enabled: boolean) =>
        request.put<void>(`/api/ai/models/${id}/enabled`, undefined, {
            params: {enabled},
        }),

    deleteModel: (id: number) => request.delete<void>(`/api/ai/models/${id}`),

    setSystemDefaultModel: (id: number) => request.put<void>(`/api/ai/admin/models/${id}/default`),
};

export default aiConfigApi;
