package com.manbo.modules.aiprovider.service;

import com.manbo.infrastructure.ai.model.AiModelType;
import com.manbo.infrastructure.ai.model.AiScope;
import com.manbo.infrastructure.ai.port.AiModelConfigStore;
import com.manbo.infrastructure.ai.port.AiModelSnapshot;
import com.manbo.infrastructure.ai.port.AiProviderSnapshot;
import com.manbo.infrastructure.ai.port.UserAiPreferenceSnapshot;
import com.manbo.modules.aiprovider.model.AiModel;
import com.manbo.modules.aiprovider.model.AiProviderConfig;
import com.manbo.modules.aiprovider.model.UserAiPreference;
import com.manbo.modules.aiprovider.repository.AiModelRepository;
import com.manbo.modules.aiprovider.repository.AiProviderConfigRepository;
import com.manbo.modules.aiprovider.repository.UserAiPreferenceRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/**
 * {@link AiModelConfigStore} 的 JPA 实现，负责将三表实体映射为只读快照。
 */
@Component
@RequiredArgsConstructor
public class JpaAiModelConfigStore implements AiModelConfigStore {

    private final AiProviderConfigRepository providerConfigRepository;
    private final AiModelRepository modelRepository;
    private final UserAiPreferenceRepository preferenceRepository;

    public static AiProviderSnapshot toProviderSnapshot(AiProviderConfig e) {
        if (e == null) {
            return null;
        }
        return AiProviderSnapshot.builder()
                .id(e.getId())
                .scope(e.getScope())
                .ownerUserId(e.getOwnerUserId())
                .ownerKey(e.getOwnerKey())
                .providerCode(e.getProviderCode())
                .displayName(e.getDisplayName())
                .vendorType(e.getVendorType())
                .baseUrl(e.getBaseUrl())
                .apiKeyEncrypted(e.getApiKeyEncrypted())
                .defaultProtocol(e.getDefaultProtocol())
                .supportedProtocols(e.getSupportedProtocols())
                .protocolConfigs(e.getProtocolConfigs())
                .extraHeaders(e.getExtraHeaders())
                .extraConfig(e.getExtraConfig())
                .timeoutMs(e.getTimeoutMs())
                .maxRetries(e.getMaxRetries())
                .enabled(e.isEnabled())
                .defaultProvider(e.isDefaultProvider())
                .priority(e.getPriority())
                .version(e.getVersion())
                .build();
    }

    public static AiModelSnapshot toModelSnapshot(AiModel e) {
        if (e == null) {
            return null;
        }
        return AiModelSnapshot.builder()
                .id(e.getId())
                .providerId(e.getProviderId())
                .scope(e.getScope())
                .ownerUserId(e.getOwnerUserId())
                .ownerKey(e.getOwnerKey())
                .modelName(e.getModelName())
                .displayName(e.getDisplayName())
                .modelType(e.getModelType())
                .apiProtocol(e.getApiProtocol())
                .contextWindow(e.getContextWindow())
                .maxOutputTokens(e.getMaxOutputTokens())
                .capabilities(e.getCapabilities())
                .defaultParams(e.getDefaultParams())
                .enabled(e.isEnabled())
                .defaultModel(e.isDefaultModel())
                .priority(e.getPriority())
                .version(e.getVersion())
                .build();
    }

    public static UserAiPreferenceSnapshot toPreferenceSnapshot(UserAiPreference e) {
        if (e == null) {
            return null;
        }
        return UserAiPreferenceSnapshot.builder()
                .id(e.getId())
                .userId(e.getUserId())
                .modelType(e.getModelType())
                .scene(e.getScene())
                .providerId(e.getProviderId())
                .modelId(e.getModelId())
                .build();
    }

    @Override
    public Optional<AiModelSnapshot> findModelById(Long modelId) {
        return modelRepository.findById(modelId).map(JpaAiModelConfigStore::toModelSnapshot);
    }

    @Override
    public Optional<AiProviderSnapshot> findProviderById(Long providerId) {
        return providerConfigRepository.findById(providerId).map(JpaAiModelConfigStore::toProviderSnapshot);
    }

    @Override
    public Optional<AiProviderSnapshot> findProviderByScopeAndOwnerKeyAndCode(
            AiScope scope, Long ownerKey, String providerCode) {
        return providerConfigRepository
                .findByScopeAndOwnerKeyAndProviderCode(scope, ownerKey, providerCode)
                .map(JpaAiModelConfigStore::toProviderSnapshot);
    }

    @Override
    public List<AiModelSnapshot> findEnabledModelsByProviderId(Long providerId) {
        return modelRepository.findByProviderIdAndEnabledTrueOrderByPriorityAscIdAsc(providerId)
                .stream()
                .map(JpaAiModelConfigStore::toModelSnapshot)
                .toList();
    }

    @Override
    public Optional<UserAiPreferenceSnapshot> findUserPreference(
            Long userId, AiModelType modelType, String scene) {
        return preferenceRepository.findByUserIdAndModelTypeAndScene(userId, modelType, scene)
                .map(JpaAiModelConfigStore::toPreferenceSnapshot);
    }

    @Override
    public Optional<AiModelSnapshot> findActiveSystemDefaultModel(AiModelType modelType) {
        return modelRepository.findActiveSystemDefaultModel(modelType)
                .map(JpaAiModelConfigStore::toModelSnapshot);
    }
}
