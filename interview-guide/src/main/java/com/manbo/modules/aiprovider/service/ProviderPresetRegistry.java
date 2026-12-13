package com.manbo.modules.aiprovider.service;

import com.manbo.infrastructure.ai.model.AiModelType;
import com.manbo.infrastructure.ai.model.AiProtocol;
import com.manbo.infrastructure.ai.model.AiVendorType;
import com.manbo.modules.aiprovider.dto.ProviderPresetDTO;
import com.manbo.modules.aiprovider.dto.ProviderPresetDTO.PresetModelItem;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.*;

/**
 * 官方与自定义供应商预设注册表（前后端单一事实来源）。
 */
@Component
public class ProviderPresetRegistry {

    public static final String PRESET_CUSTOM = "custom";
    public static final String PRESET_OPENAI = "openai";
    public static final String PRESET_ANTHROPIC = "anthropic";
    public static final String PRESET_DEEPSEEK = "deepseek";
    public static final String PRESET_ALIYUN_BAILIAN = "aliyun-bailian";
    public static final String PRESET_ALIYUN_SPEECH = "aliyun-bailian-speech";
    public static final String PRESET_OLLAMA = "ollama";
    public static final String PRESET_SILICONFLOW = "siliconflow";
    public static final String PRESET_OPENROUTER = "openrouter";
    public static final String PRESET_VOLCENGINE = "volcengine";

    private final Map<String, ProviderPresetDTO> presets;

