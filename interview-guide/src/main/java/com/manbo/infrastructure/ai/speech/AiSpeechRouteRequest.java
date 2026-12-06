package com.manbo.infrastructure.ai.speech;

import com.manbo.infrastructure.ai.model.AiModelType;
import com.manbo.infrastructure.ai.port.AiUserContext;
import com.manbo.infrastructure.ai.runtime.AiRouteRequest;
import lombok.Builder;
import org.springframework.util.StringUtils;

/**
 * 语音能力路由请求参数（ASR / TTS 共用），交由 {@link com.manbo.infrastructure.ai.runtime.AiConfigResolver}
 * 执行四级优先级解析链。
 *
 * @param userId       当前用户 ID（为空时由门面自动从 {@link AiUserContext} 取当前用户）
 * @param scene        业务场景（为空时默认 {@code "VOICE_INTERVIEW"}）
 * @param modelId      可选：显式指定的模型 ID（命中第 1 级路由，跳过偏好链）
 * @param providerCode 可选：按供应商编码路由（{@code null} / 空白 / {@code "default"} 视为未指定）
 */
@Builder
public record AiSpeechRouteRequest(
        Long userId,
        String scene,
        Long modelId,
        String providerCode
) {

    public static final String SCENE_VOICE_INTERVIEW = "VOICE_INTERVIEW";

    public AiSpeechRouteRequest {
        scene = StringUtils.hasText(scene) ? scene.trim() : SCENE_VOICE_INTERVIEW;
        if (!StringUtils.hasText(providerCode) || "default".equalsIgnoreCase(providerCode.trim())) {
            providerCode = null;
        } else {
            providerCode = providerCode.trim();
        }
    }

    public static AiSpeechRouteRequest voiceInterview() {
        return AiSpeechRouteRequest.builder()
                .scene(SCENE_VOICE_INTERVIEW)
                .build();
    }

    public static AiSpeechRouteRequest voiceInterview(Long userId) {
        return AiSpeechRouteRequest.builder()
                .userId(userId)
                .scene(SCENE_VOICE_INTERVIEW)
                .build();
    }

    public static AiSpeechRouteRequest explicitModel(Long userId, Long modelId) {
        return AiSpeechRouteRequest.builder()
                .userId(userId)
                .scene(SCENE_VOICE_INTERVIEW)
                .modelId(modelId)
                .build();
    }

    /**
     * 转换为底层统一的 {@link AiRouteRequest}。
     */
    public AiRouteRequest toRouteRequest(AiModelType modelType, AiUserContext userContext) {
        Long effectiveUserId = userId != null
                ? userId
                : (userContext != null ? userContext.currentUserId() : AiUserContext.DEFAULT_LOCAL_USER_ID);
        return AiRouteRequest.builder()
                .userId(effectiveUserId)
                .modelType(modelType)
                .scene(scene)
                .modelId(modelId)
                .providerCode(providerCode)
                .build();
    }
}
