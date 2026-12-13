package com.manbo.modules.aiprovider.service;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.infrastructure.ai.model.AiModelType;
import com.manbo.infrastructure.ai.runtime.AiConfigResolver;
import com.manbo.modules.aiprovider.dto.SwitchActiveModelRequest;
import com.manbo.modules.aiprovider.dto.UserAiPreferenceDTO;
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

import java.util.List;

/**
 * 用户动态模型切换偏好服务（对应 {@code user_ai_preferences}）。
 *
 * <p>仅变更用户自己的激活指针，不修改 {@code SYSTEM} 全局默认，也不递增供应商/模型 {@code version}。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserAiPreferenceService {

    private final UserAiPreferenceRepository preferenceRepository;
    private final AiModelRepository modelRepository;
    private final AiProviderConfigRepository providerConfigRepository;
    private final AiConfigValidator validator;
    private final CurrentUserContext currentUserContext;
    private final AiConfigResolver aiConfigResolver;

    @Transactional(readOnly = true)
    public List<UserAiPreferenceDTO> listMyPreferences(AiModelType modelType) {
        Long userId = currentUserContext.currentUserId();
        List<UserAiPreference> list = modelType != null
                ? preferenceRepository.findByUserIdAndModelType(userId, modelType)
                : preferenceRepository.findByUserId(userId);
        return list.stream().map(this::toDTO).toList();
    }

    @Transactional
    public UserAiPreferenceDTO switchActiveModel(SwitchActiveModelRequest request) {
        Long userId = currentUserContext.currentUserId();
        String scene = normalizeScene(request.scene());

        AiModel model = modelRepository.findById(request.modelId())
                .orElseThrow(() -> new BusinessException(ErrorCode.AI_MODEL_NOT_FOUND,
                        "目标模型不存在: " + request.modelId()));
        AiProviderConfig provider = providerConfigRepository.findById(model.getProviderId())
                .orElseThrow(() -> new BusinessException(ErrorCode.PROVIDER_NOT_FOUND,
                        "目标模型所属供应商不存在: " + model.getProviderId()));

        validator.validatePreferenceSwitch(
                userId, currentUserContext.isAdmin(), request.modelType(), provider, model);

        UserAiPreference entity = preferenceRepository
                .findByUserIdAndModelTypeAndScene(userId, request.modelType(), scene)
                .orElseGet(() -> UserAiPreference.builder()
                        .userId(userId)
                        .modelType(request.modelType())
                        .scene(scene)
                        .build());

        entity.setProviderId(provider.getId());
        entity.setModelId(model.getId());

        UserAiPreference saved = preferenceRepository.save(entity);
        aiConfigResolver.invalidateByUser(userId);
        log.info("用户切换激活模型成功: userId={}, type={}, scene={}, providerId={}, modelId={}",
                userId, request.modelType(), scene, provider.getId(), model.getId());
        return toDTO(saved);
    }

    @Transactional
    public void resetActiveModel(AiModelType modelType, String scene) {
        if (modelType == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "modelType 不能为空");
        }
        if (modelType == AiModelType.EMBEDDING) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "EMBEDDING 模型由系统统一管理");
        }
        Long userId = currentUserContext.currentUserId();
        String targetScene = normalizeScene(scene);
        long deleted = preferenceRepository.deleteByUserIdAndModelTypeAndScene(userId, modelType, targetScene);
        aiConfigResolver.invalidateByUser(userId);
        log.info("重置用户模型偏好为跟随系统默认: userId={}, type={}, scene={}, deleted={}",
                userId, modelType, targetScene, deleted);
    }

    private String normalizeScene(String rawScene) {
        return StringUtils.hasText(rawScene) ? rawScene.trim() : UserAiPreference.DEFAULT_SCENE;
    }

    private UserAiPreferenceDTO toDTO(UserAiPreference entity) {
        return UserAiPreferenceDTO.builder()
                .id(entity.getId())
                .userId(entity.getUserId())
                .modelType(entity.getModelType())
                .scene(entity.getScene())
                .providerId(entity.getProviderId())
                .modelId(entity.getModelId())
                .updatedAt(entity.getUpdatedAt())
                .build();
    }
}
