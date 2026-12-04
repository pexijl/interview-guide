package com.manbo.modules.aiprovider.service;

import com.manbo.infrastructure.config.AiProviderProperties;
import com.manbo.infrastructure.config.AiProviderProperties.Provider;
import com.manbo.infrastructure.crypto.AesGcmCryptoService;
import com.manbo.modules.aiprovider.model.AiGlobalSetting;
import com.manbo.modules.aiprovider.model.AiProvider;
import com.manbo.modules.aiprovider.repository.AiGlobalSettingRepository;
import com.manbo.modules.aiprovider.repository.AiProviderRepository;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.ObjectUtils;
import org.springframework.util.StringUtils;

import java.util.Map;

/**
 * AI Provider 启动引导服务，负责在应用启动时将 yml 静态配置幂等地播种到数据库。
 *
 * <p>仅在目标表为空或缺少单例配置时写入初始数据，不会覆盖运行期通过管理端修改过的记录：
 * <ul>
 *   <li>当 {@code ai_provider_config} 为空时，导入 {@code app.ai.providers} 并加密存储 API Key；</li>
 *   <li>当 {@code ai_global_setting} 缺少单例记录时，按配置与回退规则初始化默认对话和向量 Provider。</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiProviderBootstrapService {

    private final AiProviderProperties properties;
    private final AiProviderRepository providerRepository;
    private final AiGlobalSettingRepository globalSettingRepository;
    private final AesGcmCryptoService cryptoService;

    /**
     * 应用启动时执行幂等初始化：先按需播种 Provider 配置，再确保全局默认配置记录存在。
     */
    @PostConstruct
    @Transactional
    public void seedProvidersIfNecessary() {
        if (providerRepository.count() == 0) {
            seedProviders();
        }
        ensureGlobalSetting();
    }

    /**
     * 从 {@code app.ai.providers} 读取种子配置，过滤无效项并加密 API Key 后批量写入数据库。
     *
     * <p>由此处创建的记录默认启用且标记为内置（{@code builtin = true}）。
     */
    private void seedProviders() {
        Map<String, Provider> providers = properties.getProviders();
        if (providers == null || providers.isEmpty()) {
            log.warn("AI 提供商种子配置为空，跳过初始化。配置项：app.ai.providers");
            return;
        }

        providers.forEach((id, config) -> {
            if (!StringUtils.hasText(id) || ObjectUtils.isEmpty(config)) {
                log.warn("跳过无效的 AI 供应商配置：id={}, config={}", id, config);
                return;
            }

            String apiKey = config.getApiKey();
            String ciphertext = StringUtils.hasText(apiKey) ? cryptoService.encrypt(apiKey) : null;

            AiProvider entity = AiProvider.builder()
                    .id(id)
                    .baseUrl(config.getBaseUrl())
                    .apiKeyCiphertext(ciphertext)
                    .model(config.getModel())
                    .embeddingModel(config.getEmbeddingModel())
                    .embeddingDimensions(resolveEmbeddingDimensions(config.getEmbeddingDimensions()))
                    .supportsEmbedding(config.supportsEmbedding())
                    .temperature(config.getTemperature())
                    .enabled(true)
                    .builtin(true)
                    .build();

            providerRepository.save(entity);
        });
        log.info("已从应用程序配置中初始化了 {} 个 AI 供应商", providerRepository.count());
    }

    private void ensureGlobalSetting() {
        if (globalSettingRepository.existsById(AiGlobalSetting.SINGLETON_ID)) {
            return;
        }
        globalSettingRepository.save(AiGlobalSetting.builder()
                .id(AiGlobalSetting.SINGLETON_ID)
                .defaultChatProviderId(properties.getDefaultProvider())
                .defaultEmbeddingProviderId(properties.getDefaultEmbeddingProvider())
                .build());
        log.info("初始化 AI 全局设置: chatProvider={}, embeddingProvider={}",
                properties.getDefaultProvider(), properties.getDefaultEmbeddingProvider());
    }

    /**
     * 解析向量维度：Provider 单独配置了正整数时优先采用，否则回落到全局 {@code app.ai.embedding-dimensions}。
     */
    private Integer resolveEmbeddingDimensions(Integer configuredDimensions) {
        if (configuredDimensions != null && configuredDimensions > 0) {
            return configuredDimensions;
        }
        return properties.getEmbeddingDimensions();
    }
}
