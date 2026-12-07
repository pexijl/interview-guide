import request from './request';
import type {
    ProviderItem,
    CreateProviderRequest,
    UpdateProviderRequest,
    ProviderTestResult,
    DefaultProvider,
    AsrConfig,
    TtsConfig,
    AsrConfigRequest,
    TtsConfigRequest,
} from '../types/llmProvider';

export const llmProviderApi = {
    list: () => request.get<ProviderItem[]>('/api/ai-provider/list'),

    get: (id: string) => request.get<ProviderItem>(`/api/ai-provider/${id}`),

    create: (data: CreateProviderRequest) => request.post<void>('/api/ai-provider', data),

    update: (id: string, data: UpdateProviderRequest) => request.put<void>(`/api/ai-provider/${id}`, data),

    delete: (id: string) => request.delete<void>(`/api/ai-provider/${id}`),

    test: (id: string) => request.post<ProviderTestResult>(`/api/ai-provider/${id}/test`),

    reload: () => request.post<void>('/api/ai-provider/reload'),

    getDefaultProvider: () => request.get<DefaultProvider>('/api/ai-provider/default-provider'),

    updateDefaultProvider: (data: DefaultProvider) => request.put<void>('/api/ai-provider/default-provider', data),

    updateDefaultEmbeddingProvider: (data: DefaultProvider) => request.put<void>('/api/ai-provider/default-embedding-provider', data),

    // Voice ASR/TTS Config
    getAsrConfig: () => request.get<AsrConfig>('/api/ai-provider/voice/asr'),

    updateAsrConfig: (data: AsrConfigRequest) => request.put<void>('/api/ai-provider/voice/asr', data),

    getTtsConfig: () => request.get<TtsConfig>('/api/ai-provider/voice/tts'),

    updateTtsConfig: (data: TtsConfigRequest) => request.put<void>('/api/ai-provider/voice/tts', data),

    testAsr: () => request.post<ProviderTestResult>('/api/ai-provider/voice/asr/test'),
};
