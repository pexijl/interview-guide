package com.manbo.modules.voiceinterview.handler;

import com.manbo.infrastructure.ai.port.AiUserContext;
import com.manbo.infrastructure.ai.runtime.AiUserScope;
import com.manbo.infrastructure.ai.speech.AiSpeechGateway;
import com.manbo.infrastructure.ai.speech.AiSpeechRouteRequest;
import com.manbo.infrastructure.ai.speech.AsrCallbacks;
import com.manbo.modules.auth.security.AuthenticatedUser;
import com.manbo.modules.voiceinterview.config.VoiceInterviewProperties;
import com.manbo.modules.voiceinterview.context.VoiceHistoryLoader;
import com.manbo.modules.voiceinterview.dto.WebSocketControlMessage;
import com.manbo.modules.voiceinterview.dto.WebSocketSubtitleMessage;
import com.manbo.modules.voiceinterview.model.VoiceInterviewSession;
import com.manbo.modules.voiceinterview.service.VoiceInterviewDialogueService;
import com.manbo.modules.voiceinterview.service.VoiceInterviewService;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.security.Principal;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 语音面试 WebSocket 处理器
 * <p>
 * 支持语音访谈所需的实时双向音频流传输。
 * 处理流程：用户音频 → STT（语音转文字） → LLM（大语言模型） → TTS（文字转语音） → AI 音频
 * </p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class VoiceInterviewWebSocketHandler extends TextWebSocketHandler implements DisposableBean {

    private static final long WARNING_TIME_MS = (long) (4.5 * 60 * 1000);  // 4:30
    private static final long PAUSE_TIMEOUT_MS = 5 * 60 * 1000;            // 5:00
    private static final int WS_SEND_TIME_LIMIT_MS = 10_000;
    private static final int WS_SEND_BUFFER_LIMIT_BYTES = 512 * 1024;
    /**
     * AI 音频播放结束后的冷却期，防止扬声器尾音被麦克风拾取触发 STT
     */
    private static final long AI_SPEAK_COOLDOWN_MS = 800;
    private static final int MAX_ASR_READY_RETRY = 2;
    private static final long ASR_READY_CHECK_DELAY_SECONDS = 10;
    private static final String DEFAULT_OPENING_QUESTION_ALGORITHM =
            "你好，我是本场面试官。第一个问题：请你口述一道算法题，不写代码，只讲「问题建模、数据结构选型、步骤、复杂度、边界处理」。";
    private static final String DEFAULT_OPENING_QUESTION_BACKEND =
            "你好，我是本场面试官。第一个问题：请用 1 分钟介绍一个你深度参与的项目，按三点回答：业务目标、你负责的核心模块、核心技术栈。说完我会立刻追问一个关键技术决策。";
    private final JsonMapper jsonMapper;
    private final AiSpeechGateway speechGateway;
    private final VoiceInterviewDialogueService voiceInterviewDialogueService;
    private final VoiceInterviewService interviewService;
    private final VoiceHistoryLoader voiceHistoryLoader;
    private final VoiceInterviewProperties voiceInterviewProperties;
    private final ObjectProvider<MeterRegistry> meterRegistryProvider;
    /**
     * 合并多段 STT 定稿后再触发 LLM 的延迟调度
     */
    private final ScheduledExecutorService utteranceMergeScheduler = createUtteranceMergeScheduler();
    /**
     * LLM / TTS / JDBC 等阻塞工作全部跑在虚拟线程上，避免占满 utteranceMergeScheduler 的 2 个调度线程。
     */
    private final ExecutorService voicePipelineExecutor = Executors.newVirtualThreadPerTaskExecutor();
    private final Map<String, WebSocketSession> sessions = new ConcurrentHashMap<>();
    private final Map<String, SessionState> sessionStates = new ConcurrentHashMap<>();
    private final Map<String, byte[]> openingAudioCache = new ConcurrentHashMap<>();
    // Activity tracking for pause timeout
    // 活动跟踪（用于暂停超时）
    private final Map<String, Long> lastActivityTime = new ConcurrentHashMap<>();

    private static ScheduledExecutorService createUtteranceMergeScheduler() {
        ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(2, r -> {
            Thread t = new Thread(r, "voice-utterance-merge");
            t.setDaemon(true);
            return t;
        });
        executor.setRemoveOnCancelPolicy(true);
        executor.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        return executor;
    }

    /**
     * 无会话、append 失败等均可重连 ASR
     */
    private static boolean shouldRecoverAsrConnection(IllegalStateException ex) {
        String m = ex.getMessage();
        if (m == null) {
            return false;
        }
        String lower = m.toLowerCase(Locale.ROOT);
        return lower.contains("no active")
                || lower.contains("append failed")
                || lower.contains("already closed");
    }

    private static boolean isAsrNotReady(IllegalStateException ex) {
        String m = ex.getMessage();
        return m != null && m.contains("ASR session not ready");
    }

    /**
     * Write 32-bit integer in little-endian format
     */
    private static void writeIntLE(byte[] buf, int pos, int value) {
        buf[pos] = (byte) (value & 0xFF);
        buf[pos + 1] = (byte) ((value >> 8) & 0xFF);
        buf[pos + 2] = (byte) ((value >> 16) & 0xFF);
        buf[pos + 3] = (byte) ((value >> 24) & 0xFF);
    }

    /**
     * Write 16-bit short in little-endian format
     */
    private static void writeShortLE(byte[] buf, int pos, short value) {
        buf[pos] = (byte) (value & 0xFF);
        buf[pos + 1] = (byte) ((value >> 8) & 0xFF);
    }

    @PostConstruct
    void warmupOpeningAudioCache() {
        if (!voiceInterviewProperties.isOpeningAudioWarmupEnabled()) {
            log.info("音频缓存预热功能已禁用");
            return;
        }
        voicePipelineExecutor.execute(() -> {
            try {
                VoiceInterviewProperties.OpeningConfig opening = voiceInterviewProperties.getOpening();
                if (opening == null) {
                    return;
                }
                LinkedHashSet<String> allTemplates = new LinkedHashSet<>();
                if (opening.getSkillQuestions() != null) {
                    allTemplates.addAll(opening.getSkillQuestions().values());
                }
                allTemplates.add(opening.getAlgorithmQuestion());
                allTemplates.add(opening.getBackendQuestion());
                for (String template : allTemplates) {
                    preloadOpeningAudio(template);
                }
                log.info("音频缓存预热完成：{} 条条目", openingAudioCache.size());
            } catch (Exception e) {
                log.warn("已跳过音频缓存预热：{}", e.getMessage());
            }
        });
    }

    private void preloadOpeningAudio(String text) {
        if (text == null || text.isBlank()) {
            return;
        }
        long systemUserId = AiUserContext.SYSTEM_OWNER_KEY;
        AiSpeechRouteRequest systemRoute = AiSpeechRouteRequest.voiceInterview(systemUserId);
        byte[] wavAudio = AiUserScope.callWithUserId(systemUserId, () -> synthesizeToWav(systemRoute, text));
        if (wavAudio.length > 0) {
            openingAudioCache.put(openingAudioCacheKey(systemUserId, text), wavAudio);
        }
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        String sessionId = extractSessionId(session);

        // 防 IDOR：强制校验已登录身份与语音面试会话归属（管理员放行）
        AuthenticatedUser principal = extractAuthenticatedUser(session);
        if (principal == null) {
            log.warn("拒绝未认证的语音面试 WebSocket 连接：sessionId={}", sessionId);
            closePolicyViolation(session, "未登录或令牌已失效");
            return;
        }
        VoiceInterviewSession sessionEntity = getSessionEntity(sessionId);
        if (sessionEntity == null) {
            log.warn("拒绝不存在的语音面试 WebSocket 连接：sessionId={}, userId={}", sessionId, principal.userId());
            closePolicyViolation(session, "语音面试会话不存在");
            return;
        }
        long sessionOwnerId = AiUserScope.parseUserIdOrSystem(sessionEntity.getUserId());
        if (!principal.isAdmin() && (sessionOwnerId <= 0 || !Objects.equals(principal.userId(), sessionOwnerId))) {
            log.warn("拦截跨用户语音面试 WebSocket 访问：sessionId={}, ownerUserId={}, currentUserId={}",
                    sessionId, sessionOwnerId, principal.userId());
            closePolicyViolation(session, "无权访问该语音面试会话");
            return;
        }

        // Increase message size limits for audio streaming
        // 1 second of PCM audio @ 16kHz, 16-bit = ~32KB raw, ~42KB base64
        // Set limit to 256KB to allow some buffer and multiple messages
        session.setTextMessageSizeLimit(256 * 1024); // 256KB
        session.setBinaryMessageSizeLimit(256 * 1024); // 256KB

        WebSocketSession safeSession = new ConcurrentWebSocketSessionDecorator(
                session, WS_SEND_TIME_LIMIT_MS, WS_SEND_BUFFER_LIMIT_BYTES
        );

        sessions.put(sessionId, safeSession);
        sessionStates.put(sessionId, new SessionState());
        lastActivityTime.put(sessionId, System.currentTimeMillis());
        log.info("已建立 Session 的 WebSocket 连接：sessionId={}, userId={}", sessionId, principal.userId());

        try {
            startDashScopeStt(sessionId, safeSession);

            // 发送欢迎消息
            sendMessage(safeSession, createWelcomeMessage());
            // 自动开场：面试官先说开场语并直接提出第一个问题（仅首次连接、无历史消息时触发）
            triggerOpeningQuestionIfNeeded(sessionId, safeSession);
        } catch (Exception e) {
            log.error("建立 Session {} 的 WebSocket 连接时出错", sessionId, e);
            sendError(safeSession, "初始化语音识别失败: " + e.getMessage());
        }
    }

    private AuthenticatedUser extractAuthenticatedUser(WebSocketSession session) {
        Principal principal = session.getPrincipal();
        if (principal instanceof Authentication auth && auth.isAuthenticated()
                && auth.getPrincipal() instanceof AuthenticatedUser user) {
            return user;
        }
        return null;
    }

    private void closePolicyViolation(WebSocketSession session, String reason) {
        try {
            if (session.isOpen()) {
                sendError(session, reason);
                session.close(CloseStatus.POLICY_VIOLATION.withReason(reason));
            }
        } catch (Exception e) {
            log.debug("关闭非法 WebSocket 会话异常: {}", e.getMessage());
        }
    }

    /**
     * Create welcome message
     */
    private String createWelcomeMessage() {
        return toJson(Map.of(
                "type", "control",
                "action", "welcome",
                "message", "连接成功，准备开始语音面试",
                "timestamp", System.currentTimeMillis()
        ));
    }

    private String toJson(Object obj) {
        try {
            return jsonMapper.writeValueAsString(obj);
        } catch (Exception e) {
            log.error("序列化 JSON 时出错", e);
            return "{}";
        }
    }

    /**
     * Send message to WebSocket session
     */
    private void sendMessage(WebSocketSession session, String message) {
        try {
            if (session.isOpen()) {
                session.sendMessage(new TextMessage(message));
                log.debug("已向 Session 发送消息：长度={}", message.length());
            } else {
                log.warn("Session 已关闭，无法发送消息");
            }
        } catch (Exception e) {
            log.error("向 Session 发送消息时出错", e);
        }
    }

    private void triggerOpeningQuestionIfNeeded(String sessionId, WebSocketSession session) {
        voicePipelineExecutor.execute(() -> {
            try {
                if (session == null || !session.isOpen()) {
                    return;
                }

                VoiceInterviewSession sessionEntity = getSessionEntity(sessionId);
                if (sessionEntity == null) {
                    log.warn("发送开场问题时未找到 Session 实体：{}", sessionId);
                    return;
                }

                long sessionUserId = AiUserScope.parseUserIdOrSystem(sessionEntity.getUserId());
                AiUserScope.runWithUserId(sessionUserId, () -> {
                    List<String> history = getHistory(sessionId, sessionEntity.getAiProvider());
                    if (!history.isEmpty()) {
                        // 已有历史对话（如重连/恢复），不重复开场
                        return;
                    }

                    String aiReply = buildOpeningQuestion(sessionEntity);
                    if (aiReply == null || aiReply.isBlank()) {
                        return;
                    }

                    if (!session.isOpen()) {
                        return;
                    }

                    // 先落库再推前端，确保用户提交时 DB 中已有该条消息
                    saveMessage(sessionId, null, aiReply);
                    sendTextMessage(session, aiReply, true);

                    // 语音随后下发（显式透传 sessionUserId，避免后台线程缺少 SecurityContext 报 UNAUTHORIZED）
                    byte[] wavAudio = getOpeningWavAudio(sessionUserId, aiReply);
                    if (wavAudio.length > 0 && session.isOpen()) {
                        sendAudio(session, wavAudio, aiReply);
                    }

                    log.info("已发送 Session {} 的开场问题", sessionId);
                });
            } catch (Exception e) {
                log.error("未能发送 Session {} 的开场问题", sessionId, e);
            }
        });
    }

    private byte[] getOpeningWavAudio(long userId, String text) {
        String cacheKey = openingAudioCacheKey(userId, text);
        byte[] cached = openingAudioCache.get(cacheKey);
        if (cached != null && cached.length > 0) {
            return cached;
        }
        AiSpeechRouteRequest route = AiSpeechRouteRequest.voiceInterview(userId);
        byte[] wav = synthesizeToWav(route, text);
        if (wav.length > 0) {
            openingAudioCache.put(cacheKey, wav);
        }
        return wav;
    }

    private static String openingAudioCacheKey(long userId, String text) {
        return userId + ":" + text;
    }

    private byte[] synthesizeToWav(AiSpeechRouteRequest route, String text) {
        byte[] pcm = synthesizePcmSafely(route, text);
        if (pcm.length == 0) {
            return new byte[0];
        }
        return convertPcmToWav(pcm);
    }

    /**
     * 统一经 AiSpeechGateway 合成 PCM；异常已在网关记录指标并归一化，此处降级返回空数组，避免阻断文字字幕下发。
     */
    private byte[] synthesizePcmSafely(AiSpeechRouteRequest route, String text) {
        if (text == null || text.isBlank()) {
            return new byte[0];
        }
        try {
            byte[] pcm = speechGateway.synthesize(route, text);
            return pcm != null ? pcm : new byte[0];
        } catch (Exception e) {
            log.warn("[VoiceInterview] TTS 合成失败，降级为纯文本展示: {}", e.getMessage());
            return new byte[0];
        }
    }

    private AiSpeechRouteRequest resolveSpeechRoute(String sessionId) {
        VoiceInterviewSession entity = getSessionEntity(sessionId);
        if (entity == null) {
            return AiSpeechRouteRequest.voiceInterview();
        }
        long userId = AiUserScope.parseUserIdOrSystem(entity.getUserId());
        return AiSpeechRouteRequest.voiceInterview(userId);
    }

    private String buildOpeningQuestion(VoiceInterviewSession sessionEntity) {
        String skillId = sessionEntity.getSkillId() != null ? sessionEntity.getSkillId() : "";
        VoiceInterviewProperties.OpeningConfig opening = voiceInterviewProperties.getOpening();
        Map<String, String> skillQuestions = opening != null ? opening.getSkillQuestions() : null;
        if (skillQuestions != null) {
            String bySkill = skillQuestions.get(skillId);
            if (bySkill != null && !bySkill.isBlank()) {
                return bySkill;
            }
        }
        List<String> algorithmSkills = opening != null && opening.getAlgorithmSkills() != null
                ? opening.getAlgorithmSkills()
                : List.of();

        if (algorithmSkills.contains(skillId)) {
            String configured = opening.getAlgorithmQuestion();
            return configured != null && !configured.isBlank()
                    ? configured
                    : DEFAULT_OPENING_QUESTION_ALGORITHM;
        }
        String configured = opening != null ? opening.getBackendQuestion() : null;
        return configured != null && !configured.isBlank()
                ? configured
                : DEFAULT_OPENING_QUESTION_BACKEND;
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        String sessionId = extractSessionId(session);

        try {
            JsonNode msg = jsonMapper.readTree(message.getPayload());
            String type = msg.get("type").asString();
            int messageSize = message.getPayload().length();
            int messageSizeKB = messageSize / 1024;
            if ("audio".equals(type)) {
                log.trace("[WebSocket] 收到音频：sessionId={}，大小={}KB", sessionId, messageSizeKB);
            } else {
                log.info("[WebSocket] 收到消息：sessionId={}，type={}，size={}KB ({} 字节)",
                        sessionId, type, messageSizeKB, messageSize);
            }

            if (messageSizeKB > 200) {
                log.warn("[WebSocket] 检测到大型消息：{}KB", messageSizeKB);
            }

            // Update last activity time for pause timeout detection
            // 更新最后活动时间（用于暂停超时检测）
            lastActivityTime.put(sessionId, System.currentTimeMillis());

            switch (type) {
                case "audio":
                    String audioData = msg.has("data") ? msg.get("data").asString() : null;
                    if (audioData != null && !audioData.isEmpty()) {
                        handleUserAudio(sessionId, audioData);
                    } else {
                        log.warn("收到不含数据的音频消息");
                    }
                    break;
                case "control":
                    try {
                        handleControl(sessionId, jsonMapper.treeToValue(msg, WebSocketControlMessage.class));
                    } catch (Exception e) {
                        log.error("Session {} 的错误处理控制消息", sessionId, e);
                        sendError(session, "控制消息处理失败: " + e.getMessage());
                    }
                    break;
                default:
                    log.warn("Session {} 出现未知消息类型：{}", type, sessionId);
            }

        } catch (Exception e) {
            log.error("Session {} 的错误处理消息", sessionId, e);
            sendError(session, "消息处理失败: " + e.getMessage());
        }
    }

    @Override
    public void destroy() {
        voicePipelineExecutor.shutdownNow();
        utteranceMergeScheduler.shutdownNow();
        try {
            if (!voicePipelineExecutor.awaitTermination(5, TimeUnit.SECONDS)) {
                log.warn("voicePipelineExecutor 未能在 5 秒内终止");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        String sessionId = extractSessionId(session);
        try {
            sessions.remove(sessionId);
            SessionState removedState = sessionStates.remove(sessionId);
            if (removedState != null) {
                Thread t = removedState.getProcessingThread();
                if (t != null) {
                    t.interrupt();
                }
            }
            lastActivityTime.remove(sessionId);

            // Stop STT transcription
            speechGateway.stopAsr(sessionId);
            log.info("Session 的 WebSocket 连接已关闭：{}，状态：{}", sessionId, status);

            // WebSocket 异常断开时自动结束会话，防止状态永远停留在 IN_PROGRESS
            try {
                interviewService.endSessionIfInProgress(sessionId);
            } catch (Exception endEx) {
                log.warn("断开连接后，未能自动结束 Session {}：{}", sessionId, endEx.getMessage());
            }
        } catch (Exception e) {
            log.error("Error cleaning up session {} after close", sessionId, e);
        }
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        log.error("Session {} 的 WebSocket 传输错误", extractSessionId(session), exception);
    }

    private void startDashScopeStt(String sessionId, WebSocketSession session) {
        speechGateway.startAsr(sessionId, resolveSpeechRoute(sessionId), buildAsrCallbacks(sessionId, session));
        scheduleAsrReadyCheck(sessionId, session, 0);
    }

    private void scheduleAsrReadyCheck(String sessionId, WebSocketSession session, int retryCount) {
        utteranceMergeScheduler.schedule(
                () -> checkAsrReadyOrRetry(sessionId, session, retryCount),
                ASR_READY_CHECK_DELAY_SECONDS,
                TimeUnit.SECONDS
        );
    }

    private void checkAsrReadyOrRetry(String sessionId, WebSocketSession session, int retryCount) {
        if (session == null || !session.isOpen() || speechGateway.isAsrReady(sessionId)) {
            return;
        }

        if (retryCount < MAX_ASR_READY_RETRY) {
            int nextRetry = retryCount + 1;
            log.warn("[Session: {}] ASR 在 {} 秒后仍未就绪，正在重试 ({}/{})",
                    sessionId, ASR_READY_CHECK_DELAY_SECONDS, nextRetry, MAX_ASR_READY_RETRY);
            sendAsrStatus(session, "asr_reconnecting", "语音识别连接较慢，正在自动重连");
            restartDashScopeStt(sessionId);
            scheduleAsrReadyCheck(sessionId, session, nextRetry);
            return;
        }

        log.warn("[Session：{}] 经过 {} 次重试，ASR 仍未就绪", sessionId, retryCount);
        sendError(session, "语音识别连接准备超时，请检查语音服务配置或稍后重试");
    }

    /**
     * ASR 断线后重连（回调与首次 start 一致）
     */
    private void restartDashScopeStt(String sessionId) {
        WebSocketSession session = sessions.get(sessionId);
        if (session == null || !session.isOpen()) {
            return;
        }
        speechGateway.restartAsr(sessionId, resolveSpeechRoute(sessionId), buildAsrCallbacks(sessionId, session));
    }

    private AsrCallbacks buildAsrCallbacks(String sessionId, WebSocketSession session) {
        return AsrCallbacks.builder()
                .onFinal(text -> handleSttResult(sessionId, text, true))
                .onPartial(text -> handleSttResult(sessionId, text, false))
                .onReady(() -> sendAsrReady(session))
                .onError(error -> {
                    log.error("Session {} 的 STT 错误", sessionId, error);
                    sendError(session, "语音识别失败: " + error.getMessage());
                })
                .build();
    }

    /**
     * Handle user audio message
     * Just send audio to STT transcriber (results come via callback)
     */
    private void handleUserAudio(String sessionId, String base64Audio) {
        WebSocketSession session = sessions.get(sessionId);
        if (session == null) {
            log.warn("Session not found: {}", sessionId);
            return;
        }

        // AI 正在说话或处于回声冷却期时，丢弃麦克风输入，防止回声触发 LLM
        SessionState state = sessionStates.get(sessionId);
        if (state != null && state.isAiSpeakingOrCooldown()) {
            return;
        }

        try {
            byte[] audioData = Base64.getDecoder().decode(base64Audio);
            log.debug("Received audio data for session {}, size: {} bytes", sessionId, audioData.length);

            try {
                speechGateway.sendAsrAudio(sessionId, audioData);
            } catch (IllegalStateException ex) {
                if (isAsrNotReady(ex)) {
                    log.debug("[Session: {}] Dropping audio chunk before ASR ready", sessionId);
                } else if (shouldRecoverAsrConnection(ex)) {
                    log.warn("[Session: {}] ASR send failed ({}), restarting DashScope and retrying chunk",
                            sessionId, ex.getMessage() != null ? ex.getMessage() : "unknown");
                    restartDashScopeStt(sessionId);
                    boolean sent = false;
                    for (int i = 0; i < 15; i++) {
                        try {
                            Thread.sleep(80);
                            speechGateway.sendAsrAudio(sessionId, audioData);
                            sent = true;
                            break;
                        } catch (IllegalStateException retry) {
                            if (isAsrNotReady(retry)) {
                                continue;
                            }
                            if (!shouldRecoverAsrConnection(retry)) {
                                throw retry;
                            }
                        }
                    }
                    if (!sent) {
                        log.error("[Session: {}] ASR still down after restart", sessionId);
                        sendError(session, "语音识别连接中断，请刷新页面后重试");
                    }
                } else {
                    throw ex;
                }
            }

        } catch (Exception e) {
            log.error("Error handling user audio for session {}", sessionId, e);
            String errorMessage = getErrorMessage(e);
            sendError(session, errorMessage);
        }
    }

    /**
     * Handle STT result from callback (partial = live; final = committed segment for LLM).
     */
    private void handleSttResult(String sessionId, String recognizedText, boolean isFinalSegment) {
        WebSocketSession session = sessions.get(sessionId);
        SessionState state = sessionStates.get(sessionId);

        if (session == null || state == null) {
            log.warn("Session or state not found: {}", sessionId);
            return;
        }

        // 用户已提交或 AI 正在回答时，丢弃上一轮迟到的 partial/final，防止污染下一轮字幕。
        if (state.isProcessing().get() || state.isAiSpeakingOrCooldown()) {
            log.debug("Discarding late STT result for session {}, final={}, textLength={}",
                    sessionId, isFinalSegment, recognizedText.length());
            return;
        }

        if (!isFinalSegment) {
            state.markSttActivity();
            sendSubtitle(session, state.getMergeBufferPreviewWithPartial(recognizedText), false);
            return;
        }

        log.debug("STT final segment for session {}: textLength={}", sessionId, recognizedText.length());
        incrementCounter("app.voice.interview.asr.final_segments", "status", "received");

        // 合并多次 VAD 切段，只更新实时字幕；是否提交给 LLM 由前端手动 submit 控制
        state.appendFinalSttSegment(recognizedText);
        sendSubtitle(session, state.getMergeBufferPreview(), false);
    }

    /**
     * 手动提交：获取 mergeBuffer 中累积的用户文本并触发 LLM 管线。
     */
    private void flushMergedUtteranceToLlm(String sessionId) {
        WebSocketSession session = sessions.get(sessionId);
        SessionState state = sessionStates.get(sessionId);
        if (session == null || state == null || !session.isOpen()) {
            return;
        }
        if (!state.isProcessing().compareAndSet(false, true)) {
            utteranceMergeScheduler.schedule(
                    () -> flushMergedUtteranceToLlm(sessionId),
                    400,
                    TimeUnit.MILLISECONDS);
            return;
        }
        long mergeStartAt = state.getMergeStartedAt();
        String userText = state.takeMergeBufferAndClear();
        if (userText == null || userText.trim().isEmpty()) {
            state.isProcessing().set(false);
            return;
        }
        long mergeWaitMs = Math.max(0, System.currentTimeMillis() - mergeStartAt);
        recordTimerMillis("app.voice.interview.asr.merge_wait", mergeWaitMs, "status", "success");
        state.setAccumulatedText(userText);
        log.info("Merged user utterance for session {}, triggering LLM (length {})", sessionId, userText.length());

        // 提交到虚拟线程执行阻塞的 LLM+TTS 管线，立即释放调度器线程
        voicePipelineExecutor.execute(() -> {
            state.setProcessingThread(Thread.currentThread());
            try {
                triggerLlmResponse(sessionId, session, state);
            } finally {
                state.isProcessing().set(false);
                state.setProcessingThread(null);
            }
        });
    }

    /**
     *
     */
    private void triggerLlmResponse(String sessionId, WebSocketSession session, SessionState state) {
        long turnStartNanos = System.nanoTime();
        state.aiSpeaking.set(true);
        try {
            if (!session.isOpen()) {
                log.warn("WebSocket session is closed, skipping LLM response for session {}", sessionId);
                return;
            }

            String userText = state.getAccumulatedText();
            if (userText == null || userText.trim().isEmpty()) {
                log.warn("Empty user text, skipping LLM response");
                return;
            }

            log.info("Getting LLM response for session {}, textLength={}", sessionId, userText.length());

            VoiceInterviewSession sessionEntity = getSessionEntity(sessionId);
            if (sessionEntity == null) {
                log.error("Session entity not found for session {}, cannot generate LLM response", sessionId);
                sendError(session, "会话不存在，请重新开始面试");
                return;
            }

            long sessionUserId = AiUserScope.parseUserIdOrSystem(sessionEntity.getUserId());

            AiUserScope.runWithUserId(sessionUserId, () -> {
                AiSpeechRouteRequest speechRoute = AiSpeechRouteRequest.voiceInterview(sessionUserId);

                List<String> conversationHistory = getHistory(sessionId, sessionEntity.getAiProvider());

                long llmStartNanos = System.nanoTime();
                AtomicLong firstTokenAtNanos = new AtomicLong(0);
                boolean streamEnabled = voiceInterviewProperties.isLlmStreamingEnabled();
                String aiReply;

                if (streamEnabled) {
                    // 句子级并发 TTS：LLM 流式输出期间每检测到一个完整句子就启动 TTS
                    Semaphore ttsSemaphore = new Semaphore(
                            Math.max(1, voiceInterviewProperties.getMaxConcurrentTtsPerSession()));
                    boolean chunkedEnabled = voiceInterviewProperties.isChunkedAudioEnabled();
                    long ttsTimeoutSec = Math.max(5, voiceInterviewProperties.getTtsTimeoutSeconds());
                    OrderedTtsChunkEmitter chunkEmitter = chunkedEnabled
                            ? new OrderedTtsChunkEmitter(sessionId, session, speechRoute, ttsSemaphore, ttsTimeoutSec)
                            : null;
                    List<CompletableFuture<byte[]>> ttsFutures = new ArrayList<>();

                    aiReply = voiceInterviewDialogueService.chatStreamSentences(
                            userText,
                            partialText -> {
                                if (partialText == null || partialText.isBlank() || !session.isOpen()) {
                                    return;
                                }
                                if (firstTokenAtNanos.compareAndSet(0L, System.nanoTime())) {
                                    recordTimerSinceNanos(
                                            "app.voice.interview.llm.first_token_latency",
                                            llmStartNanos,
                                            "status", "success"
                                    );
                                }
                                sendTextMessage(session, partialText, false);
                            },
                            sentence -> {
                                if (sentence == null || sentence.isBlank()) {
                                    return;
                                }
                                if (chunkEmitter != null) {
                                    chunkEmitter.submit(sentence);
                                    return;
                                }
                                ttsSemaphore.acquireUninterruptibly();
                                CompletableFuture<byte[]> future = CompletableFuture.supplyAsync(() -> {
                                    try {
                                        return synthesizePcmSafely(speechRoute, sentence);
                                    } finally {
                                        ttsSemaphore.release();
                                    }
                                }, voicePipelineExecutor);
                                ttsFutures.add(future);
                            },
                            sessionEntity,
                            conversationHistory
                    );

                    recordTimerSinceNanos("app.voice.interview.llm.duration", llmStartNanos, "status", "success");
                    incrementCounter("app.voice.interview.llm.calls", "status", "success", "streaming", "true");
                    log.info("LLM response for session {}: replyLength={}", sessionId, aiReply.length());

                    if (!session.isOpen()) {
                        log.warn("WebSocket closed during LLM processing, discarding response for session {}", sessionId);
                        return;
                    }

                    sendSubtitle(session, userText, true);
                    sendTextMessage(session, aiReply, true);
                    saveMessage(sessionId, userText, aiReply);

                    // 按顺序收集所有 TTS 结果（带超时，防止单句 TTS 挂死阻塞整条管道）
                    if (chunkEmitter != null) {
                        long ttsStartNanos = System.nanoTime();
                        chunkEmitter.finish();
                        int emittedChunks = chunkEmitter.awaitCompletion();
                        recordTimerSinceNanos("app.voice.interview.tts.duration", ttsStartNanos, "status", "success");
                        if (emittedChunks == 0 && session.isOpen()) {
                            log.info("[Session: {}] Streaming TTS produced no chunks, falling back to full-text TTS",
                                    sessionId);
                            try {
                                byte[] fallbackPcm = synthesizePcmSafely(speechRoute, aiReply);
                                if (fallbackPcm != null && fallbackPcm.length > 0) {
                                    sendAudio(session, convertPcmToWav(fallbackPcm), aiReply);
                                }
                            } catch (Exception e) {
                                log.warn("[Session: {}] Fallback TTS failed: {}", sessionId, e.getMessage());
                            }
                        }
                    } else if (!ttsFutures.isEmpty()) {
                        long ttsStartNanos = System.nanoTime();
                        // 合并模式：收集所有 PCM 后合并为一个完整音频
                        List<byte[]> pcmChunks = new ArrayList<>();
                        int totalSize = 0;
                        int failedCount = 0;
                        boolean audioSentByFallback = false;
                        for (CompletableFuture<byte[]> f : ttsFutures) {
                            try {
                                byte[] pcm = f.get(ttsTimeoutSec, TimeUnit.SECONDS);
                                if (pcm != null && pcm.length > 0) {
                                    pcmChunks.add(pcm);
                                    totalSize += pcm.length;
                                }
                            } catch (Exception e) {
                                f.cancel(true);
                                failedCount++;
                                log.warn("[Session: {}] TTS future failed for one sentence: {}", sessionId, e.getMessage());
                            }
                        }
                        recordTimerSinceNanos("app.voice.interview.tts.duration", ttsStartNanos, "status", "success");

                        if (!session.isOpen()) {
                            log.warn("WebSocket closed during TTS processing, discarding audio for session {}", sessionId);
                            return;
                        }

                        // 有句子级 TTS 失败且无成功结果时，用完整文本做一次兜底 TTS
                        if (totalSize == 0 && failedCount > 0 && session.isOpen()) {
                            log.info("[Session: {}] All {} sentence TTS calls failed, falling back to full-text TTS",
                                    sessionId, failedCount);
                            try {
                                byte[] fallbackPcm = synthesizePcmSafely(speechRoute, aiReply);
                                if (fallbackPcm != null && fallbackPcm.length > 0) {
                                    byte[] wavAudio = convertPcmToWav(fallbackPcm);
                                    log.info("[Session: {}] Fallback TTS succeeded, WAV size: {} bytes",
                                            sessionId, wavAudio.length);
                                    sendAudio(session, wavAudio, aiReply);
                                    audioSentByFallback = true;
                                }
                            } catch (Exception e) {
                                log.warn("[Session: {}] Fallback TTS also failed: {}", sessionId, e.getMessage());
                            }
                        }

                        if (!audioSentByFallback) {
                            if (totalSize > 0 && session.isOpen()) {
                                byte[] mergedPcm = new byte[totalSize];
                                int offset = 0;
                                for (byte[] chunk : pcmChunks) {
                                    System.arraycopy(chunk, 0, mergedPcm, offset, chunk.length);
                                    offset += chunk.length;
                                }
                                byte[] wavAudio = convertPcmToWav(mergedPcm);
                                log.info("[Session: {}] Sending merged audio - {} sentences, WAV size: {} bytes",
                                        sessionId, pcmChunks.size(), wavAudio.length);
                                sendAudio(session, wavAudio, aiReply);
                            } else {
                                log.error("[Session: {}] All TTS calls returned empty audio", sessionId);
                                incrementCounter("app.voice.interview.tts.empty_audio", "status", "empty");
                            }
                        }
                    }
                } else {
                    aiReply = voiceInterviewDialogueService.chat(userText, sessionEntity, conversationHistory);
                    recordTimerSinceNanos("app.voice.interview.llm.duration", llmStartNanos, "status", "success");
                    incrementCounter("app.voice.interview.llm.calls", "status", "success", "streaming", "false");
                    log.info("LLM response for session {}: replyLength={}", sessionId, aiReply.length());

                    if (!session.isOpen()) {
                        log.warn("WebSocket closed during LLM processing, discarding response for session {}", sessionId);
                        return;
                    }

                    sendSubtitle(session, userText, true);
                    sendTextMessage(session, aiReply, true);
                    saveMessage(sessionId, userText, aiReply);

                    long ttsStartNanos = System.nanoTime();
                    log.info("[Session: {}] Starting TTS synthesis for text (length: {})",
                            sessionId, aiReply.length());
                    byte[] aiAudio = synthesizePcmSafely(speechRoute, aiReply);
                    recordTimerSinceNanos("app.voice.interview.tts.duration", ttsStartNanos, "status", "success");

                    if (!session.isOpen()) {
                        return;
                    }

                    if (aiAudio == null || aiAudio.length == 0) {
                        log.error("[Session: {}] TTS returned empty audio", sessionId);
                        incrementCounter("app.voice.interview.tts.empty_audio", "status", "empty");
                    } else {
                        byte[] wavAudio = convertPcmToWav(aiAudio);
                        sendAudio(session, wavAudio, aiReply);
                    }
                }

                state.setAccumulatedText("");
                recordTimerSinceNanos("app.voice.interview.turn.duration", turnStartNanos, "status", "success");
                incrementCounter("app.voice.interview.turn.completed", "status", "success");

            });
        } catch (Exception e) {
            log.error("Error triggering LLM response for session {}", sessionId, e);
            recordTimerSinceNanos("app.voice.interview.turn.duration", turnStartNanos, "status", "failure");
            incrementCounter("app.voice.interview.turn.completed", "status", "failure");
            incrementCounter("app.voice.interview.errors", "stage", "turn");
            if (session.isOpen()) {
                sendError(session, "AI响应失败: " + e.getMessage());
            }
        } finally {
            state.aiSpeaking.set(false);
            state.aiSpeakEndAt.set(System.currentTimeMillis() + AI_SPEAK_COOLDOWN_MS);
        }
    }

    /**
     * Convert exception to user-friendly error message
     */
    private String getErrorMessage(Exception e) {
        Throwable cause = e.getCause();

        // Check for specific Aliyun errors
        if (cause != null) {
            String message = cause.getMessage();
            if (message != null) {
                if (message.contains("403") || message.contains("ACCESS_DENIED")) {
                    return "阿里云语音服务认证失败：AccessKey 无效或已过期。请在 .env 文件中配置正确的 ALIYUN_ACCESS_KEY";
                }
                if (message.contains("timeout") || message.contains("channel inactive")) {
                    return "阿里云语音服务连接超时。请检查网络连接或稍后重试";
                }
            }
        }

        // Default error message
        return "语音处理失败：" + e.getMessage();
    }

    /**
     * Handle control message (end_interview, start_phase)
     */
    private void handleControl(String sessionId, WebSocketControlMessage control) {
        log.info("Control message for session {}: action={}, phase={}",
                sessionId, control.getAction(), control.getPhase());

        switch (control.getAction()) {
            case "submit":
                if (control.getData() != null) {
                    Object textObj = control.getData().get("text");
                    if (textObj instanceof String text && !text.isBlank()) {
                        SessionState state = sessionStates.get(sessionId);
                        if (state != null) {
                            state.setMergeBufferDirectly(text);
                        }
                    }
                }
                flushMergedUtteranceToLlm(sessionId);
                break;
            case "end_interview":
                interviewService.endSession(sessionId);
                break;
            case "start_phase":
                interviewService.startPhase(sessionId, control.getPhase());
                break;
        }
    }

    private void sendSubtitle(WebSocketSession session, String text, boolean isFinal) {
        WebSocketSubtitleMessage subtitle = WebSocketSubtitleMessage.builder()
                .type("subtitle")
                .text(text)
                .isFinal(isFinal)
                .build();
        sendMessage(session, toJson(subtitle));
    }

    private void sendAudio(WebSocketSession session, byte[] audio, String text) {
        if (!session.isOpen()) {
            return;
        }
        String base64Audio = Base64.getEncoder().encodeToString(audio);
        log.info("Sending audio to frontend - WAV size: {} bytes, Base64 length: {}",
                audio.length, base64Audio.length());
        sendMessage(session, toJson(Map.of(
                "type", "audio",
                "data", base64Audio,
                "text", text
        )));
    }

    private void sendTextMessage(WebSocketSession session, String text, boolean isFinal) {
        sendMessage(session, toJson(Map.of(
                "type", "text",
                "content", text,
                "final", isFinal
        )));
    }

    private void sendError(WebSocketSession session, String error) {
        sendMessage(session, toJson(Map.of("type", "error", "message", error)));
    }

    private void sendAsrReady(WebSocketSession session) {
        sendAsrStatus(session, "asr_ready", "语音识别已就绪");
    }

    private void sendAsrStatus(WebSocketSession session, String action, String message) {
        if (session == null || !session.isOpen()) {
            return;
        }
        sendMessage(session, toJson(Map.of(
                "type", "control",
                "action", action,
                "message", message,
                "timestamp", System.currentTimeMillis()
        )));
    }

    private void sendAudioChunk(WebSocketSession session, byte[] wavAudio, int index, boolean isLast) {
        if (!session.isOpen()) {
            return;
        }
        String base64Audio = Base64.getEncoder().encodeToString(wavAudio);
        sendMessage(session, toJson(Map.of(
                "type", "audio_chunk",
                "data", base64Audio,
                "index", index,
                "isLast", isLast
        )));
        log.debug("[Session] Sent audio chunk index={}, isLast={}, size={} bytes", index, isLast, wavAudio.length);
    }

    private void sendAudioComplete(WebSocketSession session) {
        if (session == null || !session.isOpen()) {
            return;
        }
        sendMessage(session, toJson(Map.of(
                "type", "control",
                "action", "audio_complete",
                "message", "面试官语音播放完成",
                "timestamp", System.currentTimeMillis()
        )));
    }

    private void recordTimerSinceNanos(String metricName, long startNanos, String... tags) {
        MeterRegistry registry = getRegistry();
        if (registry == null) {
            return;
        }
        long elapsed = Math.max(0, System.nanoTime() - startNanos);
        registry.timer(metricName, tags).record(elapsed, TimeUnit.NANOSECONDS);
    }

    private void recordTimerMillis(String metricName, long millis, String... tags) {
        MeterRegistry registry = getRegistry();
        if (registry == null) {
            return;
        }
        registry.timer(metricName, tags).record(Math.max(0, millis), TimeUnit.MILLISECONDS);
    }

    private void incrementCounter(String metricName, String... tags) {
        MeterRegistry registry = getRegistry();
        if (registry == null) {
            return;
        }
        registry.counter(metricName, tags).increment();
    }

    private MeterRegistry getRegistry() {
        return meterRegistryProvider.getIfAvailable();
    }

    /**
     * Scheduled task to check for pause warnings and timeouts
     * Runs every 30 seconds
     * 定时任务：检查暂停警告和超时
     */
    @Scheduled(fixedRate = 30000)
    public void checkPauseTimeout() {
        long now = System.currentTimeMillis();

        lastActivityTime.forEach((sessionId, lastTime) -> {
            long elapsed = now - lastTime;

            // Send warning at 4:30
            if (elapsed > WARNING_TIME_MS && elapsed < PAUSE_TIMEOUT_MS) {
                sendPauseWarning(sessionId);
            }
            // Timeout at 5:00
            else if (elapsed >= PAUSE_TIMEOUT_MS) {
                log.warn("Session {} inactive for {} minutes, pausing",
                        sessionId, PAUSE_TIMEOUT_MS / 60000);
                handlePauseTimeout(sessionId);
            }
        });
    }

    @Scheduled(fixedRate = 60_000)
    public void cleanupStaleSessions() {
        try {
            int cleaned = interviewService.cleanupStaleSessions();
            if (cleaned > 0) {
                log.info("Stale session cleanup: {} sessions cleaned", cleaned);
            }
        } catch (Exception e) {
            log.error("Error during stale session cleanup", e);
        }
    }

    /**
     * Send pause warning notification
     * 发送暂停警告通知
     */
    private void sendPauseWarning(String sessionId) {
        WebSocketSession session = sessions.get(sessionId);
        if (session != null && session.isOpen()) {
            sendMessage(session, toJson(Map.of(
                    "type", "control",
                    "action", "pause_timeout_warning",
                    "message", "会话将在30秒后暂停，请继续说话或点击继续",
                    "timestamp", System.currentTimeMillis()
            )));
        }
    }

    /**
     * Handle pause timeout - save state and disconnect
     * 处理暂停超时 - 保存状态并断开连接
     */
    private void handlePauseTimeout(String sessionId) {
        WebSocketSession session = sessions.get(sessionId);

        try {
            if (session != null && session.isOpen()) {
                sendMessage(session, toJson(Map.of(
                        "type", "control",
                        "action", "pause_timeout",
                        "message", "会话因超时已暂停,可在历史记录中恢复",
                        "timestamp", System.currentTimeMillis()
                )));
            }

            // 2. Save session state to database
            interviewService.pauseSession(sessionId, "timeout");

            // 3. Close WebSocket connection
            if (session != null && session.isOpen()) {
                session.close(CloseStatus.GOING_AWAY);
            }

            // 4. Cleanup - Stop ASR session to prevent resource leak
            speechGateway.stopAsr(sessionId);
            sessions.remove(sessionId);
            sessionStates.remove(sessionId);
            lastActivityTime.remove(sessionId);

            log.info("Session {} paused due to timeout", sessionId);

        } catch (Exception e) {
            log.error("Error handling pause timeout for session {}", sessionId, e);
        }
    }

    /**
     * Extract session ID from WebSocket URI path
     * Path format: /ws/voice-interview/{sessionId}
     */
    private String extractSessionId(WebSocketSession session) {
        URI uri = session.getUri();
        String path = null;
        if (uri != null) {
            path = uri.getPath();
        }
        return path.substring(path.lastIndexOf('/') + 1);
    }

    /**
     * Get chat history for session.
     * 加载对话历史并进行上下文压缩（滑动窗口 + 可选增量摘要），再格式化为文本行。
     * 当 contextCompression.enabled=false 时行为与改前完全一致（返回全量格式化轮次）。
     */
    private List<String> getHistory(String sessionId, String llmProvider) {
        try {
            List<String> history = voiceHistoryLoader.loadHistory(sessionId, llmProvider);
            log.debug("Loaded {} compressed history entries for session {}", history.size(), sessionId);
            return history;
        } catch (Exception e) {
            log.error("Error loading conversation history for session {}", sessionId, e);
            return new ArrayList<>();
        }
    }

    /**
     * Get session entity from database
     */
    private VoiceInterviewSession getSessionEntity(String sessionId) {
        try {
            Long sessionIdLong = Long.parseLong(sessionId);
            return interviewService.getSession(sessionIdLong);
        } catch (NumberFormatException e) {
            log.error("Invalid session ID format: {}", sessionId);
            return null;
        }
    }

    /**
     * Save message to database
     */
    private void saveMessage(String sessionId, String userText, String aiText) {
        try {
            interviewService.saveMessage(sessionId, userText, aiText);
            log.debug("Message saved to database for session: {}", sessionId);
        } catch (Exception e) {
            log.error("Error saving message for session {}", sessionId, e);
        }
    }

    /**
     * Convert PCM audio to WAV format
     * Adds 44-byte WAV header to PCM data for browser playback
     *
     * @param pcmData Raw PCM audio data (24kHz, 16-bit, mono)
     * @return WAV formatted audio data
     */
    private byte[] convertPcmToWav(byte[] pcmData) {
        // Use 24000Hz for Qwen TTS Realtime API
        int sampleRate = 24000;
        int bitsPerSample = 16;
        int numChannels = 1;
        int byteRate = sampleRate * numChannels * bitsPerSample / 8;
        int blockAlign = numChannels * bitsPerSample / 8;
        int dataSize = pcmData.length;
        int fileSize = dataSize + 36;

        byte[] wavData = new byte[dataSize + 44];

        // Write WAV header directly to avoid stream allocation overhead
        int pos = 0;

        // RIFF header
        wavData[pos++] = 'R';
        wavData[pos++] = 'I';
        wavData[pos++] = 'F';
        wavData[pos++] = 'F';
        writeIntLE(wavData, pos, fileSize);
        pos += 4;
        wavData[pos++] = 'W';
        wavData[pos++] = 'A';
        wavData[pos++] = 'V';
        wavData[pos++] = 'E';

        // fmt chunk
        wavData[pos++] = 'f';
        wavData[pos++] = 'm';
        wavData[pos++] = 't';
        wavData[pos++] = ' ';
        writeIntLE(wavData, pos, 16);
        pos += 4; // Chunk size
        writeShortLE(wavData, pos, (short) 1);
        pos += 2; // Audio format (1 = PCM)
        writeShortLE(wavData, pos, (short) numChannels);
        pos += 2;
        writeIntLE(wavData, pos, sampleRate);
        pos += 4;
        writeIntLE(wavData, pos, byteRate);
        pos += 4;
        writeShortLE(wavData, pos, (short) blockAlign);
        pos += 2;
        writeShortLE(wavData, pos, (short) bitsPerSample);
        pos += 2;

        // data chunk
        wavData[pos++] = 'd';
        wavData[pos++] = 'a';
        wavData[pos++] = 't';
        wavData[pos++] = 'a';
        writeIntLE(wavData, pos, dataSize);
        pos += 4;

        // Copy PCM data
        System.arraycopy(pcmData, 0, wavData, 44, pcmData.length);

        return wavData;
    }

    /**
     * Internal class to hold session state
     */
    @Getter
    private static class SessionState {
        private final AtomicReference<String> accumulatedText = new AtomicReference<>("");
        private final AtomicBoolean processing = new AtomicBoolean(false);
        /**
         * AI 正在播放 TTS 音频，期间丢弃麦克风回声
         */
        private final AtomicBoolean aiSpeaking = new AtomicBoolean(false);
        /**
         * AI 音频播放结束后，额外等待这段时间再接受用户音频（ms），防止回声尾音
         */
        private final AtomicLong aiSpeakEndAt = new AtomicLong(0);
        /**
         * 多段 STT completed 拼接，防抖后再送 LLM
         */
        private final AtomicReference<String> mergeBuffer = new AtomicReference<>("");
        /**
         * mergeBuffer 开始计时点，用于”最长等待补充”判定
         */
        private final AtomicLong mergeStartedAt = new AtomicLong(0);
        /**
         * 最近一次 STT 活动时间（partial/final）
         */
        private final AtomicLong lastSttActivityAt = new AtomicLong(System.currentTimeMillis());
        /**
         * 当前正在执行 LLM+TTS 管线的虚拟线程，断连时可中断
         */
        private volatile Thread processingThread = null;

        private static String joinSegments(String previous, String next) {
            String trimmedPrevious = previous.trim();
            String trimmedNext = next.trim();
            if (trimmedNext.equals(trimmedPrevious) || trimmedNext.startsWith(trimmedPrevious)) {
                return trimmedNext;
            }
            if (trimmedPrevious.endsWith(trimmedNext)) {
                return trimmedPrevious;
            }
            if (trimmedPrevious.endsWith("。") || trimmedPrevious.endsWith("！")
                    || trimmedPrevious.endsWith("？") || trimmedPrevious.endsWith(".")
                    || trimmedPrevious.endsWith("!") || trimmedPrevious.endsWith("?")) {
                return trimmedPrevious + " " + trimmedNext;
            }
            return trimmedPrevious + "，" + trimmedNext;
        }

        void appendFinalSttSegment(String segment) {
            String s = segment == null ? "" : segment.trim();
            if (s.isEmpty()) {
                return;
            }
            mergeBuffer.updateAndGet(prev -> {
                if (prev == null || prev.isEmpty()) {
                    mergeStartedAt.set(System.currentTimeMillis());
                    return s;
                }
                return joinSegments(prev, s);
            });
            markSttActivity();
        }

        String getMergeBufferPreview() {
            String s = mergeBuffer.get();
            return s == null ? "" : s;
        }

        void setMergeBufferDirectly(String text) {
            String s = text == null ? "" : text.trim();
            if (s.isEmpty()) {
                return;
            }
            mergeBuffer.set(s);
            if (mergeStartedAt.get() == 0) {
                mergeStartedAt.set(System.currentTimeMillis());
            }
        }

        String getMergeBufferPreviewWithPartial(String partial) {
            String current = partial == null ? "" : partial.trim();
            if (current.isEmpty()) {
                return getMergeBufferPreview();
            }

            String confirmed = getMergeBufferPreview();
            if (confirmed.isBlank()) {
                return current;
            }
            return joinSegments(confirmed, current);
        }

        String takeMergeBufferAndClear() {
            mergeStartedAt.set(0);
            return mergeBuffer.getAndSet("");
        }

        void markSttActivity() {
            lastSttActivityAt.set(System.currentTimeMillis());
        }

        long getMergeStartedAt() {
            long value = mergeStartedAt.get();
            return value > 0 ? value : System.currentTimeMillis();
        }

        String getAccumulatedText() {
            return accumulatedText.get();
        }

        void setAccumulatedText(String text) {
            accumulatedText.set(text);
        }

        AtomicBoolean isProcessing() {
            return processing;
        }

        void setProcessingThread(Thread t) {
            this.processingThread = t;
        }

        boolean isAiSpeakingOrCooldown() {
            if (aiSpeaking.get()) {
                return true;
            }
            // AI 播放结束后的冷却期（默认 800ms），防止扬声器尾音被录入
            return System.currentTimeMillis() < aiSpeakEndAt.get();
        }
    }

    private class OrderedTtsChunkEmitter {

        private final String sessionId;
        private final WebSocketSession session;
        private final AiSpeechRouteRequest speechRoute;
        private final Semaphore ttsSemaphore;
        private final long ttsTimeoutSec;
        private final Map<Integer, CompletableFuture<byte[]>> futures = new ConcurrentHashMap<>();
        private final AtomicInteger nextIndex = new AtomicInteger();
        private final AtomicInteger emittedChunks = new AtomicInteger();
        private final Object lock = new Object();
        private final CompletableFuture<Integer> completion;
        private volatile int totalChunks = -1;

        OrderedTtsChunkEmitter(
                String sessionId,
                WebSocketSession session,
                AiSpeechRouteRequest speechRoute,
                Semaphore ttsSemaphore,
                long ttsTimeoutSec
        ) {
            this.sessionId = sessionId;
            this.session = session;
            this.speechRoute = speechRoute;
            this.ttsSemaphore = ttsSemaphore;
            this.ttsTimeoutSec = ttsTimeoutSec;
            this.completion = CompletableFuture.supplyAsync(this::drainChunks, voicePipelineExecutor);
        }

        void submit(String sentence) {
            int index = nextIndex.getAndIncrement();
            ttsSemaphore.acquireUninterruptibly();
            CompletableFuture<byte[]> future = CompletableFuture.supplyAsync(() -> {
                try {
                    return synthesizePcmSafely(speechRoute, sentence);
                } finally {
                    ttsSemaphore.release();
                }
            }, voicePipelineExecutor);

            futures.put(index, future);
            synchronized (lock) {
                lock.notifyAll();
            }
        }

        void finish() {
            synchronized (lock) {
                totalChunks = nextIndex.get();
                lock.notifyAll();
            }
        }

        int awaitCompletion() {
            long timeoutSec = Math.max(ttsTimeoutSec + 2, (ttsTimeoutSec + 1) * Math.max(1, nextIndex.get()));
            try {
                return completion.get(timeoutSec, TimeUnit.SECONDS);
            } catch (Exception e) {
                log.warn("[Session: {}] Streaming TTS chunk emitter did not finish cleanly: {}",
                        sessionId, e.getMessage());
                completion.cancel(true);
                int emitted = emittedChunks.get();
                if (emitted > 0) {
                    sendAudioComplete(session);
                }
                return emitted;
            }
        }

        private int drainChunks() {
            int index = 0;
            try {
                while (true) {
                    CompletableFuture<byte[]> future = waitForFuture(index);
                    if (future == null) {
                        int emitted = emittedChunks.get();
                        if (emitted > 0) {
                            sendAudioComplete(session);
                        }
                        return emitted;
                    }

                    try {
                        byte[] pcm = future.get(ttsTimeoutSec, TimeUnit.SECONDS);
                        if (pcm != null && pcm.length > 0 && session.isOpen()) {
                            sendAudioChunk(session, convertPcmToWav(pcm), index, false);
                            emittedChunks.incrementAndGet();
                        }
                    } catch (Exception e) {
                        future.cancel(true);
                        log.warn("[Session: {}] Streaming TTS chunk {} failed", sessionId, index, e);
                    } finally {
                        futures.remove(index);
                        index++;
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                log.warn("[Session: {}] Streaming TTS chunk emitter interrupted", sessionId);
                int emitted = emittedChunks.get();
                if (emitted > 0) {
                    sendAudioComplete(session);
                }
                return emitted;
            }
        }

        private CompletableFuture<byte[]> waitForFuture(int index) throws InterruptedException {
            synchronized (lock) {
                while (!futures.containsKey(index)) {
                    if (totalChunks >= 0 && index >= totalChunks) {
                        return null;
                    }
                    lock.wait(100);
                }
                return futures.get(index);
            }
        }
    }
}
