package com.manbo.modules.aiprovider.service;

import com.manbo.infrastructure.ai.model.*;
import com.manbo.infrastructure.config.AiProviderProperties;
import com.manbo.infrastructure.config.AiProviderProperties.Provider;
import com.manbo.infrastructure.crypto.AesGcmCryptoService;
import com.manbo.modules.aiprovider.model.AiModel;
import com.manbo.modules.aiprovider.model.AiProviderConfig;
import com.manbo.modules.aiprovider.repository.AiModelRepository;
import com.manbo.modules.aiprovider.repository.AiProviderConfigRepository;
import com.manbo.modules.voiceinterview.config.VoiceInterviewProperties;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.ObjectUtils;
import org.springframework.util.StringUtils;

import java.util.*;

/**
 * AI 三表启动引导服务：仅当 {@code ai_provider_configs (scope=SYSTEM)} 为空时，
 * 将 {@code app.ai.providers} 作为可选种子幂等播种为 SYSTEM 供应商与模型记录。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiProviderBootstrapService {

    private static final String DEFAULT_SPEECH_PROVIDER_CODE = "aliyun-speech";
    private static final String DEFAULT_SPEECH_BASE_URL = "wss://dashscope.aliyuncs.com/api-ws/v1";
    private static final String REALTIME_SUFFIX = "/realtime";
    private final AiProviderProperties properties;
    private final AiProviderConfigRepository providerConfigRepository;
    private final AiModelRepository modelRepository;
    private final AesGcmCryptoService cryptoService;
    private final VoiceInterviewProperties voiceInterviewProperties;

    @PostConstruct
    @Transactional
    public void bootstrapIfNecessary() {
        seedSystemLlmProvidersIfEmpty();
        seedSystemSpeechModelsIfEmpty();
    }

    @PostConstruct
    @Transactional
    public void seedSystemLlmProvidersIfEmpty() {
        if (providerConfigRepository.countByScopeAndOwnerKey(AiScope.SYSTEM, CurrentUserContext.SYSTEM_OWNER_KEY) > 0) {
            return;
        }
        Map<String, Provider> providers = properties.getProviders();
        if (providers == null || providers.isEmpty()) {
            log.info("未配置 app.ai.providers 种子，跳过初始化（等待后台页面配置）");
            return;
        }

        String defaultChatCode = trimOrNull(properties.getDefaultProvider());
        String defaultEmbedCode = StringUtils.hasText(properties.getDefaultEmbeddingProvider())
                ? properties.getDefaultEmbeddingProvider().trim()
                : defaultChatCode;

        List<AiProviderConfig> seededProviders = new ArrayList<>();
        List<AiModel> seededChatModels = new ArrayList<>();
        List<AiModel> seededEmbedModels = new ArrayList<>();
        boolean defaultProviderAssigned = false;
        boolean defaultChatAssigned = false;
        boolean defaultEmbedAssigned = false;
        int priority = 10;

        for (Map.Entry<String, Provider> entry : providers.entrySet()) {
            String code = trimOrNull(entry.getKey());
            Provider cfg = entry.getValue();
            if (code == null || ObjectUtils.isEmpty(cfg) || !StringUtils.hasText(cfg.getBaseUrl())) {
                continue;
            }
            boolean hasChat = StringUtils.hasText(cfg.getModel());
            boolean hasEmbed = cfg.supportsEmbedding();
            if (!hasChat && !hasEmbed) {
                continue;
            }

            AiVendorType vendorType = inferVendorType(code);
            String normalizedBaseUrl = stripTrailingSlashes(cfg.getBaseUrl());
            boolean ollamaNative = vendorType == AiVendorType.OLLAMA
                    && !normalizedBaseUrl.toLowerCase(Locale.ROOT).endsWith("/v1");

            String chatProtocol = ollamaNative
                    ? AiProtocol.OLLAMA_CHAT.name()
                    : AiProtocol.OPENAI_CHAT_COMPLETIONS.name();
            String embedProtocol = ollamaNative
                    ? AiProtocol.OLLAMA_EMBED.name()
                    : AiProtocol.OPENAI_EMBEDDINGS.name();

            List<String> supportedProtocols = new ArrayList<>();
            if (hasChat) {
                supportedProtocols.add(chatProtocol);
            }
            if (hasEmbed) {
                supportedProtocols.add(embedProtocol);
            }
            String defaultProtocol = supportedProtocols.getFirst();

            String plainKey = trimOrNull(cfg.getApiKey());
            boolean isDefaultProvider = !defaultProviderAssigned && code.equalsIgnoreCase(defaultChatCode);
            if (isDefaultProvider) {
                defaultProviderAssigned = true;
            }

            AiProviderConfig savedProvider = providerConfigRepository.save(AiProviderConfig.builder()
                    .scope(AiScope.SYSTEM)
                    .ownerUserId(null)
                    .providerCode(code)
                    .displayName(code)
                    .vendorType(vendorType)
                    .baseUrl(normalizedBaseUrl)
                    .apiKeyEncrypted(plainKey != null ? cryptoService.encrypt(plainKey) : null)
                    .apiKeyMask(ApiKeyMasker.mask(plainKey))
                    .defaultProtocol(defaultProtocol)
                    .supportedProtocols(supportedProtocols)
                    .enabled(true)
                    .defaultProvider(isDefaultProvider)
                    .priority(priority)
                    .lastTestStatus(ProviderTestStatus.UNTESTED)
                    .build());
            seededProviders.add(savedProvider);

            if (hasChat) {
                Map<String, Object> chatParams = new LinkedHashMap<>();
                if (cfg.getTemperature() != null) {
                    chatParams.put("temperature", cfg.getTemperature());
                }
                boolean isDefaultChat = !defaultChatAssigned && code.equalsIgnoreCase(defaultChatCode);
                if (isDefaultChat) {
                    defaultChatAssigned = true;
                }
                AiModel savedChat = modelRepository.save(AiModel.builder()
                        .providerId(savedProvider.getId())
                        .scope(AiScope.SYSTEM)
                        .ownerUserId(null)
                        .modelName(cfg.getModel().trim())
                        .displayName(cfg.getModel().trim())
                        .modelType(AiModelType.CHAT)
                        .apiProtocol(chatProtocol)
                        .defaultParams(chatParams)
                        .enabled(true)
                        .defaultModel(isDefaultChat)
                        .priority(priority)
                        .build());
                seededChatModels.add(savedChat);
            }

            if (hasEmbed) {
                Integer dimensions = resolveEmbeddingDimensions(cfg.getEmbeddingDimensions());
                Map<String, Object> embedParams = new LinkedHashMap<>();
                if (dimensions != null && dimensions > 0) {
                    embedParams.put("dimensions", dimensions);
                }
                boolean isDefaultEmbed = !defaultEmbedAssigned && code.equalsIgnoreCase(defaultEmbedCode);
                if (isDefaultEmbed) {
                    defaultEmbedAssigned = true;
                }
                AiModel savedEmbed = modelRepository.save(AiModel.builder()
                        .providerId(savedProvider.getId())
                        .scope(AiScope.SYSTEM)
                        .ownerUserId(null)
                        .modelName(cfg.getEmbeddingModel().trim())
                        .displayName(cfg.getEmbeddingModel().trim())
                        .modelType(AiModelType.EMBEDDING)
                        .apiProtocol(embedProtocol)
                        .defaultParams(embedParams)
                        .enabled(true)
                        .defaultModel(isDefaultEmbed)
                        .priority(priority)
                        .build());
                seededEmbedModels.add(savedEmbed);
            }

            priority += 10;
        }

        // 若 YAML 的 defaultProvider / defaultEmbeddingProvider 未命中任何有效种子，兜底将首个模型设为默认
        if (!defaultProviderAssigned && !seededProviders.isEmpty()) {
            AiProviderConfig first = seededProviders.getFirst();
            first.setDefaultProvider(true);
            providerConfigRepository.save(first);
        }
        if (!defaultChatAssigned && !seededChatModels.isEmpty()) {
            AiModel firstChat = seededChatModels.getFirst();
            firstChat.setDefaultModel(true);
            modelRepository.save(firstChat);
        }
        if (!defaultEmbedAssigned && !seededEmbedModels.isEmpty()) {
            AiModel firstEmbed = seededEmbedModels.getFirst();
            firstEmbed.setDefaultModel(true);
            modelRepository.save(firstEmbed);
        }

        log.info("AI 三表启动播种完成: providers={}, chatModels={}, embeddingModels={}",
                seededProviders.size(), seededChatModels.size(), seededEmbedModels.size());
    }

    /**
     * 幂等播种 SYSTEM 作用域的实时 ASR / TTS 默认模型（仅当尚无 ASR 且尚无 TTS 模型且配置了有效密钥时执行）。
     */
    private void seedSystemSpeechModelsIfEmpty() {
        boolean hasAsrModel = !modelRepository
                .findByScopeAndOwnerKeyAndModelTypeOrderByPriorityAscIdAsc(
                        AiScope.SYSTEM, CurrentUserContext.SYSTEM_OWNER_KEY, AiModelType.ASR)
                .isEmpty();
        boolean hasTtsModel = !modelRepository
                .findByScopeAndOwnerKeyAndModelTypeOrderByPriorityAscIdAsc(
                        AiScope.SYSTEM, CurrentUserContext.SYSTEM_OWNER_KEY, AiModelType.TTS)
                .isEmpty();
        if (hasAsrModel && hasTtsModel) {
            return;
        }

        VoiceInterviewProperties.QwenConfig qwen = voiceInterviewProperties.getQwen();
        if (qwen == null) {
            return;
        }
        VoiceInterviewProperties.AsrConfig asr = qwen.getAsr();
        VoiceInterviewProperties.QwenTtsConfig tts = qwen.getTts();

        String asrKey = asr != null ? trimOrNull(asr.getApiKey()) : null;
        String ttsKey = tts != null ? trimOrNull(tts.getApiKey()) : null;
        String sharedKey = asrKey != null ? asrKey : ttsKey;
        if (sharedKey == null) {
            log.info("未配置语音 ASR/TTS 种子 API Key，跳过语音模型初始化（等待后台页面配置）");
            return;
        }

        String rawWsUrl = (asr != null && StringUtils.hasText(asr.getUrl()))
                ? asr.getUrl()
                : (tts != null && StringUtils.hasText(tts.getUrl()) ? tts.getUrl() : DEFAULT_SPEECH_BASE_URL);
        String baseUrl = normalizeSpeechBaseUrl(rawWsUrl);

        AiProviderConfig speechProvider = providerConfigRepository
                .findByScopeAndOwnerKeyAndProviderCode(
                        AiScope.SYSTEM, CurrentUserContext.SYSTEM_OWNER_KEY, DEFAULT_SPEECH_PROVIDER_CODE)
                .orElseGet(() -> providerConfigRepository.save(AiProviderConfig.builder()
                        .scope(AiScope.SYSTEM)
                        .ownerUserId(null)
                        .providerCode(DEFAULT_SPEECH_PROVIDER_CODE)
                        .displayName("阿里云百炼实时语音")
                        .vendorType(AiVendorType.ALIYUN_BAILIAN)
                        .baseUrl(baseUrl)
                        .apiKeyEncrypted(cryptoService.encrypt(sharedKey))
                        .apiKeyMask(ApiKeyMasker.mask(sharedKey))
                        .defaultProtocol(AiProtocol.ALIYUN_ASR_REALTIME.name())
                        .supportedProtocols(List.of(
                                AiProtocol.ALIYUN_ASR_REALTIME.name(),
                                AiProtocol.ALIYUN_TTS_REALTIME.name()))
                        .enabled(true)
                        .defaultProvider(false)
                        .priority(50)
                        .lastTestStatus(ProviderTestStatus.UNTESTED)
                        .build()));

        int seededCount = 0;
        if (!hasAsrModel && asr != null && StringUtils.hasText(asr.getModel())) {
            Map<String, Object> asrParams = new LinkedHashMap<>();
            asrParams.put("language", asr.getLanguage());
            asrParams.put("format", asr.getFormat());
            asrParams.put("sample_rate", asr.getSampleRate());
            asrParams.put("enable_turn_detection", asr.isEnableTurnDetection());
            asrParams.put("turn_detection_type", asr.getTurnDetectionType());
            asrParams.put("turn_detection_threshold", asr.getTurnDetectionThreshold());
            asrParams.put("turn_detection_silence_duration_ms", asr.getTurnDetectionSilenceDurationMs());

            modelRepository.save(AiModel.builder()
                    .providerId(speechProvider.getId())
                    .scope(AiScope.SYSTEM)
                    .ownerUserId(null)
                    .modelName(asr.getModel().trim())
                    .displayName(asr.getModel().trim())
                    .modelType(AiModelType.ASR)
                    .apiProtocol(AiProtocol.ALIYUN_ASR_REALTIME.name())
                    .defaultParams(asrParams)
                    .enabled(true)
                    .defaultModel(true)
                    .priority(10)
                    .build());
            seededCount++;
        }

        if (!hasTtsModel && tts != null && StringUtils.hasText(tts.getModel())) {
            Map<String, Object> ttsParams = new LinkedHashMap<>();
            ttsParams.put("voice", tts.getVoice());
            ttsParams.put("format", tts.getFormat());
            ttsParams.put("sample_rate", tts.getSampleRate());
            ttsParams.put("mode", tts.getMode());
            ttsParams.put("language_type", tts.getLanguageType());
            ttsParams.put("speech_rate", tts.getSpeechRate());
            ttsParams.put("volume", tts.getVolume());

            modelRepository.save(AiModel.builder()
                    .providerId(speechProvider.getId())
                    .scope(AiScope.SYSTEM)
                    .ownerUserId(null)
                    .modelName(tts.getModel().trim())
                    .displayName(tts.getModel().trim())
                    .modelType(AiModelType.TTS)
                    .apiProtocol(AiProtocol.ALIYUN_TTS_REALTIME.name())
                    .defaultParams(ttsParams)
                    .enabled(true)
                    .defaultModel(true)
                    .priority(10)
                    .build());
            seededCount++;
        }

        if (seededCount > 0) {
            log.info("语音模型启动播种完成: providerCode={}, baseUrl={}, seededModels={}",
                    speechProvider.getProviderCode(), baseUrl, seededCount);
        }
    }

    private String normalizeSpeechBaseUrl(String rawUrl) {
        String normalized = stripTrailingSlashes(rawUrl);
        if (normalized.toLowerCase(Locale.ROOT).endsWith(REALTIME_SUFFIX)) {
            normalized = normalized.substring(0, normalized.length() - REALTIME_SUFFIX.length());
            normalized = stripTrailingSlashes(normalized);
        }
        return normalized.isEmpty() ? DEFAULT_SPEECH_BASE_URL : normalized;
    }

    private AiVendorType inferVendorType(String providerCode) {
        String normalized = providerCode.toLowerCase(Locale.ROOT);
        if (normalized.contains("aliyun") || normalized.contains("dashscope") || normalized.contains("bailian")) {
            return AiVendorType.ALIYUN_BAILIAN;
        }
        if (normalized.contains("deepseek")) {
            return AiVendorType.DEEPSEEK;
        }
        if (normalized.contains("ollama")) {
            return AiVendorType.OLLAMA;
        }
        if (normalized.contains("anthropic") || normalized.contains("claude")) {
            return AiVendorType.ANTHROPIC;
        }
        if (normalized.contains("openai")) {
            return AiVendorType.OPENAI;
        }
        return AiVendorType.CUSTOM;
    }

    private Integer resolveEmbeddingDimensions(Integer configuredDimensions) {
        if (configuredDimensions != null && configuredDimensions > 0) {
            return configuredDimensions;
        }
        return properties.getEmbeddingDimensions();
    }

    private String stripTrailingSlashes(String value) {
        String trimmed = value.trim();
        int end = trimmed.length();
        while (end > 0 && trimmed.charAt(end - 1) == '/') {
            end--;
        }
        return trimmed.substring(0, end);
    }

    private String trimOrNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
