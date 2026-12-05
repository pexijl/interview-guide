package com.manbo.infrastructure.ai.port;

import com.manbo.infrastructure.ai.model.AiModelType;
import com.manbo.infrastructure.ai.model.AiScope;

import java.util.List;
import java.util.Optional;

/**
 * AI 三表只读配置端口，供 {@code AiConfigResolver} 解析运行时快照。
 */
public interface AiModelConfigStore {

    Optional<AiModelSnapshot> findModelById(Long modelId);

    Optional<AiProviderSnapshot> findProviderById(Long providerId);

    Optional<AiProviderSnapshot> findProviderByScopeAndOwnerKeyAndCode(
            AiScope scope, Long ownerKey, String providerCode);

    List<AiModelSnapshot> findEnabledModelsByProviderId(Long providerId);

    Optional<UserAiPreferenceSnapshot> findUserPreference(
            Long userId, AiModelType modelType, String scene);

    Optional<AiModelSnapshot> findActiveSystemDefaultModel(AiModelType modelType);
}
