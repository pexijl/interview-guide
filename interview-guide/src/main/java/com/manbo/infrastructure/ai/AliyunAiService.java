package com.manbo.infrastructure.ai;

import com.manbo.modules.resume.model.ResumeEntity;
import com.manbo.modules.resume.repository.ResumeRepository;
import com.manbo.modules.voiceinterview.config.VoiceInterviewProperties;
import com.manbo.modules.voiceinterview.model.VoiceInterviewSession;
import com.manbo.modules.voiceinterview.service.VoiceInterviewPromptService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * 语音面试场景的 AI 对话服务（面向 OpenAI 兼容协议，因此适用于阿里云百炼等供应商）。
 * <p>
 * 职责边界：
 * <ul>
 *   <li>组装 Prompt：系统提示词由 {@link VoiceInterviewPromptService} 按面试技能生成，
 *       会话绑定简历时再注入简历正文；历史对话与用户输入统一经 {@link PromptSanitizer} 净化，
 *       用户输入额外使用随机分隔符包裹，降低 Prompt 注入风险。</li>
 *   <li>路由模型：按会话配置的 AI 供应商 ID 从 {@link AiProviderRegistry} 取得语音专用 ChatClient
 *       （含 SkillsTool 与流式 ToolCall，不挂 Memory Advisor，对话历史由调用方维护）。</li>
 *   <li>文本整形：把模型输出归一化为适合朗读的纯文本（去 Markdown、去列表符号、压缩空白），
 *       超长时按终止标点截断，避免语音念到一半被硬切断。</li>
 *   <li>流式下发：{@link #chatStreamSentences} 在生成过程中按完整句子回调，
 *       供前端实时字幕与逐句 TTS 合成使用。</li>
 *   <li>错误兜底：模型调用异常统一转换为面向用户的中文提示，不向调用方抛出原始异常。</li>
 * </ul>
 * <p>
 * 本服务不持有会话状态，也不负责语音识别与语音合成，两者分别由
 * {@link QwenAsrService} 与 {@link QwenTtsService} 承担。
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class AliyunAiService {

    /**
     * 句子终止标点集合，用于逐句下发的边界判定与超长回复的截断点定位。
     */
    private static final String TERMINAL_PUNCTUATION = "。！？；!?;.";

    /**
     * AI 供应商注册表：按供应商 ID 复用并缓存语音 ChatClient。
     */
    private final AiProviderRegistry aiProviderRegistry;
    /**
     * 面试提示词生成服务：按技能 ID 生成系统提示词并注入简历上下文。
     */
    private final VoiceInterviewPromptService promptService;
    /**
     * 简历仓储：会话关联简历时读取简历正文作为上下文。
     */
    private final ResumeRepository resumeRepository;
    /**
     * 语音面试配置：控制流式推送节奏与单轮回复长度上限。
     */
    private final VoiceInterviewProperties voiceInterviewProperties;
    /**
     * Prompt 净化工具：清洗用户输入与历史对话，防止 Prompt 注入。
     */
    private final PromptSanitizer promptSanitizer;

    /**
     * 一次性（非流式）对话：拼装 Prompt → 调用模型 → 归一化并截断输出。
     * <p>
     * 适用于关闭了 LLM 流式下发的语音面试模式，调用方需等待整段回复返回后再合成语音。
     * 任何异常都会被捕获并转换为用户可读的提示文案，不会向外抛出。
     *
     * @param userInput           用户本轮输入（内部会做注入净化与分隔符包裹）
     * @param session             面试会话，提供 AI 供应商 ID、技能 ID 与简历 ID
     * @param conversationHistory 历史对话，可为空
     * @return 归一化并截断后的面试官回复；模型无输出时返回兜底文案
     */
    public String chat(String userInput, VoiceInterviewSession session, List<String> conversationHistory) {
        try {
            PromptContext promptContext = buildPromptContext(userInput, session, conversationHistory);

            String provider = session.getAiProvider();
            log.info("[VoiceInterview] Session {} using AI provider: {}", session.getId(), provider);

            ChatClient chatClient = aiProviderRegistry.getVoiceChatClient(provider);

            ChatClient.CallResponseSpec response = chatClient.prompt()
                    .system(promptContext.systemPrompt())
                    .user(promptContext.userPrompt())
                    .call();

            ChatResponse chatResponse = response.chatResponse();
            String content = null;
            if (chatResponse != null) {
                Generation result = chatResponse.getResult();
                if (result != null) {
                    content = result.getOutput().getText();
                }
            }
            String optimized = optimizeForVoice(content);

            log.info("AI response generated for session {}: replyLength={}",
                    session.getId(), optimized.length());

            return optimized;

        } catch (Exception e) {
            log.error("AI chat error for session {}", session.getId(), e);
            return mapAiErrorToUserMessage(e);
        }
    }

    /**
     * 流式对话的便捷入口：只推送实时文本增量，不做逐句回调。
     *
     * @see #chatStreamSentences(String, Consumer, Consumer, VoiceInterviewSession, List)
     */
    public String chatStream(String userInput, Consumer<String> onToken, VoiceInterviewSession session, List<String> conversationHistory) {
        return chatStreamSentences(userInput, onToken, null, session, conversationHistory);
    }

    /**
     * 流式对话：按完整句子回调，同时按节奏推送实时文本增量。
     * <p>
     * 两条回调通道的用途不同：
     * <ul>
     *   <li>{@code onSentence}：每识别到一个完整句子触发一次，供逐句 TTS 合成使用，
     *       句末才触发，粒度与语音合成节奏对齐。</li>
     *   <li>{@code onToken}：按时间间隔与最小增量字符数节流后触发，推送当前已生成文本的归一化快照，
     *       供前端实时字幕展示，降低首字等待时延。</li>
     * </ul>
     * 流结束后会补发尾部没有终止标点的残句，并向 {@code onToken} 推送一次最终完整文本。
     * 任何异常都会被捕获并转换为用户可读的提示文案，不会向外抛出。
     *
     * @param userInput           用户本轮输入（内部会做注入净化与分隔符包裹）
     * @param onToken             实时文本增量回调，可为 {@code null}
     * @param onSentence          完整句子回调，可为 {@code null}
     * @param session             面试会话，提供 AI 供应商 ID、技能 ID 与简历 ID
     * @param conversationHistory 历史对话，可为空
     * @return 归一化并截断后的完整面试官回复
     */
    public String chatStreamSentences(String userInput,
                                      Consumer<String> onToken,
                                      Consumer<String> onSentence,
                                      VoiceInterviewSession session,
                                      List<String> conversationHistory) {
        try {
            PromptContext promptContext = buildPromptContext(userInput, session, conversationHistory);
            String provider = session.getAiProvider();
            log.info("[VoiceInterview] Session {} using AI provider (sentence stream): {}", session.getId(), provider);

            ChatClient chatClient = aiProviderRegistry.getVoiceChatClient(provider);
            // 累积模型原始输出，用于逐句切分与最终返回
            StringBuilder raw = new StringBuilder();
            // 上次推送实时文本的时间戳与长度，用于节流判断
            AtomicLong lastEmitNanos = new AtomicLong(System.nanoTime());
            AtomicInteger lastEmitLength = new AtomicInteger(0);
            // 已通过 onSentence 下发出去的文本长度（归一化文本的下标），用于定位下一句起点
            AtomicInteger lastSentenceEnd = new AtomicInteger(0);
            // 推送节奏的下限保护：间隔不小于 80ms、单次增量不小于 4 字符，避免配置过激导致帧风暴
            int emitIntervalMs = Math.max(80, voiceInterviewProperties.getAiStreamPushIntervalMs());
            int minCharsDelta = Math.max(4, voiceInterviewProperties.getAiStreamMinCharsDelta());

            chatClient.prompt()
                    .system(promptContext.systemPrompt())
                    .user(promptContext.userPrompt())
                    .stream()
                    .content()
                    .doOnNext(token -> {
                        if (token == null || token.isEmpty()) {
                            return;
                        }
                        raw.append(token);

                        // 检测句子边界：本次增量中出现终止标点即认为新句子结束，
                        // 从 lastSentenceEnd 起取出新增部分回调 onSentence（只回调一次新增内容）
                        if (onSentence != null && hasTerminalSince(token)) {
                            String normalized = normalizeRealtimeText(raw.toString());
                            int currentEnd = normalized.length();
                            if (currentEnd > lastSentenceEnd.get()) {
                                String sentence = normalized.substring(lastSentenceEnd.get()).trim();
                                if (!sentence.isEmpty()) {
                                    onSentence.accept(sentence);
                                }
                                lastSentenceEnd.set(currentEnd);
                            }
                        }

                        // 实时文本推送：同时满足时间间隔与最小增量字符数才推送，防止一字一帧
                        if (onToken == null) {
                            return;
                        }
                        long now = System.nanoTime();
                        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(now - lastEmitNanos.get());
                        int currentLength = raw.length();
                        boolean shouldEmit = elapsedMs >= emitIntervalMs && currentLength - lastEmitLength.get() >= minCharsDelta;
                        if (!shouldEmit) {
                            return;
                        }
                        String normalized = normalizeRealtimeText(raw.toString());
                        if (normalized.isBlank()) {
                            return;
                        }
                        onToken.accept(normalized);
                        lastEmitNanos.set(now);
                        lastEmitLength.set(normalized.length());
                    })
                    .blockLast();

            // 发送最后一段（可能不以终止标点结尾），确保尾部内容不会漏掉
            if (onSentence != null) {
                String normalized = normalizeRealtimeText(raw.toString());
                if (normalized.length() > lastSentenceEnd.get()) {
                    String remaining = normalized.substring(lastSentenceEnd.get()).trim();
                    if (!remaining.isEmpty()) {
                        onSentence.accept(remaining);
                    }
                }
            }

            String optimized = optimizeForVoice(raw.toString());
            // 流结束后再推送一次最终完整文本，保证前端字幕与最终回复一致
            if (onToken != null && !optimized.isBlank()) {
                onToken.accept(optimized);
            }

            log.info("AI sentence stream response for session {}: replyLength={}",
                    session.getId(), optimized.length());
            return optimized;
        } catch (Exception e) {
            log.error("AI sentence stream error for session {}", session.getId(), e);
            return mapAiErrorToUserMessage(e);
        }
    }

    /**
     * 组装模型调用所需的系统提示词与用户提示词。
     * <p>
     * 系统提示词按会话的面试技能生成；会话绑定简历时额外注入简历正文。
     * 用户提示词由「历史对话 + 当前输入」拼成，历史对话与用户输入都会先做注入净化，
     * 用户输入再额外用随机分隔符包裹，确保其不会被模型当成系统指令。
     *
     * @return 系统提示词与用户提示词组成的上下文对象
     */
    private PromptContext buildPromptContext(String userInput, VoiceInterviewSession session, List<String> conversationHistory) {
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
        return new PromptContext(systemPrompt, promptBuilder.toString());
    }

    /**
     * 把模型调用异常映射为面向用户的中文提示。
     * <p>
     * 按异常信息中的关键字粗分类：认证失败、超时、频率超限、网络异常；
     * 未识别的异常统一返回兜底文案，避免把供应商原始错误暴露给终端用户。
     * 原始异常已在调用方记录日志，此处只做提示转换。
     */
    private String mapAiErrorToUserMessage(Exception e) {
        String errorMessage = e.getMessage();
        if (errorMessage != null) {
            if (errorMessage.contains("403") || errorMessage.contains("ACCESS_DENIED") ||
                    errorMessage.contains("Authentication")) {
                return "AI 服务认证失败，请检查 API Key 配置";
            } else if (errorMessage.contains("timeout") || errorMessage.contains("Timeout")) {
                return "AI 服务响应超时，请稍后重试";
            } else if (errorMessage.contains("429") || errorMessage.contains("rate limit") ||
                    errorMessage.contains("quota")) {
                return "AI 服务调用频率超限，请稍后重试";
            } else if (errorMessage.contains("connection") || errorMessage.contains("network")) {
                return "AI 服务网络连接失败，请检查网络";
            }
        }
        return "抱歉，AI 服务暂时不可用，请稍后重试";
    }

    /**
     * 语音友好化处理：归一化文本 + 按长度上限截断。
     * <p>
     * 截断优先回退到最后一个终止标点（要求该位置不早于上限的一半，否则断句过短失去意义），
     * 找不到合适标点时直接截断并追加省略号。
     *
     * @param content 模型原始输出，可为空
     * @return 适合朗读的文本；内容为空时返回兜底话术
     */
    private String optimizeForVoice(String content) {
        String normalized = normalizeRealtimeText(content);
        if (normalized.isBlank()) {
            return "请继续。";
        }

        // 单轮回复长度上限，下限 80 字符，防止配置过小把回复截成残句
        int maxChars = Math.max(80, voiceInterviewProperties.getAiQuestionMaxChars());
        if (normalized.length() <= maxChars) {
            return normalized;
        }

        String truncated = normalized.substring(0, maxChars);
        // 从后往前找最后一个终止标点，作为更自然的截断位置
        int lastTerminal = -1;
        for (int i = truncated.length() - 1; i >= 0; i--) {
            if (TERMINAL_PUNCTUATION.indexOf(truncated.charAt(i)) >= 0) {
                lastTerminal = i;
                break;
            }
        }
        if (lastTerminal >= maxChars / 2) {
            return truncated.substring(0, lastTerminal + 1);
        }

        return truncated + "…";
    }

    /**
     * 把模型输出归一化为纯文本：去除 Markdown 强调与代码块标记、行首列表符号，
     * 并把连续空白压缩为单个空格。
     * <p>
     * 注意：本方法只做删除与压缩。模型后续补齐 Markdown 闭合符号时（如 {@code **}），
     * 归一化后的长度可能相对上一次快照回退，而逐句下发依赖“归一化文本长度单调不减”的下标增量，
     * 该前提不成立时只会让个别句子边界发生偏移，不会抛异常。
     */
    private String normalizeRealtimeText(String content) {
        if (content == null || content.isBlank()) {
            return "";
        }
        return content
                .replace("**", "")
                .replace("```", "")
                .replace("`", "")
                .replaceAll("(?m)^\\s*[-*+]\\s*", "")
                .replaceAll("\\s+", " ")
                .trim();
    }

    /**
     * 判断本次增量中是否出现句子终止标点，作为新句子成立的信号。
     *
     * @param token 本次流式增量文本
     * @return 出现终止标点返回 {@code true}
     */
    private boolean hasTerminalSince(String token) {
        for (int i = 0; i < token.length(); i++) {
            if (TERMINAL_PUNCTUATION.indexOf(token.charAt(i)) >= 0) {
                return true;
            }
        }
        return false;
    }

    /**
     * 一次模型调用所需的提示词上下文。
     *
     * @param systemPrompt 系统提示词（按面试技能生成，可注入简历）
     * @param userPrompt   用户提示词（历史对话 + 当前输入）
     */
    private record PromptContext(String systemPrompt, String userPrompt) {
    }
}
