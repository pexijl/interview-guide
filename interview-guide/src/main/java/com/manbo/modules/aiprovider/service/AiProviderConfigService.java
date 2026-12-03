package com.manbo.modules.aiprovider.service;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.infrastructure.ai.AiProviderRegistry;
import com.manbo.infrastructure.ai.OpenAiClientFactory;
import com.manbo.infrastructure.ai.QwenAsrService;
import com.manbo.infrastructure.ai.QwenTtsService;
import com.manbo.infrastructure.config.AiProviderProperties;
import com.manbo.infrastructure.crypto.AesGcmCryptoService;
import com.manbo.modules.aiprovider.dto.*;
import com.manbo.modules.aiprovider.model.AiGlobalSetting;
import com.manbo.modules.aiprovider.model.AiProvider;
import com.manbo.modules.aiprovider.repository.AiGlobalSettingRepository;
import com.manbo.modules.aiprovider.repository.AiProviderRepository;
import com.manbo.modules.voiceinterview.config.VoiceInterviewProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.boot.http.client.InetAddressFilter;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.net.InetAddress;
import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * AI 供应商配置服务：供管理后台维护 Provider、默认 Provider 以及语音 ASR/TTS 参数。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiProviderConfigService {

    /**
     * AI 供应商配置属性（{@code app.ai.*}），legacy 模式下的数据源。
     */
    private final AiProviderProperties properties;
    /**
     * 供应商注册表：配置变更后调用 reload，使新配置立即生效。
     */
    private final AiProviderRegistry registry;
    /**
     * Provider 仓储，数据库模式下的数据源；为 {@code null} 时进入 legacy 模式。
     */
    private final AiProviderRepository providerRepository;
    /**
     * 全局设置仓储（单行表），保存默认对话 Provider 与默认向量 Provider。
     */
    private final AiGlobalSettingRepository globalSettingRepository;
    /**
     * API Key 加解密服务（AES-256-GCM），负责密文的落库与还原。
     */
    private final AesGcmCryptoService cryptoService;
    /**
     * 读写锁：读锁保护查询与连通性测试，写锁保护配置变更。
     */
    private final ReentrantReadWriteLock rwLock = new ReentrantReadWriteLock();
    /**
     * 语音面试配置，ASR/TTS 参数的来源与运行时载体。
     */
    private final VoiceInterviewProperties voiceProperties;
    /**
     * 语音识别服务，ASR 配置变更后需要 reload 才会生效。
     */
    private final QwenAsrService asrService;
    /**
     * 语音合成服务，TTS 配置变更后需要 reload 才会生效。
     */
    private final QwenTtsService ttsService;

    // ===== Read operations (read lock) =====

    /**
     * 列出全部 Provider。
     * <p>API Key 只返回脱敏后的掩码值；默认 Provider 标记来自当前全局设置。
     *
     * @return Provider 列表（数据库模式读表，legacy 模式读配置属性）
     */
    public List<ProviderDTO> listProviders() {
        rwLock.readLock().lock();
        try {
            AiGlobalSetting setting = getGlobalSettingOrThrow();
            return providerRepository.findAll().stream()
                    .map(provider -> ProviderDTO.builder()
                            .id(provider.getId())
                            .baseUrl(provider.getBaseUrl())
                            .maskedApiKey(maskApiKey(decryptApiKey(provider)))
                            .model(provider.getModel())
                            .embeddingModel(provider.getEmbeddingModel())
                            .embeddingDimensions(resolveEmbeddingDimensions(provider.getEmbeddingDimensions()))
                            .supportsEmbedding(provider.isSupportsEmbedding())
                            .temperature(provider.getTemperature())
                            .defaultChatProvider(provider.getId().equals(setting.getDefaultChatProviderId()))
                            .defaultEmbeddingProvider(provider.getId().equals(setting.getDefaultEmbeddingProviderId()))
                            .build())
                    .toList();
        } finally {
            rwLock.readLock().unlock();
        }
    }

    /**
     * 按 ID 查询单个 Provider。
     *
     * @param id Provider ID
     * @return Provider 详情（API Key 已脱敏）
     */
    public ProviderDTO getProvider(String id) {
        rwLock.readLock().lock();
        try {
            AiGlobalSetting setting = getGlobalSettingOrThrow();
            AiProvider provider = getProviderEntityOrThrow(id);
            return ProviderDTO.builder()
                    .id(id)
                    .baseUrl(provider.getBaseUrl())
                    .maskedApiKey(maskApiKey(decryptApiKey(provider)))
                    .model(provider.getModel())
                    .embeddingModel(provider.getEmbeddingModel())
                    .embeddingDimensions(resolveEmbeddingDimensions(provider.getEmbeddingDimensions()))
                    .supportsEmbedding(provider.isSupportsEmbedding())
                    .temperature(provider.getTemperature())
                    .defaultChatProvider(id.equals(setting.getDefaultChatProviderId()))
                    .defaultEmbeddingProvider(id.equals(setting.getDefaultEmbeddingProviderId()))
                    .build();
        } finally {
            rwLock.readLock().unlock();
        }
    }

    /**
     * 查询当前默认的对话 Provider 与向量 Provider。
     *
     * @return 默认 Provider 配置
     */
    public DefaultProviderDTO getDefaultProvider() {
        rwLock.readLock().lock();
        try {
            AiGlobalSetting setting = getGlobalSettingOrThrow();
            return new DefaultProviderDTO(
                    setting.getDefaultChatProviderId(),
                    setting.getDefaultEmbeddingProviderId());
        } finally {
            rwLock.readLock().unlock();
        }
    }

    /**
     * 查询语音识别（ASR）配置。
     *
     * @return ASR 配置（API Key 已脱敏）
     */
    public AsrConfigDTO getAsrConfig() {
        rwLock.readLock().lock();
        try {
            VoiceInterviewProperties.AsrConfig asr = voiceProperties.getQwen().getAsr();
            return AsrConfigDTO.builder()
                    .url(asr.getUrl())
                    .model(asr.getModel())
                    .maskedApiKey(maskApiKey(asr.getApiKey()))
                    .language(asr.getLanguage())
                    .format(asr.getFormat())
                    .sampleRate(asr.getSampleRate())
                    .enableTurnDetection(asr.isEnableTurnDetection())
                    .turnDetectionType(asr.getTurnDetectionType())
                    .turnDetectionThreshold(asr.getTurnDetectionThreshold())
                    .turnDetectionSilenceDurationMs(asr.getTurnDetectionSilenceDurationMs())
                    .build();
        } finally {
            rwLock.readLock().unlock();
        }
    }

    /**
     * 查询语音合成（TTS）配置。
     *
     * @return TTS 配置（API Key 已脱敏）
     */
    public TtsConfigDTO getTtsConfig() {
        rwLock.readLock().lock();
        try {
            VoiceInterviewProperties.QwenTtsConfig tts = voiceProperties.getQwen().getTts();
            return TtsConfigDTO.builder()
                    .model(tts.getModel())
                    .maskedApiKey(maskApiKey(tts.getApiKey()))
                    .voice(tts.getVoice())
                    .format(tts.getFormat())
                    .sampleRate(tts.getSampleRate())
                    .mode(tts.getMode())
                    .languageType(tts.getLanguageType())
                    .speechRate(tts.getSpeechRate())
                    .volume(tts.getVolume())
                    .build();
        } finally {
            rwLock.readLock().unlock();
        }
    }

    /**
     * 对指定 Provider 做连通性测试。
     * <p>真正发起一次 {@code max_tokens=1} 的对话请求，能同时验证地址、密钥与模型可用性。
     *
     * @param id Provider ID
     * @return 测试结果（失败时携带状态码与响应摘要）
     */
    public ProviderTestResult testProvider(String id) {
        rwLock.readLock().lock();
        try {
            ProviderRuntimeConfig config = getProviderRuntimeConfigOrThrow(id);

            return doTestProvider(config, id);
        } finally {
            rwLock.readLock().unlock();
        }
    }

    /**
     * 测试 ASR 服务是否可达。
     * <p>仅做 TCP 端口连通性探测，不校验 API Key、模型权限与识别能力。
     *
     * @return 测试结果
     */
    public ProviderTestResult testAsrConfig() {
        rwLock.readLock().lock();
        try {
            VoiceInterviewProperties.AsrConfig asr = voiceProperties.getQwen().getAsr();
            try {
                java.net.URI wsUri = java.net.URI.create(asr.getUrl());
                String host = wsUri.getHost();
                int port = wsUri.getPort() > 0 ? wsUri.getPort() : (wsUri.getScheme().equals("wss") ? 443 : 80);
                java.net.InetSocketAddress address = new java.net.InetSocketAddress(host, port);
                java.net.Socket socket = new java.net.Socket();
                socket.connect(address, 5000);
                socket.close();
                return ProviderTestResult.builder()
                        .success(true)
                        .message("ASR 服务网络端口可达: " + host + "；尚未验证 API Key、模型权限及语音识别能力")
                        .model(asr.getModel())
                        .build();
            } catch (Exception e) {
                return ProviderTestResult.builder()
                        .success(false)
                        .message("ASR 连接失败: " + e.getMessage())
                        .model(asr.getModel())
                        .build();
            }
        } finally {
            rwLock.readLock().unlock();
        }
    }

    /**
     * 新增 Provider。
     * <p>API Key 经 {@link AesGcmCryptoService} 加密后入库（密文自带 IV，无需单独存储）；
     * 落库后立即 {@link AiProviderRegistry#reload()} 让注册表重建客户端。
     *
     * @param request 新增请求
     */
    @Transactional
    public void createProvider(CreateProviderRequest request) {
        rwLock.writeLock().lock();
        try {
            String providerId = trimOrNull(request.id());
            if (providerRepository.existsById(providerId)) {
                throw new BusinessException(ErrorCode.PROVIDER_ALREADY_EXISTS, "Provider '" + request.id() + "' 已存在");
            }
            String baseUrl = requireNonBlank(request.baseUrl(), "baseUrl");
            String model = requireNonBlank(request.model(), "model");
            String apiKey = requireNonBlank(request.apiKey(), "apiKey");
            String embeddingModel = trimOrNull(request.embeddingModel());
            Integer embeddingDimensions = resolveEmbeddingDimensions(request.embeddingDimensions());
            boolean supportsEmbedding = request.supportsEmbedding() != null
                    ? request.supportsEmbedding()
                    : embeddingModel != null;
            validateEmbeddingConfig(supportsEmbedding, embeddingModel, embeddingDimensions);

            String ciphertext = cryptoService.encrypt(apiKey);
            providerRepository.save(AiProvider.builder()
                    .id(providerId)
                    .baseUrl(baseUrl)
                    .apiKeyCiphertext(ciphertext)
                    .model(model)
                    .embeddingModel(embeddingModel)
                    .embeddingDimensions(embeddingDimensions)
                    .supportsEmbedding(supportsEmbedding)
                    .temperature(request.temperature())
                    .enabled(true)
                    .builtin(false)
                    .build());
            registry.reload();
            log.info("已创建供应商：id={}, baseUrl={}, model={}", providerId, baseUrl, model);
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    /**
     * 更新 Provider 配置。
     * <p>只有显式传入的字段才会被覆盖：传 {@code null} 表示保持原值，
     * 传空字符串视为非法参数并直接报错，避免把已有配置误清空。
     *
     * @param id      Provider ID
     * @param request 更新请求
     */
    @Transactional
    public void updateProvider(String id, UpdateProviderRequest request) {
        rwLock.writeLock().lock();
        try {
            AiProvider provider = getProviderEntityOrThrow(id);

            String trimmedBaseUrl = trimOrNull(request.baseUrl());
            if (request.baseUrl() != null && trimmedBaseUrl == null) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "baseUrl 不能为空字符串");
            }
            String trimmedModel = trimOrNull(request.model());
            if (request.model() != null && trimmedModel == null) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "model 不能为空字符串");
            }
            String trimmedApiKey = trimOrNull(request.apiKey());
            if (request.apiKey() != null && trimmedApiKey == null) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "apiKey 不能为空字符串");
            }

            if (trimmedBaseUrl != null) provider.setBaseUrl(trimmedBaseUrl);
            if (trimmedModel != null) provider.setModel(trimmedModel);
            if (request.embeddingModel() != null) {
                provider.setEmbeddingModel(trimOrNull(request.embeddingModel()));
            }
            if (request.embeddingDimensions() != null) {
                provider.setEmbeddingDimensions(resolveEmbeddingDimensions(request.embeddingDimensions()));
            }
            if (request.supportsEmbedding() != null) {
                provider.setSupportsEmbedding(request.supportsEmbedding());
            }
            validateEmbeddingConfig(
                    provider.isSupportsEmbedding(),
                    provider.getEmbeddingModel(),
                    resolveEmbeddingDimensions(provider.getEmbeddingDimensions()));
            if (request.temperature() != null) {
                provider.setTemperature(request.temperature());
            }
            if (trimmedApiKey != null) {
                provider.setApiKeyCiphertext(cryptoService.encrypt(trimmedApiKey));
            }

            providerRepository.save(provider);
            registry.reload();
            log.info("更新供应商: id={}", id);
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    /**
     * 删除 Provider。
     * <p>默认对话或默认向量 Provider 不允许删除，需先切换默认项。
     *
     * @param id Provider ID
     */
    @Transactional
    public void deleteProvider(String id) {
        rwLock.writeLock().lock();
        try {
            AiGlobalSetting setting = getGlobalSettingOrThrow();
            if (id.equals(setting.getDefaultChatProviderId()) || id.equals(setting.getDefaultEmbeddingProviderId())) {
                throw new BusinessException(ErrorCode.PROVIDER_DEFAULT_CANNOT_DELETE,
                        "默认 Provider '" + id + "' 不可删除，请先切换默认 Provider");
            }
            getProviderEntityOrThrow(id);

            providerRepository.deleteById(id);
            registry.reload();
            log.info("Deleted provider: id={}", id);
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    /**
     * 切换默认对话 Provider。
     *
     * @param request 默认 Provider 请求
     */
    @Transactional
    public void updateDefaultProvider(DefaultProviderDTO request) {
        rwLock.writeLock().lock();
        try {
            String providerId = trimOrNull(request.defaultProvider());
            if (providerId == null) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "defaultProvider 不能为空");
            }
            getProviderEntityOrThrow(providerId);
            AiGlobalSetting setting = getGlobalSettingOrThrow();
            setting.setDefaultChatProviderId(providerId);
            globalSettingRepository.save(setting);
            registry.reload();
            log.info("Updated default provider: {}", providerId);
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    /**
     * 切换默认向量（Embedding）Provider。
     * <p>目标 Provider 必须声明支持 Embedding 且配置了向量模型，否则拒绝切换。
     *
     * @param request 默认向量 Provider 请求
     */
    @Transactional
    public void updateDefaultEmbeddingProvider(DefaultProviderDTO request) {
        rwLock.writeLock().lock();
        try {
            String providerId = trimOrNull(request.defaultEmbeddingProvider());
            if (providerId == null) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "defaultEmbeddingProvider 不能为空");
            }
            AiProvider provider = getProviderEntityOrThrow(providerId);
            String embeddingModel = trimOrNull(provider.getEmbeddingModel());
            if (!provider.isSupportsEmbedding() || embeddingModel == null) {
                throw new BusinessException(ErrorCode.BAD_REQUEST,
                        "Provider '" + providerId + "' 不支持 Embedding，不能设为默认向量服务");
            }
            validateEmbeddingConfig(
                    true,
                    embeddingModel,
                    resolveEmbeddingDimensions(provider.getEmbeddingDimensions()));
            AiGlobalSetting setting = getGlobalSettingOrThrow();
            setting.setDefaultEmbeddingProviderId(providerId);
            globalSettingRepository.save(setting);
            registry.reload();
            log.info("Updated default embedding provider: {}", providerId);
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    /**
     * 更新语音识别（ASR）配置。
     * <p>改动先落到运行时属性，再落盘到 YAML，最后 reload ASR 服务；
     * API Key 会同时同步给 TTS（百炼 ASR/TTS 共用同一把 Key）。
     *
     * @param request ASR 配置更新请求
     */
    public void updateAsrConfig(AsrConfigRequest request) {
        rwLock.writeLock().lock();
        try {
            VoiceInterviewProperties.AsrConfig asr = voiceProperties.getQwen().getAsr();
            VoiceInterviewProperties.QwenTtsConfig tts = voiceProperties.getQwen().getTts();
            if (request.url() != null) asr.setUrl(request.url());
            if (request.model() != null) asr.setModel(request.model());
            if (request.language() != null) asr.setLanguage(request.language());
            if (request.format() != null) asr.setFormat(request.format());
            if (request.sampleRate() != null) asr.setSampleRate(request.sampleRate());
            if (request.enableTurnDetection() != null) asr.setEnableTurnDetection(request.enableTurnDetection());
            if (request.turnDetectionType() != null) asr.setTurnDetectionType(request.turnDetectionType());
            if (request.turnDetectionThreshold() != null)
                asr.setTurnDetectionThreshold(request.turnDetectionThreshold());
            if (request.turnDetectionSilenceDurationMs() != null)
                asr.setTurnDetectionSilenceDurationMs(request.turnDetectionSilenceDurationMs());
            if (request.apiKey() != null) {
                asr.setApiKey(request.apiKey());
                tts.setApiKey(request.apiKey());
            }

            asrService.reload(voiceProperties);
            if (request.apiKey() != null) {
                ttsService.reload(voiceProperties);
            }
            log.info("Updated ASR config");
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    /**
     * 更新语音合成（TTS）配置。
     * <p>与 {@link #updateAsrConfig} 对称：改动落属性后落盘 YAML 并 reload TTS 服务，
     * API Key 同时同步给 ASR。
     *
     * @param request TTS 配置更新请求
     */
    public void updateTtsConfig(TtsConfigRequest request) {
        rwLock.writeLock().lock();
        try {
            VoiceInterviewProperties.AsrConfig asr = voiceProperties.getQwen().getAsr();
            VoiceInterviewProperties.QwenTtsConfig tts = voiceProperties.getQwen().getTts();
            if (request.model() != null) tts.setModel(request.model());
            if (request.voice() != null) tts.setVoice(request.voice());
            if (request.format() != null) tts.setFormat(request.format());
            if (request.sampleRate() != null) tts.setSampleRate(request.sampleRate());
            if (request.mode() != null) tts.setMode(request.mode());
            if (request.languageType() != null) tts.setLanguageType(request.languageType());
            if (request.speechRate() != null) tts.setSpeechRate(request.speechRate());
            if (request.volume() != null) tts.setVolume(request.volume());
            if (request.apiKey() != null) {
                tts.setApiKey(request.apiKey());
                asr.setApiKey(request.apiKey());
            }

            ttsService.reload(voiceProperties);
            if (request.apiKey() != null) {
                asrService.reload(voiceProperties);
            }
            log.info("Updated TTS config");
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    /**
     * 手动触发供应商注册表重载，使缓存的客户端按当前配置重建。
     */
    public void reloadProviders() {
        registry.reload();
        log.info("Manual provider reload triggered");
    }

    /**
     * 按 ID 取 Provider 实体，不存在时抛业务异常。
     *
     * @param id Provider ID
     * @return Provider 实体
     */
    AiProvider getProviderEntityOrThrow(String id) {
        return providerRepository.findById(id)
                .orElseThrow(() -> new BusinessException(ErrorCode.PROVIDER_NOT_FOUND,
                        "Provider '" + id + "' 不存在"));
    }

    /**
     * 读取全局设置单行记录，未初始化时抛业务异常。
     *
     * @return 全局设置
     */
    private AiGlobalSetting getGlobalSettingOrThrow() {
        return globalSettingRepository.findById(AiGlobalSetting.SINGLETON_ID)
                .orElseThrow(() -> new BusinessException(ErrorCode.PROVIDER_CONFIG_READ_FAILED,
                        "默认 Provider 配置未初始化"));
    }

    /**
     * 从数据库读取 Provider 并解密 API Key，组装成运行时配置。
     *
     * @param id Provider ID
     * @return 运行时配置（含明文 API Key）
     */
    private ProviderRuntimeConfig getProviderRuntimeConfigOrThrow(String id) {
        AiProvider provider = getProviderEntityOrThrow(id);
        return new ProviderRuntimeConfig(
                provider.getBaseUrl(),
                decryptApiKey(provider),
                provider.getModel(),
                provider.getEmbeddingModel(),
                resolveEmbeddingDimensions(provider.getEmbeddingDimensions()),
                provider.isSupportsEmbedding(),
                provider.getTemperature()
        );
    }

    /**
     * 解密 Provider 的 API Key。
     * <p>密文格式为 {@code Base64(IV + 密文 + AuthTag)}，IV 已包含在密文串内；
     * 密文为空时返回空串，表示该 Provider 尚未配置密钥。
     *
     * @param provider AI 提供商实体
     * @return 解密后的 API Key
     */
    private String decryptApiKey(AiProvider provider) {
        String ciphertext = provider.getApiKeyCiphertext();
        if (ciphertext == null || ciphertext.isBlank()) {
            return "";
        }
        return cryptoService.decrypt(ciphertext);
    }

    /**
     * API Key 脱敏：保留前 3 位与后 3 位，中间用 {@code ***} 代替。
     * <p>长度不足 7 位时整体返回 {@code ***}，避免泄露短密钥的全部内容。
     *
     * @param apiKey 明文 API Key
     * @return 脱敏后的字符串
     */
    String maskApiKey(String apiKey) {
        if (apiKey == null || apiKey.length() <= 6) {
            return "***";
        }
        return apiKey.substring(0, 3) + "***" + apiKey.substring(apiKey.length() - 3);
    }

    /**
     * 压缩响应体用于日志与前端展示：合并空白并截断到 200 字符。
     *
     * @param text 原始响应体
     * @return 摘要文本
     */
    private String abbreviate(String text) {
        if (text == null || text.isBlank()) {
            return "[no body]";
        }
        String normalized = text.replaceAll("\\s+", " ").trim();
        if (normalized.length() <= 200) {
            return normalized;
        }
        return normalized.substring(0, 200) + "...";
    }

    /**
     * 构造连通性测试的候选地址：统一补齐 {@code /v1} 后追加 {@code /chat/completions}。
     *
     * @param baseUrl Provider 根地址
     * @return 候选地址列表（用 LinkedHashSet 去重并保持顺序）
     */
    private List<String> buildConnectivityTestUrls(String baseUrl) {
        String normalizedBaseUrl = OpenAiClientFactory.normalizeBaseUrl(baseUrl);
        LinkedHashSet<String> candidateUrls = new LinkedHashSet<>();
        candidateUrls.add(normalizedBaseUrl + "/chat/completions");
        return List.copyOf(candidateUrls);
    }

    /**
     * 构造连通性测试的请求体：最小代价的一次对话（{@code max_tokens=1}）。
     *
     * @param model 模型名
     * @return OpenAI 兼容格式的请求体
     */
    private Map<String, Object> buildConnectivityTestRequestBody(String model) {
        Map<String, Object> requestBody = new LinkedHashMap<>();
        requestBody.put("model", model);
        requestBody.put("messages", List.of(Map.of(
                "role", "user",
                "content", "Reply with OK only."
        )));
        requestBody.put("max_tokens", 1);
        return requestBody;
    }

    /**
     * 去除首尾空白；空白字符串视为 {@code null}（即“未提供该值”）。
     *
     * @param value 原始值
     * @return 规范化后的值
     */
    private String trimOrNull(String value) {
        if (value == null) {
            return null;
        }
        String normalized = value.trim();
        return normalized.isEmpty() ? null : normalized;
    }

    /**
     * 取必填字段，缺失或为空白时抛业务异常。
     *
     * @param value     原始值
     * @param fieldName 字段名，用于异常信息
     * @return 规范化后的值
     */
    private String requireNonBlank(String value, String fieldName) {
        String normalized = trimOrNull(value);
        if (normalized == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, fieldName + " 不能为空");
        }
        return normalized;
    }

    /**
     * 校验向量相关配置的一致性。
     * <p>声明支持 Embedding 时，必须同时给出向量模型名与正整数向量维度。
     *
     * @param supportsEmbedding   是否支持向量
     * @param embeddingModel      向量模型名
     * @param embeddingDimensions 向量维度
     */
    private void validateEmbeddingConfig(
            boolean supportsEmbedding,
            String embeddingModel,
            Integer embeddingDimensions) {
        String normalizedModel = trimOrNull(embeddingModel);
        if (!supportsEmbedding) {
            return;
        }
        if (normalizedModel == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "支持 Embedding 的 Provider 必须填写 embeddingModel");
        }
        // 模型名和自定义别名不能证明能力；实际支持情况由 Embedding 接口确认。
        if (embeddingDimensions == null || embeddingDimensions <= 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "向量维度必须为正整数");
        }
    }

    /**
     * 解析向量维度：优先取 Provider 自身配置，未配置时回落到全局向量维度。
     *
     * @param configuredDimensions Provider 维度配置，可为空
     * @return 生效的向量维度
     */
    private Integer resolveEmbeddingDimensions(Integer configuredDimensions) {
        if (configuredDimensions != null && configuredDimensions > 0) {
            return configuredDimensions;
        }
        return properties.getEmbeddingDimensions();
    }

    // ===== Provider test logic (called under read lock) =====

    /**
     * 执行 Provider 连通性测试的实际逻辑（调用方已持有读锁）。
     * <p>使用 5 秒连接超时、10 秒读取超时；地址过滤只允许外部地址、回环地址与
     * {@code 198.18.0.0/15}（基准测试网段），避免测试请求打到内网非法地址。
     * <p>HTTP 错误与网络异常都会被收敛为失败结果，不会向上抛。
     *
     * @param config 运行时配置
     * @param id     Provider ID，仅用于日志
     * @return 测试结果
     */
    private ProviderTestResult doTestProvider(ProviderRuntimeConfig config, String id) {
        try {
            HttpClientSettings settings = HttpClientSettings.defaults()
                    .withConnectTimeout(Duration.ofSeconds(5))
                    .withReadTimeout(Duration.ofSeconds(10))
                    .withInetAddressFilter(
                            InetAddressFilter.externalAddresses()
                                    .or(InetAddressFilter.adapt(InetAddress::isLoopbackAddress))
                                    .or("198.18.0.0/15"));

            RestClient restClient = RestClient.builder()
                    .defaultHeader("Authorization", "Bearer " + config.apiKey())
                    .requestFactory(ClientHttpRequestFactoryBuilder.jdk().build(settings))
                    .build();

            Map<String, Object> requestBody = buildConnectivityTestRequestBody(config.model());

            List<String> candidateUrls = buildConnectivityTestUrls(config.baseUrl());
            String lastFailureMessage = "Unknown error";

            for (String targetUrl : candidateUrls) {
                try {
                    restClient.post()
                            .uri(URI.create(targetUrl))
                            .body(requestBody)
                            .retrieve()
                            .toEntity(String.class);
                    log.info("Provider connectivity test succeeded: providerId={}, baseUrl={}, targetUrl={}, model={}",
                            id, config.baseUrl(), targetUrl, config.model());
                    return ProviderTestResult.builder()
                            .success(true)
                            .message("连接成功")
                            .model(config.model())
                            .build();
                } catch (RestClientResponseException e) {
                    String responseBody = abbreviate(e.getResponseBodyAsString());
                    lastFailureMessage = String.format(
                            "HTTP %s on %s, body=%s",
                            e.getStatusCode().value(),
                            targetUrl,
                            responseBody
                    );
                    log.warn(
                            "Provider connectivity test failed with response: providerId={}, baseUrl={}, targetUrl={}, model={}, status={}, body={}",
                            id,
                            config.baseUrl(),
                            targetUrl,
                            config.model(),
                            e.getStatusCode().value(),
                            responseBody,
                            e
                    );
                } catch (Exception e) {
                    lastFailureMessage = String.format(
                            "%s on %s: %s",
                            e.getClass().getSimpleName(),
                            targetUrl,
                            e.getMessage()
                    );
                    log.warn(
                            "Provider connectivity test failed: providerId={}, baseUrl={}, targetUrl={}, model={}, error={}",
                            id,
                            config.baseUrl(),
                            targetUrl,
                            config.model(),
                            e.getMessage(),
                            e
                    );
                }
            }
            return ProviderTestResult.builder()
                    .success(false)
                    .message("连接失败: " + lastFailureMessage)
                    .model(config.model())
                    .build();
        } catch (Exception e) {
            log.warn("Provider connectivity test setup failed: providerId={}, baseUrl={}, model={}, error={}",
                    id, config.baseUrl(), config.model(), e.getMessage(), e);
            return ProviderTestResult.builder()
                    .success(false)
                    .message("连接失败: " + e.getMessage())
                    .model(config.model())
                    .build();
        }
    }

    // ===== YAML text editing (preserves comments & formatting) =====

    // ===== .env file operations =====

    // ===== YamlTextEditor: text-based YAML editing that preserves comments & formatting =====

    /**
     * Provider 运行时配置：把数据库实体与配置属性统一成同一结构，
     * 供连通性测试等需要「地址 + 明文密钥 + 模型」的场景使用。
     *
     * @param baseUrl             根地址
     * @param apiKey              明文 API Key
     * @param model               对话模型
     * @param embeddingModel      向量模型
     * @param embeddingDimensions 向量维度
     * @param supportsEmbedding   是否支持向量
     * @param temperature         采样温度
     */
    private record ProviderRuntimeConfig(
            String baseUrl,
            String apiKey,
            String model,
            String embeddingModel,
            Integer embeddingDimensions,
            boolean supportsEmbedding,
            Double temperature
    ) {
    }
}