    public ProviderPresetRegistry() {
        Map<String, ProviderPresetDTO> map = new LinkedHashMap<>();

        map.put(PRESET_DEEPSEEK, ProviderPresetDTO.builder()
                .presetId(PRESET_DEEPSEEK)
                .official(true)
                .vendorType(AiVendorType.DEEPSEEK)
                .displayName("DeepSeek")
                .description("官方 DeepSeek API，填入 API Key 即可拉取模型")
                .defaultBaseUrl("https://api.deepseek.com")
                .defaultProtocol(AiProtocol.OPENAI_CHAT_COMPLETIONS.name())
                .supportedProtocols(List.of(AiProtocol.OPENAI_CHAT_COMPLETIONS.name()))
                .apiKeyRequired(true)
                .systemOnly(false)
                .supportsRemoteDiscovery(true)
                .presetModels(List.of(
                        chatModel("deepseek-chat", "DeepSeek Chat", AiProtocol.OPENAI_CHAT_COMPLETIONS, 65536, 8192),
                        chatModel("deepseek-reasoner", "DeepSeek Reasoner (R1)", AiProtocol.OPENAI_CHAT_COMPLETIONS, 65536, 8192)
                ))
                .build());

        map.put(PRESET_ALIYUN_BAILIAN, ProviderPresetDTO.builder()
                .presetId(PRESET_ALIYUN_BAILIAN)
                .official(true)
                .vendorType(AiVendorType.ALIYUN_BAILIAN)
                .displayName("阿里云百炼")
                .description("DashScope 兼容模式，支持千问对话与向量模型")
                .defaultBaseUrl("https://dashscope.aliyuncs.com/compatible-mode/v1")
                .defaultProtocol(AiProtocol.OPENAI_CHAT_COMPLETIONS.name())
                .supportedProtocols(List.of(
                        AiProtocol.OPENAI_CHAT_COMPLETIONS.name(),
                        AiProtocol.OPENAI_EMBEDDINGS.name()))
                .apiKeyRequired(true)
                .systemOnly(false)
                .supportsRemoteDiscovery(true)
                .presetModels(List.of(
                        chatModel("qwen-plus", "Qwen Plus", AiProtocol.OPENAI_CHAT_COMPLETIONS, 131072, 8192),
                        chatModel("qwen-max", "Qwen Max", AiProtocol.OPENAI_CHAT_COMPLETIONS, 32768, 8192),
                        chatModel("qwen-turbo", "Qwen Turbo", AiProtocol.OPENAI_CHAT_COMPLETIONS, 131072, 8192),
                        embedModel("text-embedding-v3", "Text Embedding v3", AiProtocol.OPENAI_EMBEDDINGS)
                ))
                .build());

        map.put(PRESET_ALIYUN_SPEECH, ProviderPresetDTO.builder()
                .presetId(PRESET_ALIYUN_SPEECH)
                .official(true)
                .vendorType(AiVendorType.ALIYUN_BAILIAN)
                .displayName("阿里云百炼实时语音")
                .description("语音面试专用 WebSocket 实时 ASR / TTS 服务")
                .defaultBaseUrl("wss://dashscope.aliyuncs.com/api-ws/v1")
                .defaultProtocol(AiProtocol.ALIYUN_ASR_REALTIME.name())
                .supportedProtocols(List.of(
                        AiProtocol.ALIYUN_ASR_REALTIME.name(),
                        AiProtocol.ALIYUN_TTS_REALTIME.name()))
                .apiKeyRequired(true)
                .systemOnly(false)
                .supportsRemoteDiscovery(false)
                .presetModels(List.of(
                        PresetModelItem.builder()
                                .modelName("qwen3-asr-flash-realtime")
                                .displayName("Qwen3 ASR Flash Realtime")
                                .modelType(AiModelType.ASR)
                                .apiProtocol(AiProtocol.ALIYUN_ASR_REALTIME.name())
                                .defaultParams(defaultAsrParams())
                                .build(),
                        PresetModelItem.builder()
                                .modelName("qwen3-tts-flash-realtime")
                                .displayName("Qwen3 TTS Flash Realtime")
                                .modelType(AiModelType.TTS)
                                .apiProtocol(AiProtocol.ALIYUN_TTS_REALTIME.name())
                                .defaultParams(defaultTtsParams())
                                .build()
                ))
                .build());

        map.put(PRESET_OPENAI, ProviderPresetDTO.builder()
                .presetId(PRESET_OPENAI)
                .official(true)
                .vendorType(AiVendorType.OPENAI)
                .displayName("OpenAI")
                .description("OpenAI 官方接口，支持 GPT 对话与 Embeddings")
                .defaultBaseUrl("https://api.openai.com/v1")
                .defaultProtocol(AiProtocol.OPENAI_CHAT_COMPLETIONS.name())
                .supportedProtocols(List.of(
                        AiProtocol.OPENAI_CHAT_COMPLETIONS.name(),
                        AiProtocol.OPENAI_RESPONSES.name(),
                        AiProtocol.OPENAI_EMBEDDINGS.name()))
                .apiKeyRequired(true)
                .systemOnly(false)
                .supportsRemoteDiscovery(true)
                .presetModels(List.of(
                        chatModel("gpt-4o", "GPT-4o", AiProtocol.OPENAI_CHAT_COMPLETIONS, 128000, 16384),
                        chatModel("gpt-4o-mini", "GPT-4o mini", AiProtocol.OPENAI_CHAT_COMPLETIONS, 128000, 16384),
                        embedModel("text-embedding-3-small", "Text Embedding 3 Small", AiProtocol.OPENAI_EMBEDDINGS)
                ))
                .build());

        map.put(PRESET_ANTHROPIC, ProviderPresetDTO.builder()
                .presetId(PRESET_ANTHROPIC)
                .official(true)
                .vendorType(AiVendorType.ANTHROPIC)
                .displayName("Anthropic")
                .description("Claude 官方原生 Messages 接口")
                .defaultBaseUrl("https://api.anthropic.com")
                .defaultProtocol(AiProtocol.ANTHROPIC_MESSAGES.name())
                .supportedProtocols(List.of(AiProtocol.ANTHROPIC_MESSAGES.name()))
                .apiKeyRequired(true)
                .systemOnly(false)
                .supportsRemoteDiscovery(true)
                .presetModels(List.of(
                        chatModel("claude-sonnet-4-20250514", "Claude Sonnet 4", AiProtocol.ANTHROPIC_MESSAGES, 200000, 8192),
                        chatModel("claude-3-5-haiku-latest", "Claude 3.5 Haiku", AiProtocol.ANTHROPIC_MESSAGES, 200000, 8192)
                ))
                .build());

        map.put(PRESET_OLLAMA, ProviderPresetDTO.builder()
                .presetId(PRESET_OLLAMA)
                .official(true)
                .vendorType(AiVendorType.OLLAMA)
                .displayName("Ollama（本地服务）")
                .description("本地/局域网自托管 Ollama 原生服务（仅管理员系统级可用）")
                .defaultBaseUrl("http://localhost:11434")
                .defaultProtocol(AiProtocol.OLLAMA_CHAT.name())
                .supportedProtocols(List.of(
                        AiProtocol.OLLAMA_CHAT.name(),
                        AiProtocol.OLLAMA_EMBED.name()))
                .apiKeyRequired(false)
                .systemOnly(true)
                .supportsRemoteDiscovery(true)
                .presetModels(List.of())
                .build());

        map.put(PRESET_SILICONFLOW, ProviderPresetDTO.builder()
                .presetId(PRESET_SILICONFLOW)
                .official(true)
                .vendorType(AiVendorType.CUSTOM)
                .displayName("硅基流动 (SiliconFlow)")
                .description("国内热门开源模型聚合平台，支持 DeepSeek / Qwen / BGE 向量")
                .defaultBaseUrl("https://api.siliconflow.cn/v1")
                .defaultProtocol(AiProtocol.OPENAI_CHAT_COMPLETIONS.name())
                .supportedProtocols(List.of(
                        AiProtocol.OPENAI_CHAT_COMPLETIONS.name(),
                        AiProtocol.OPENAI_EMBEDDINGS.name()))
                .apiKeyRequired(true)
                .systemOnly(false)
                .supportsRemoteDiscovery(true)
                .presetModels(List.of(
                        chatModel("deepseek-ai/DeepSeek-V3", "DeepSeek V3", AiProtocol.OPENAI_CHAT_COMPLETIONS, 65536, 8192),
                        chatModel("deepseek-ai/DeepSeek-R1", "DeepSeek R1", AiProtocol.OPENAI_CHAT_COMPLETIONS, 65536, 8192),
                        embedModel("BAAI/bge-m3", "BGE-M3", AiProtocol.OPENAI_EMBEDDINGS)
                ))
                .build());

        map.put(PRESET_OPENROUTER, ProviderPresetDTO.builder()
                .presetId(PRESET_OPENROUTER)
                .official(true)
                .vendorType(AiVendorType.CUSTOM)
                .displayName("OpenRouter")
                .description("一站式聚合 OpenAI / Claude / DeepSeek 等全球主流模型")
                .defaultBaseUrl("https://openrouter.ai/api/v1")
                .defaultProtocol(AiProtocol.OPENAI_CHAT_COMPLETIONS.name())
                .supportedProtocols(List.of(AiProtocol.OPENAI_CHAT_COMPLETIONS.name()))
                .apiKeyRequired(true)
                .systemOnly(false)
                .supportsRemoteDiscovery(true)
                .presetModels(List.of(
                        chatModel("openai/gpt-4o", "GPT-4o (OpenRouter)", AiProtocol.OPENAI_CHAT_COMPLETIONS, 128000, 16384),
                        chatModel("anthropic/claude-sonnet-4", "Claude Sonnet 4", AiProtocol.OPENAI_CHAT_COMPLETIONS, 200000, 8192),
                        chatModel("deepseek/deepseek-chat", "DeepSeek Chat", AiProtocol.OPENAI_CHAT_COMPLETIONS, 65536, 8192)
                ))
                .build());

        map.put(PRESET_VOLCENGINE, ProviderPresetDTO.builder()
                .presetId(PRESET_VOLCENGINE)
                .official(true)
                .vendorType(AiVendorType.CUSTOM)
                .displayName("火山引擎方舟")
                .description("字节豆包 / DeepSeek 方舟平台（支持模型 ID 或接入点 ID）")
                .defaultBaseUrl("https://ark.cn-beijing.volces.com/api/v3")
                .defaultProtocol(AiProtocol.OPENAI_CHAT_COMPLETIONS.name())
                .supportedProtocols(List.of(
                        AiProtocol.OPENAI_CHAT_COMPLETIONS.name(),
                        AiProtocol.OPENAI_EMBEDDINGS.name()))
                .apiKeyRequired(true)
                .systemOnly(false)
                .supportsRemoteDiscovery(true)
                .presetModels(List.of())
                .build());

        map.put(PRESET_CUSTOM, ProviderPresetDTO.builder()
                .presetId(PRESET_CUSTOM)
                .official(false)
                .vendorType(AiVendorType.CUSTOM)
                .displayName("自定义兼容供应商")
                .description("接入中转站、聚合网关或自建 OpenAI/Anthropic 兼容端点")
                .defaultBaseUrl("")
                .defaultProtocol(AiProtocol.OPENAI_CHAT_COMPLETIONS.name())
                .supportedProtocols(List.of(
                        AiProtocol.OPENAI_CHAT_COMPLETIONS.name(),
                        AiProtocol.OPENAI_EMBEDDINGS.name()))
                .apiKeyRequired(false)
                .systemOnly(false)
                .supportsRemoteDiscovery(true)
                .presetModels(List.of())
                .build());

        this.presets = Collections.unmodifiableMap(map);
    }

