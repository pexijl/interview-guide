package com.manbo.modules.voiceinterview.service;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.infrastructure.ai.PromptSanitizer;
import com.manbo.infrastructure.ai.gateway.AiChatRequest;
import com.manbo.infrastructure.ai.gateway.AiGatewayService;
import com.manbo.infrastructure.ai.runtime.ChatProfile;
import com.manbo.infrastructure.ai.stream.SentenceStreamSplitter;
import com.manbo.modules.resume.model.ResumeEntity;
import com.manbo.modules.resume.repository.ResumeRepository;
import com.manbo.modules.voiceinterview.config.VoiceInterviewProperties;
import com.manbo.modules.voiceinterview.model.VoiceInterviewSession;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.function.Consumer;

/**
 * 语音面试对话编排服务。
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class VoiceInterviewDialogueService {

    private static final String SCENE = "VOICE_INTERVIEW";

    private final AiGatewayService aiGatewayService;
    private final SentenceStreamSplitter sentenceStreamSplitter;
    private final VoiceInterviewPromptService promptService;
    private final ResumeRepository resumeRepository;
    private final VoiceInterviewProperties voiceInterviewProperties;
    private final PromptSanitizer promptSanitizer;

    private static Long parseSessionUserId(String rawUserId) {
        if (rawUserId == null || rawUserId.isBlank()) {
            return com.manbo.infrastructure.ai.port.AiUserContext.SYSTEM_OWNER_KEY;
        }
        try {
            long id = Long.parseLong(rawUserId.trim());
            return id > 0 ? id : com.manbo.infrastructure.ai.port.AiUserContext.SYSTEM_OWNER_KEY;
        } catch (NumberFormatException e) {
            return com.manbo.infrastructure.ai.port.AiUserContext.SYSTEM_OWNER_KEY;
        }
    }

    public String chat(String userInput, VoiceInterviewSession session, List<String> conversationHistory) {
        try {
            AiChatRequest request = buildChatRequest(userInput, session, conversationHistory);
            String content = aiGatewayService.chat(request);
            String optimized = sentenceStreamSplitter.optimizeForVoice(
                    content, voiceInterviewProperties.getAiQuestionMaxChars());
            log.info("AI response generated for session {}: replyLength={}", session.getId(), optimized.length());
            return optimized;
        } catch (Exception e) {
            log.error("AI chat error for session {}", session.getId(), e);
            return mapAiErrorToUserMessage(e);
        }
    }

    public String chatStream(String userInput, Consumer<String> onToken,
                             VoiceInterviewSession session, List<String> conversationHistory) {
        return chatStreamSentences(userInput, onToken, null, session, conversationHistory);
    }

    public String chatStreamSentences(String userInput,
                                      Consumer<String> onToken,
                                      Consumer<String> onSentence,
                                      VoiceInterviewSession session,
                                      List<String> conversationHistory) {
        try {
            AiChatRequest request = buildChatRequest(userInput, session, conversationHistory);
            Flux<String> tokenFlux = aiGatewayService.stream(request);
            String optimized = sentenceStreamSplitter.consumeStream(
                    tokenFlux,
                    voiceInterviewProperties.getAiStreamPushIntervalMs(),
                    voiceInterviewProperties.getAiStreamMinCharsDelta(),
                    voiceInterviewProperties.getAiQuestionMaxChars(),
                    onToken,
                    onSentence
            );
            log.info("AI sentence stream response for session {}: replyLength={}", session.getId(), optimized.length());
            return optimized;
        } catch (Exception e) {
            log.error("AI sentence stream error for session {}", session.getId(), e);
            return mapAiErrorToUserMessage(e);
        }
    }

    private AiChatRequest buildChatRequest(String userInput, VoiceInterviewSession session,
                                           List<String> conversationHistory) {
        String resumeText = null;
        if (session.getResumeId() != null) {
            ResumeEntity resume = resumeRepository.findById(session.getResumeId()).orElse(null);
            if (resume != null) {
                resumeText = resume.getResumeText();
            }
        }
        String systemPrompt = promptService.generateSystemPromptWithContext(session.getSkillId(), resumeText);

        StringBuilder promptBuilder = new StringBuilder();
        if (conversationHistory != null && !conversationHistory.isEmpty()) {
            promptBuilder.append("【之前的对话】\n");
            for (String message : conversationHistory) {
                promptBuilder.append(promptSanitizer.sanitize(message)).append("\n");
            }
            promptBuilder.append("\n【当前对话】\n");
        }
        promptBuilder.append("用户：").append(
                promptSanitizer.wrapWithDelimiters("input", promptSanitizer.sanitize(userInput)));

        return AiChatRequest.builder()
                .userId(parseSessionUserId(session.getUserId()))
                .scene(SCENE)
                .providerCode(session.getAiProvider())
                .chatProfile(ChatProfile.VOICE)
                .systemPrompt(systemPrompt)
                .userPrompt(promptBuilder.toString())
                .logContext("voice_interview")
                .build();
    }

    private String mapAiErrorToUserMessage(Exception e) {
        if (e instanceof BusinessException be) {
            Integer code = be.getCode();
            if (ErrorCode.AI_API_KEY_INVALID.getCode().equals(code)) {
                return "AI 服务认证失败，请检查 API Key 配置";
            }
            if (ErrorCode.AI_SERVICE_TIMEOUT.getCode().equals(code)) {
                return "AI 服务响应超时，请稍后重试";
            }
            if (ErrorCode.AI_RATE_LIMIT_EXCEEDED.getCode().equals(code)) {
                return "AI 服务调用频率超限，请稍后重试";
            }
            if (ErrorCode.AI_SERVICE_UNAVAILABLE.getCode().equals(code)) {
                return "AI 服务网络连接失败，请检查网络";
            }
        }
        return "抱歉，AI 服务暂时不可用，请稍后重试";
    }
}
