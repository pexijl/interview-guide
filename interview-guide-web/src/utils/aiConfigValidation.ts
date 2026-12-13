import type {AiVendorType, ProtocolDescriptor} from '../types/aiConfig';

export const FORBIDDEN_ENDPOINT_SUFFIXES = [
    '/chat/completions',
    '/responses',
    '/messages',
    '/embeddings',
    '/api/chat',
    '/api/embed',
    '/api/embeddings',
    '/api/generate',
    '/realtime',
] as const;

export const OLLAMA_NATIVE_PROTOCOLS = new Set(['OLLAMA_CHAT', 'OLLAMA_EMBED']);

export const INCOMPATIBLE_TTS_PREFIXES = ['cosyvoice-', 'sambert-', 'qwen-audio-'] as const;

export const VENDOR_META: Record<
    AiVendorType,
    { label: string; defaultBaseUrl: string; defaultProtocols: string[] }
> = {
    OPENAI: {
        label: 'OpenAI',
        defaultBaseUrl: 'https://api.openai.com/v1',
        defaultProtocols: ['OPENAI_CHAT_COMPLETIONS', 'OPENAI_EMBEDDINGS'],
    },
    ANTHROPIC: {
        label: 'Anthropic',
        defaultBaseUrl: 'https://api.anthropic.com',
        defaultProtocols: ['ANTHROPIC_MESSAGES'],
    },
    ALIYUN_BAILIAN: {
        label: '阿里云百炼 (DashScope)',
        defaultBaseUrl: 'https://dashscope.aliyuncs.com/compatible-mode/v1',
        defaultProtocols: ['OPENAI_CHAT_COMPLETIONS', 'OPENAI_EMBEDDINGS'],
    },
    DEEPSEEK: {
        label: 'DeepSeek',
        defaultBaseUrl: 'https://api.deepseek.com',
        defaultProtocols: ['OPENAI_CHAT_COMPLETIONS'],
    },
    OLLAMA: {
        label: 'Ollama（本地/自托管）',
        defaultBaseUrl: 'http://localhost:11434',
        defaultProtocols: ['OLLAMA_CHAT', 'OLLAMA_EMBED'],
    },
    CUSTOM: {
        label: '自定义兼容端点',
        defaultBaseUrl: '',
        defaultProtocols: ['OPENAI_CHAT_COMPLETIONS'],
    },
};

export function validateProviderBaseUrl(
    rawUrl: string,
    supportedProtocols: string[],
    descriptors: ProtocolDescriptor[]
): string | null {
    const trimmed = rawUrl.trim();
    if (!trimmed) {
        return 'Base URL 不能为空';
    }

    let parsed: URL;
    try {
        parsed = new URL(trimmed);
    } catch {
        return 'Base URL 格式非法，请输入包含协议头的完整地址';
    }

    const scheme = parsed.protocol.replace(/:$/, '').toLowerCase();
    const normalizedPath = parsed.pathname.replace(/\/+$/, '').toLowerCase();

    // 1. 校验各协议允许的 Scheme 交集
    const matchedDescriptors = descriptors.filter((d) =>
        supportedProtocols.includes(d.protocol)
    );
    if (matchedDescriptors.length > 0) {
        let allowed: Set<string> | undefined;

        for (const desc of matchedDescriptors) {
            const next = new Set<string>(
                (desc.allowedSchemes ?? ['http', 'https']).map((s: string) => s.toLowerCase())
            );
            allowed = allowed
                ? new Set<string>([...allowed].filter((s) => next.has(s)))
                : next;
        }
        if (allowed && allowed.size === 0) {
            return '所选协议的 URL 协议头冲突（HTTP 与 WebSocket 协议不能混配在同一个供应商下）';
        }
        if (allowed && !allowed.has(scheme)) {
            return `当前协议仅允许 ${Array.from(allowed).join(' / ')}:// 地址`;
        }
    } else if (!['http', 'https', 'ws', 'wss'].includes(scheme)) {
        return '仅支持 http / https / ws / wss 协议';
    }

    // 2. 禁止在 baseUrl 末尾填写具体端点后缀
    for (const suffix of FORBIDDEN_ENDPOINT_SUFFIXES) {
        if (normalizedPath.endsWith(suffix)) {
            return `Base URL 不应包含具体端点路径 "${suffix}"，请只填写根地址`;
        }
    }

    // 3. Ollama 原生协议禁止带 /v1
    const hasOllamaNative = supportedProtocols.some((p) => OLLAMA_NATIVE_PROTOCOLS.has(p));
    if (hasOllamaNative && (normalizedPath === '/v1' || normalizedPath.endsWith('/v1'))) {
        return 'Ollama 原生协议（OLLAMA_CHAT / OLLAMA_EMBED）的 Base URL 不应包含 /v1';
    }

    return null;
}

export function validateModelNameForProtocol(
    modelName: string,
    effectiveProtocol: string
): string | null {
    const trimmed = modelName.trim();
    if (!trimmed) {
        return '模型名称不能为空';
    }
    if (effectiveProtocol === 'ALIYUN_TTS_REALTIME') {
        const lower = trimmed.toLowerCase();
        const matched = INCOMPATIBLE_TTS_PREFIXES.find((prefix) => lower.startsWith(prefix));
        if (matched) {
            return `模型 "${trimmed}" 不兼容 ALIYUN_TTS_REALTIME（不支持 ${matched}* 系列，请使用 qwen3-tts-flash-realtime 等实时模型）`;
        }
    }
    return null;
}

export function validateEmbeddingDimensions(value: unknown): string | null {
    if (value === undefined || value === null || value === '') {
        return null;
    }
    const num = Number(value);
    if (!Number.isInteger(num) || num <= 0) {
        return '向量维度（dimensions）必须为正整数';
    }
    return null;
}

export function parseOptionalJsonObject<T = Record<string, unknown>>(
    raw: string,
    fieldLabel: string
): { value?: T; error?: string } {
    const trimmed = raw.trim();
    if (!trimmed) {
        return {};
    }
    try {
        const parsed: unknown = JSON.parse(trimmed);
        if (parsed === null || typeof parsed !== 'object' || Array.isArray(parsed)) {
            return {error: `${fieldLabel} 必须是合法的 JSON 对象`};
        }
        return {value: parsed as T};
    } catch {
        return {error: `${fieldLabel} JSON 语法有误`};
    }
}
