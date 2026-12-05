package com.manbo.infrastructure.ai.gateway;

import com.manbo.infrastructure.ai.port.AiUserContext;
import com.manbo.infrastructure.ai.runtime.ChatProfile;
import lombok.Builder;
import org.springframework.ai.chat.messages.Message;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * 统一 LLM 对话请求上下文，供 {@link AiGatewayService} 消费。
 */
@Builder
public record AiChatRequest(
        Long userId,
        String scene,
        Long modelId,
        String providerCode,
        ChatProfile chatProfile,
        String systemPrompt,
        List<Message> historyMessages,
        String userPrompt,
        Boolean antiInjectionEnabled,
        String logContext
) {
    public AiChatRequest {
        scene = StringUtils.hasText(scene) ? scene.trim() : AiUserContext.DEFAULT_SCENE;
        chatProfile = chatProfile != null ? chatProfile : ChatProfile.DEFAULT;
        historyMessages = historyMessages == null ? List.of() : List.copyOf(historyMessages);
        antiInjectionEnabled = antiInjectionEnabled == null ? Boolean.TRUE : antiInjectionEnabled;
        if (!StringUtils.hasText(providerCode) || "default".equalsIgnoreCase(providerCode.trim())) {
            providerCode = null;
        } else {
            providerCode = providerCode.trim();
        }
        logContext = StringUtils.hasText(logContext) ? logContext.trim() : scene;
    }

    public boolean isAntiInjectionEnabled() {
        return Boolean.TRUE.equals(antiInjectionEnabled);
    }
}
