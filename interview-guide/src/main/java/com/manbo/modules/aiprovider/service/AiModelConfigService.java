package com.manbo.modules.aiprovider.service;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.infrastructure.ai.model.AiModelType;
import com.manbo.infrastructure.ai.model.AiScope;
import com.manbo.modules.aiprovider.dto.*;
import com.manbo.modules.aiprovider.model.AiModel;
import com.manbo.modules.aiprovider.model.AiProviderConfig;
import com.manbo.modules.aiprovider.model.UserAiPreference;
import com.manbo.modules.aiprovider.repository.AiModelRepository;
import com.manbo.modules.aiprovider.repository.AiProviderConfigRepository;
import com.manbo.modules.aiprovider.repository.UserAiPreferenceRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.OffsetDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * AI 模型目录服务（对应 {@code ai_models}）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiModelConfigService {

    private final AiModelRepository modelRepository;
    private final AiProviderConfigRepository providerConfigRepository;
    private final UserAiPreferenceRepository preferenceRepository;
    private final AiConfigValidator validator;
    private final CurrentUserContext currentUserContext;

    // ==================== 查询 ====================

    @Transactional(readOnly = true)
    public List<AiModelDTO> listModelsByProvider(Long providerId) {
        AiProviderConfig provider = getProviderOrThrow(providerId);
        validator.validateReadable(provider.getScope(), provider.getOwnerUserId(),
                currentUserContext.currentUserId(), currentUserContext.isAdmin());
        return modelRepository.findByProviderIdOrderByPriorityAscIdAsc(providerId).stream()
                .map(model -> toDTO(model, provider))
                .toList();
    }

    @Transactional(readOnly = true)
    public AiModelDTO getModel(Long id) {
        AiModel model = getModelOrThrow(id);
        AiProviderConfig provider = getProviderOrThrow(model.getProviderId());
        validator.validateReadable(model.getScope(), model.getOwnerUserId(),
                currentUserContext.currentUserId(), currentUserContext.isAdmin());
        return toDTO(model, provider);
    }

    /**
     * 查询当前用户可见且已启用的供应商-模型树（用于前端模型切换器 {@code GET /api/ai/models/available}）。
     * 按四级解析逻辑标注当前场景的激活模型 {@code active = true}。
     *
     * <p>管理员可见 SYSTEM + 本人 USER；普通用户仅可见本人 USER 模型（EMBEDDING 一律由平台托管）。</p>
     */
    @Transactional(readOnly = true)
    public List<AvailableProviderModelsDTO> listAvailableModels(AiModelType modelType, String scene) {
        AiModelType targetType = modelType != null ? modelType : AiModelType.CHAT;
        String targetScene = StringUtils.hasText(scene) ? scene.trim() : UserAiPreference.DEFAULT_SCENE;
        Long userId = currentUserContext.currentUserId();
        boolean isAdmin = currentUserContext.isAdmin();

        if (!isAdmin && targetType == AiModelType.EMBEDDING) {
            return List.of();
        }

        List<AiModel> availableModels = isAdmin
                ? modelRepository.findAvailableModelsForUser(userId, targetType)
                : modelRepository.findAvailableUserModels(userId, targetType);
        if (availableModels.isEmpty()) {
            return List.of();
        }

        List<AiProviderConfig> visibleProviders = isAdmin
                ? providerConfigRepository.findEnabledVisibleForUser(userId)
                : providerConfigRepository.findByScopeAndOwnerKeyAndEnabledTrueOrderByPriorityAscIdAsc(AiScope.USER, userId);
        Map<Long, AiProviderConfig> providerMap = visibleProviders.stream()
                .collect(Collectors.toMap(AiProviderConfig::getId, Function.identity(), (a, b) -> a, LinkedHashMap::new));

        Set<Long> availableModelIds = availableModels.stream()
                .map(AiModel::getId)
                .collect(Collectors.toSet());

        Long activeModelId = resolveActiveModelId(userId, isAdmin, targetType, targetScene, availableModelIds);

        Map<Long, List<AiModel>> grouped = availableModels.stream()
                .filter(m -> providerMap.containsKey(m.getProviderId()))
                .collect(Collectors.groupingBy(AiModel::getProviderId, LinkedHashMap::new, Collectors.toList()));

        List<AvailableProviderModelsDTO> result = new ArrayList<>(grouped.size());
        for (Map.Entry<Long, List<AiModel>> entry : grouped.entrySet()) {
            AiProviderConfig provider = providerMap.get(entry.getKey());
            List<AvailableProviderModelsDTO.AvailableModelItem> items = entry.getValue().stream()
                    .map(m -> AvailableProviderModelsDTO.AvailableModelItem.builder()
                            .modelId(m.getId())
                            .modelName(m.getModelName())
                            .displayName(m.getDisplayName())
                            .modelType(m.getModelType())
                            .effectiveProtocol(resolveEffectiveProtocol(provider, m))
                            .scope(m.getScope())
                            .contextWindow(m.getContextWindow())
                            .maxOutputTokens(m.getMaxOutputTokens())
                            .capabilities(m.getCapabilities() != null ? new LinkedHashMap<>(m.getCapabilities()) : Map.of())
                            .defaultModel(m.isDefaultModel())
                            .active(Objects.equals(m.getId(), activeModelId))
                            .build())
                    .toList();

            result.add(AvailableProviderModelsDTO.builder()
                    .providerId(provider.getId())
                    .providerCode(provider.getProviderCode())
                    .displayName(provider.getDisplayName())
                    .vendorType(provider.getVendorType())
                    .scope(provider.getScope())
                    .models(items)
                    .build());
        }
        return result;
    }

    // ==================== 写入 ====================

    @Transactional
    public AiModelDTO createModel(CreateAiModelRequest request) {
        AiProviderConfig provider = getProviderOrThrow(request.providerId());
        validator.validateWritable(provider.getScope(), provider.getOwnerUserId(),
                currentUserContext.currentUserId(), currentUserContext.isAdmin());

        String modelName = trimOrNull(request.modelName());
        String apiProtocol = trimOrNull(request.apiProtocol());
        if (modelName != null && modelRepository.existsDuplicateModel(provider.getId(), modelName, apiProtocol, null)) {
            throw new BusinessException(ErrorCode.AI_MODEL_ALREADY_EXISTS,
                    "同一供应商与协议下模型 '" + modelName + "' 已存在");
        }

        boolean enabled = request.enabled() == null || request.enabled();
        boolean isDefault = Boolean.TRUE.equals(request.defaultModel());

        AiModel entity = AiModel.builder()
                .providerId(provider.getId())
                .scope(provider.getScope())
                .ownerUserId(provider.getOwnerUserId())
                .modelName(modelName)
                .displayName(trimOrNull(request.displayName()))
                .modelType(request.modelType())
                .apiProtocol(apiProtocol)
                .contextWindow(request.contextWindow())
                .maxOutputTokens(request.maxOutputTokens())
                .capabilities(request.capabilities() != null ? new LinkedHashMap<>(request.capabilities()) : new LinkedHashMap<>())
                .defaultParams(request.defaultParams() != null ? new LinkedHashMap<>(request.defaultParams()) : new LinkedHashMap<>())
                .enabled(enabled)
                .defaultModel(isDefault)
                .priority(request.priority() != null ? request.priority() : 100)
                .build();

        validator.validateModelConfig(provider, entity);

        if (isDefault) {
            Long ownerKey = provider.getScope() == AiScope.SYSTEM
                    ? CurrentUserContext.SYSTEM_OWNER_KEY
                    : provider.getOwnerUserId();
            modelRepository.clearDefaultByScopeAndOwnerKeyAndModelType(
                    provider.getScope(), ownerKey, entity.getModelType(), OffsetDateTime.now());
        }

        AiModel saved = modelRepository.save(entity);
        log.info("创建 AI 模型成功: id={}, providerId={}, modelName={}, type={}",
                saved.getId(), saved.getProviderId(), saved.getModelName(), saved.getModelType());
        return toDTO(saved, provider);
    }

    @Transactional
    public BatchCreateModelsResultDTO batchCreateModels(Long providerId, BatchCreateModelsRequest request) {
        AiProviderConfig provider = getProviderOrThrow(providerId);
        validator.validateWritable(provider.getScope(), provider.getOwnerUserId(),
                currentUserContext.currentUserId(), currentUserContext.isAdmin());

        List<AiModelDTO> created = new ArrayList<>();
        int skipped = 0;

        for (BatchCreateModelsRequest.Item item : request.models()) {
            String modelName = trimOrNull(item.modelName());
            if (modelName == null) {
                skipped++;
                continue;
            }
            String apiProtocol = trimOrNull(item.apiProtocol());
            if (modelRepository.existsDuplicateModel(provider.getId(), modelName, apiProtocol, null)) {
                skipped++;
                continue;
            }

            String displayName = trimOrNull(item.displayName());
            Map<String, Object> defaultParams = item.defaultParams() != null
                    ? new LinkedHashMap<>(item.defaultParams())
                    : new LinkedHashMap<>();
            if (item.modelType() == AiModelType.EMBEDDING && !defaultParams.containsKey("dimensions")) {
                defaultParams.put("dimensions", validator.expectedEmbeddingDimensions());
            }

            AiModel entity = AiModel.builder()
                    .providerId(provider.getId())
                    .scope(provider.getScope())
                    .ownerUserId(provider.getOwnerUserId())
                    .modelName(modelName)
                    .displayName(displayName != null ? displayName : modelName)
                    .modelType(item.modelType())
                    .apiProtocol(apiProtocol)
                    .contextWindow(item.contextWindow())
                    .maxOutputTokens(item.maxOutputTokens())
                    .capabilities(item.capabilities() != null ? new LinkedHashMap<>(item.capabilities()) : new LinkedHashMap<>())
                    .defaultParams(defaultParams)
                    .enabled(true)
                    .defaultModel(false)
                    .priority(100)
                    .build();

            validator.validateModelConfig(provider, entity);
            AiModel saved = modelRepository.save(entity);
            created.add(toDTO(saved, provider));
        }

        log.info("批量导入 AI 模型完成: providerId={}, created={}, skipped={}",
                providerId, created.size(), skipped);
        return BatchCreateModelsResultDTO.builder()
                .created(created)
                .createdCount(created.size())
                .skippedCount(skipped)
                .build();
    }

    @Transactional
    public AiModelDTO updateModel(Long id, UpdateAiModelRequest request) {
        AiModel entity = getModelOrThrow(id);
        AiProviderConfig provider = getProviderOrThrow(entity.getProviderId());
        validator.validateWritable(entity.getScope(), entity.getOwnerUserId(),
                currentUserContext.currentUserId(), currentUserContext.isAdmin());

        if (request.modelName() != null) {
            entity.setModelName(trimOrNull(request.modelName()));
        }
        if (request.displayName() != null) {
            entity.setDisplayName(trimOrNull(request.displayName()));
        }
        if (request.apiProtocol() != null) {
            entity.setApiProtocol(trimOrNull(request.apiProtocol()));
        }
        if (request.contextWindow() != null) {
            entity.setContextWindow(request.contextWindow());
        }
        if (request.maxOutputTokens() != null) {
            entity.setMaxOutputTokens(request.maxOutputTokens());
        }
        if (request.capabilities() != null) {
            entity.setCapabilities(new LinkedHashMap<>(request.capabilities()));
        }
        if (request.defaultParams() != null) {
            entity.setDefaultParams(new LinkedHashMap<>(request.defaultParams()));
        }
        if (request.priority() != null) {
            entity.setPriority(request.priority());
        }
        if (request.enabled() != null && entity.isEnabled() != request.enabled()) {
            if (!request.enabled()) {
                validator.validateModelDeletableOrDisableable(entity);
            }
            entity.setEnabled(request.enabled());
        }

        validator.validateModelConfig(provider, entity);
        if (modelRepository.existsDuplicateModel(entity.getProviderId(), entity.getModelName(), entity.getApiProtocol(), id)) {
            throw new BusinessException(ErrorCode.AI_MODEL_ALREADY_EXISTS,
                    "同一供应商与协议下模型 '" + entity.getModelName() + "' 已存在");
        }

        AiModel saved = modelRepository.save(entity);
        log.info("更新 AI 模型成功: id={}, modelName={}, version={}", saved.getId(), saved.getModelName(), saved.getVersion());
        return toDTO(saved, provider);
    }

    @Transactional
    public void setModelEnabled(Long id, boolean enabled) {
        AiModel entity = getModelOrThrow(id);
        validator.validateWritable(entity.getScope(), entity.getOwnerUserId(),
                currentUserContext.currentUserId(), currentUserContext.isAdmin());
        if (!enabled) {
            validator.validateModelDeletableOrDisableable(entity);
        }
        if (entity.isEnabled() == enabled) {
            return;
        }
        modelRepository.updateEnabledById(id, enabled, OffsetDateTime.now());
        log.info("变更 AI 模型启用状态: id={}, enabled={}", id, enabled);
    }

    /**
     * 管理员原子切换 SYSTEM 作用域下同 {@code model_type} 的全局兜底默认模型。
     */
    @Transactional
    public void setSystemDefaultModel(Long modelId) {
        if (!currentUserContext.isAdmin()) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "仅管理员可切换系统全局默认模型");
        }
        AiModel target = getModelOrThrow(modelId);
        if (target.getScope() != AiScope.SYSTEM) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "仅 SYSTEM 作用域模型可设为全局默认");
        }
        AiProviderConfig provider = getProviderOrThrow(target.getProviderId());
        if (!provider.isEnabled() || !target.isEnabled()) {
            throw new BusinessException(ErrorCode.AI_DEFAULT_CANNOT_DISABLE_OR_DELETE,
                    "禁用的供应商或模型不能设为系统全局默认");
        }
        if (target.isDefaultModel()) {
            return;
        }

        modelRepository.clearDefaultByScopeAndOwnerKeyAndModelType(
                AiScope.SYSTEM, CurrentUserContext.SYSTEM_OWNER_KEY, target.getModelType(), OffsetDateTime.now());

        AiModel refreshed = getModelOrThrow(modelId);
        refreshed.setDefaultModel(true);
        modelRepository.save(refreshed);
        log.info("切换系统全局默认模型成功: modelId={}, type={}, modelName={}",
                modelId, refreshed.getModelType(), refreshed.getModelName());
    }

    @Transactional
    public void deleteModel(Long id) {
        AiModel entity = getModelOrThrow(id);
        validator.validateWritable(entity.getScope(), entity.getOwnerUserId(),
                currentUserContext.currentUserId(), currentUserContext.isAdmin());
        validator.validateModelDeletableOrDisableable(entity);

        modelRepository.delete(entity);
        log.info("删除 AI 模型成功: id={}, modelName={}", id, entity.getModelName());
    }

    // ==================== 内部辅助 ====================

    private Long resolveActiveModelId(
            Long userId,
            boolean isAdmin,
            AiModelType modelType,
            String scene,
            Set<Long> availableModelIds) {
        if (modelType != AiModelType.EMBEDDING) {
            Optional<Long> scenePref = preferenceRepository.findByUserIdAndModelTypeAndScene(userId, modelType, scene)
                    .map(UserAiPreference::getModelId)
                    .filter(availableModelIds::contains);
            if (scenePref.isPresent()) {
                return scenePref.get();
            }
            if (!UserAiPreference.DEFAULT_SCENE.equals(scene)) {
                Optional<Long> defaultPref = preferenceRepository
                        .findByUserIdAndModelTypeAndScene(userId, modelType, UserAiPreference.DEFAULT_SCENE)
                        .map(UserAiPreference::getModelId)
                        .filter(availableModelIds::contains);
                if (defaultPref.isPresent()) {
                    return defaultPref.get();
                }
            }
        }
        if (!isAdmin) {
            return null;
        }
        return modelRepository.findActiveSystemDefaultModel(modelType)
                .map(AiModel::getId)
                .filter(availableModelIds::contains)
                .orElse(null);
    }

    private AiModel getModelOrThrow(Long id) {
        return modelRepository.findById(id)
                .orElseThrow(() -> new BusinessException(ErrorCode.AI_MODEL_NOT_FOUND, "AI 模型不存在: " + id));
    }

    private AiProviderConfig getProviderOrThrow(Long id) {
        return providerConfigRepository.findById(id)
                .orElseThrow(() -> new BusinessException(ErrorCode.PROVIDER_NOT_FOUND, "AI 供应商不存在: " + id));
    }

    private String resolveEffectiveProtocol(AiProviderConfig provider, AiModel model) {
        return StringUtils.hasText(model.getApiProtocol())
                ? model.getApiProtocol().trim()
                : provider.getDefaultProtocol();
    }

    private AiModelDTO toDTO(AiModel model, AiProviderConfig provider) {
        return AiModelDTO.builder()
                .id(model.getId())
                .providerId(model.getProviderId())
                .scope(model.getScope())
                .ownerUserId(model.getOwnerUserId())
                .modelName(model.getModelName())
                .displayName(model.getDisplayName())
                .modelType(model.getModelType())
                .apiProtocol(model.getApiProtocol())
                .effectiveProtocol(resolveEffectiveProtocol(provider, model))
                .contextWindow(model.getContextWindow())
                .maxOutputTokens(model.getMaxOutputTokens())
                .capabilities(model.getCapabilities() != null ? new LinkedHashMap<>(model.getCapabilities()) : Map.of())
                .defaultParams(model.getDefaultParams() != null ? new LinkedHashMap<>(model.getDefaultParams()) : Map.of())
                .enabled(model.isEnabled())
                .defaultModel(model.isDefaultModel())
                .priority(model.getPriority())
                .version(model.getVersion())
                .createdAt(model.getCreatedAt())
                .updatedAt(model.getUpdatedAt())
                .build();
    }

    private String trimOrNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