    private static PresetModelItem chatModel(
            String modelName, String displayName, AiProtocol protocol, int contextWindow, int maxOutputTokens) {
        return PresetModelItem.builder()
                .modelName(modelName)
                .displayName(displayName)
                .modelType(AiModelType.CHAT)
                .apiProtocol(protocol.name())
                .contextWindow(contextWindow)
                .maxOutputTokens(maxOutputTokens)
                .defaultParams(Map.of())
                .build();
    }

    private static PresetModelItem embedModel(String modelName, String displayName, AiProtocol protocol) {
        return PresetModelItem.builder()
                .modelName(modelName)
                .displayName(displayName)
                .modelType(AiModelType.EMBEDDING)
                .apiProtocol(protocol.name())
                .defaultParams(Map.of())
                .build();
    }

    private static Map<String, Object> defaultAsrParams() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("language", "zh");
        map.put("format", "pcm");
        map.put("sample_rate", 16000);
        map.put("enable_turn_detection", true);
        map.put("turn_detection_type", "server_vad");
        map.put("turn_detection_threshold", 0.2);
        map.put("turn_detection_silence_duration_ms", 800);
        return map;
    }

    private static Map<String, Object> defaultTtsParams() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("voice", "Cherry");
        map.put("format", "pcm");
        map.put("sample_rate", 24000);
        map.put("mode", "server_commit");
        map.put("language_type", "Chinese");
        map.put("speech_rate", 1.0);
        map.put("volume", 50);
        return map;
    }

    public List<ProviderPresetDTO> listForUser(boolean isAdmin) {
        return presets.values().stream()
                .filter(p -> isAdmin || !p.systemOnly())
                .toList();
    }

    public Optional<ProviderPresetDTO> findById(String presetId) {
        if (!StringUtils.hasText(presetId)) {
            return Optional.empty();
        }
        return Optional.ofNullable(presets.get(presetId.trim().toLowerCase(Locale.ROOT)));
    }

    /**
     * 按已有供应商推断对应预设（用于历史未记录 presetId 的存量记录提供兜底推荐模型）。
     */
    public Optional<ProviderPresetDTO> inferPreset(AiVendorType vendorType, List<String> supportedProtocols) {
        if (supportedProtocols != null && (supportedProtocols.contains(AiProtocol.ALIYUN_ASR_REALTIME.name())
                || supportedProtocols.contains(AiProtocol.ALIYUN_TTS_REALTIME.name()))) {
            return Optional.ofNullable(presets.get(PRESET_ALIYUN_SPEECH));
        }
        if (vendorType == null) {
            return Optional.empty();
        }
        return switch (vendorType) {
            case OPENAI -> Optional.ofNullable(presets.get(PRESET_OPENAI));
            case ANTHROPIC -> Optional.ofNullable(presets.get(PRESET_ANTHROPIC));
            case DEEPSEEK -> Optional.ofNullable(presets.get(PRESET_DEEPSEEK));
            case ALIYUN_BAILIAN -> Optional.ofNullable(presets.get(PRESET_ALIYUN_BAILIAN));
            case OLLAMA -> Optional.ofNullable(presets.get(PRESET_OLLAMA));
            case CUSTOM -> Optional.ofNullable(presets.get(PRESET_CUSTOM));
        };
    }

    /**
     * 将自定义供应商的简化「接口风格」展开为底层协议列表。
     */
    public List<String> resolveProtocolsByApiStyle(String apiStyle, boolean includeEmbedding) {
        if (!StringUtils.hasText(apiStyle)) {
            return includeEmbedding
                    ? List.of(AiProtocol.OPENAI_CHAT_COMPLETIONS.name(), AiProtocol.OPENAI_EMBEDDINGS.name())
                    : List.of(AiProtocol.OPENAI_CHAT_COMPLETIONS.name());
        }
        return switch (apiStyle.trim().toUpperCase(Locale.ROOT)) {
            case "ANTHROPIC_COMPATIBLE" -> List.of(AiProtocol.ANTHROPIC_MESSAGES.name());
            case "OLLAMA_NATIVE" -> includeEmbedding
                    ? List.of(AiProtocol.OLLAMA_CHAT.name(), AiProtocol.OLLAMA_EMBED.name())
                    : List.of(AiProtocol.OLLAMA_CHAT.name());
            case "OPENAI_COMPATIBLE" -> includeEmbedding
                    ? List.of(AiProtocol.OPENAI_CHAT_COMPLETIONS.name(), AiProtocol.OPENAI_EMBEDDINGS.name())
                    : List.of(AiProtocol.OPENAI_CHAT_COMPLETIONS.name());
            default -> List.of(AiProtocol.OPENAI_CHAT_COMPLETIONS.name());
        };
    }
}
