package com.manbo.infrastructure.ai.runtime;

import com.manbo.modules.aiprovider.model.AiModelType;
import com.manbo.modules.aiprovider.model.UserAiPreference;
import com.manbo.modules.aiprovider.service.CurrentUserContext;
import lombok.Builder;
import org.springframework.util.StringUtils;

/**
 * 运行时 AI 路由请求参数，供 {@link AiConfigResolver} 执行四级解析链。
 *
 * @param userId       当前用户 ID（无 RBAC 过渡期默认 {@code 0L}）
 * @param modelType    目标能力类型（CHAT / EMBEDDING / ASR / TTS 等）
 * @param scene        业务场景（默认 {@code "DEFAULT"}）
 * @param modelId      可选：显式指定的模型 ID（命中第 1 级路由，跳过偏好链）
 * @param providerCode 可选：兼容旧业务按供应商编码路由（{@code null} / 空白 / {@code "default"} 视为未指定）
 */
@Builder
public record AiRouteRequest(
        Long userId,
        AiModelType modelType,
        String scene,
        Long modelId,
        String providerCode
) {
    public AiRouteRequest {
        if (userId == null) {
            userId = CurrentUserContext.DEFAULT_LOCAL_USER_ID;
        }
        if (!StringUtils.hasText(scene)) {
            scene = UserAiPreference.DEFAULT_SCENE;
        } else {
            scene = scene.trim();
        }
        if (!StringUtils.hasText(providerCode) || "default".equalsIgnoreCase(providerCode.trim())) {
            providerCode = null;
        } else {
            providerCode = providerCode.trim();
        }
    }

    /**
     * 按当前用户默认偏好/系统默认解析对话模型。
     */
    public static AiRouteRequest defaultChat(Long userId) {
        return AiRouteRequest.builder()
                .userId(userId)
                .modelType(AiModelType.CHAT)
                .scene(UserAiPreference.DEFAULT_SCENE)
                .build();
    }

    /**
     * 按场景解析对话模型（如 VOICE_INTERVIEW / RESUME_ANALYSIS）。
     */
    public static AiRouteRequest chatByScene(Long userId, String scene) {
        return AiRouteRequest.builder()
                .userId(userId)
                .modelType(AiModelType.CHAT)
                .scene(scene)
                .build();
    }

    /**
     * 显式指定模型 ID 解析（第 1 级路由，含 IDOR 校验）。
     */
    public static AiRouteRequest explicitModel(Long userId, AiModelType modelType, Long modelId) {
        return AiRouteRequest.builder()
                .userId(userId)
                .modelType(modelType)
                .modelId(modelId)
                .build();
    }

    /**
     * 兼容旧调用方按 providerCode 路由（null / blank / "default" 自动走偏好与系统默认链）。
     */
    public static AiRouteRequest byProviderCode(Long userId, AiModelType modelType, String providerCode) {
        return AiRouteRequest.builder()
                .userId(userId)
                .modelType(modelType)
                .providerCode(providerCode)
                .build();
    }

    /**
     * 解析 SYSTEM 默认 Embedding 模型（或通过显式 modelId 路由到知识库固化模型）。
     */
    public static AiRouteRequest embedding(Long explicitModelId) {
        return AiRouteRequest.builder()
                .userId(CurrentUserContext.SYSTEM_OWNER_KEY)
                .modelType(AiModelType.EMBEDDING)
                .modelId(explicitModelId)
                .build();
    }
}
