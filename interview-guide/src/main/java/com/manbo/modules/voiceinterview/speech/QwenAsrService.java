package com.manbo.modules.voiceinterview.speech;

import com.alibaba.dashscope.audio.omni.*;
import com.google.gson.JsonObject;
import com.manbo.modules.voiceinterview.config.VoiceInterviewProperties;
import jakarta.annotation.PreDestroy;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.Base64;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Qwen3 Realtime ASR Service
 * <p>
 * Provides real-time speech recognition using Alibaba Cloud DashScope's qwen3-asr-flash-realtime model.
 * This service manages WebSocket connections for multiple concurrent sessions and handles
 * audio transcription with server-side Voice Activity Detection (VAD).
 * <p>
 * Key Features:
 * - Multi-session management with thread-safe concurrent map
 * - Server-side VAD with 400ms silence duration for automatic sentence detection
 * - Callback-based result handling for real-time transcription updates
 * - Automatic resource cleanup on session termination
 * <p>
 * Configuration:
 * - Model: qwen3-asr-flash-realtime
 * - Audio format: PCM, 16kHz sample rate
 * - Language: Chinese (zh)
 * - VAD: Enabled with server_vad type
 *
 * @see OmniRealtimeConversation
 * @see OmniRealtimeCallback
 */
@Slf4j
@Service
public class QwenAsrService {

    private final JsonMapper jsonMapper;

    /**
     * Active ASR sessions map.
     * Key: session ID (user-provided identifier)
     * Value: AsrSession containing the OmniRealtimeConversation instance and callbacks
     */
    private final Map<String, AsrSession> sessions = new ConcurrentHashMap<>();
    /**
     * 防止同一 interview sessionId 上并发 stop/start；并在重连时与 {@link #sessionLocks} 配合
     */
    private final ConcurrentHashMap<String, Object> sessionLocks = new ConcurrentHashMap<>();
    // Runtime configuration values (loaded from VoiceInterviewProperties; setters kept for tests)
    private String url;
    private String model;
    private String apiKey;
    private String language;
    private String format;
    private Integer sampleRate;
    private Boolean enableTurnDetection;
    private String turnDetectionType;
    private Float turnDetectionThreshold;
    private Integer turnDetectionSilenceDurationMs;

    public QwenAsrService(VoiceInterviewProperties voiceInterviewProperties, JsonMapper jsonMapper) {
        this.jsonMapper = jsonMapper;
        applyAsrConfig(voiceInterviewProperties.getQwen().getAsr());
    }

    /**
     * Extract displayable text from ASR JSON events.
     * <p>
     * For {@code conversation.item.input_audio_transcription.text}, the official preview is
     * {@code text} (confirmed prefix) + {@code stash} (draft suffix); either may be empty.
     * </p>
     */
    public static String extractTranscriptPayload(ObjectNode message) {
        if (message.has("transcript") && !message.get("transcript").isNull()) {
            JsonNode el = message.get("transcript");
            if (el.isValueNode()) {
                return el.asString();
            }
        }
        // Real-time partial: text + stash (see Alibaba qwen-asr-realtime server events doc)
        if (message.has("text") || message.has("stash")) {
            String prefix = "";
            String suffix = "";
            if (message.has("text") &&
                    !message.get("text").isNull() &&
                    message.get("text").isValueNode()
            ) {
                prefix = message.get("text").asString();
            }
            if (message.has("stash") &&
                    !message.get("stash").isNull() &&
                    message.get("stash").isValueNode()) {
                suffix = message.get("stash").asString();
            }
            String combined = prefix + suffix;
            if (!combined.isBlank()) {
                return combined;
            }
        }
        if (message.has("delta")) {
            JsonNode d = message.get("delta");
            if (d.isValueNode()) {
                return d.asString();
            }
            if (d.isObject()) {
                ObjectNode o = d.asObject();
                if (o.has("text") && !o.get("text").isNull()) {
                    return o.get("text").asString();
                }
                if (o.has("transcript") && !o.get("transcript").isNull()) {
                    return o.get("transcript").asString();
                }
            }
        }
        if (message.has("item") && message.get("item").isObject()) {
            ObjectNode item = message.get("item").asObject();
            if (item.has("transcript") && !item.get("transcript").isNull()) {
                return item.get("transcript").asString();
            }
        }
        return null;
    }

    public void reload(VoiceInterviewProperties voiceInterviewProperties) {
        applyAsrConfig(voiceInterviewProperties.getQwen().getAsr());
        log.info("QwenAsrService reloaded: model={}, url={}", model, url);
    }

    private void applyAsrConfig(VoiceInterviewProperties.AsrConfig asr) {
        this.url = asr.getUrl();
        this.model = asr.getModel();
        this.apiKey = asr.getApiKey();
        this.language = asr.getLanguage();
        this.format = asr.getFormat();
        this.sampleRate = asr.getSampleRate();
        this.enableTurnDetection = asr.isEnableTurnDetection();
        this.turnDetectionType = asr.getTurnDetectionType();
        this.turnDetectionThreshold = asr.getTurnDetectionThreshold();
        this.turnDetectionSilenceDurationMs = asr.getTurnDetectionSilenceDurationMs();
    }

    private Object lockForSession(String sessionId) {
        return sessionLocks.computeIfAbsent(sessionId, k -> new Object());
    }

    /**
     * 初始化 ASR 服务。
     * 在服务完成构建且所有配置项均已从 VoiceInterviewProperties 加载完毕后，Spring 会自动调用此方法。
     *
     * @throws IllegalStateException 如果未配置 apiKey，则抛出此异常
     */
    @Deprecated
    public void init() {
        // TODO: 未来移除并 通过 app.ai.providers 里面的 ai供应商设置
        if (apiKey == null || apiKey.trim().isEmpty()) {
            throw new IllegalStateException("在初始化 QwenAsrService 之前，必须配置 API key。");
        }
        log.info("QwenAsrService 已初始化，模型：{}，URL：{}", model, url);
    }

    /**
     * Start a new transcription session.
     * <p>
     * This method creates a new WebSocket connection to the DashScope ASR service
     * and sets up callbacks for handling transcription results and errors.
     * <p>
     * The session uses server-side VAD (Voice Activity Detection) to automatically
     * detect sentence boundaries. When speech is detected and transcribed, the
     * onResult callback will be invoked with the transcribed text.
     *
     * @param sessionId Unique identifier for this session
     * @param onFinal   Callback when a sentence/segment is finalized ({@code completed} event)
     * @param onError   Callback invoked when errors occur
     * @throws IllegalStateException if session already exists or service not initialized
     */
    public void startTranscription(String sessionId, Consumer<String> onFinal, Consumer<Throwable> onError) {
        startTranscription(sessionId, onFinal, null, onError);
    }

    /**
     * Same as {@link #startTranscription(String, Consumer, Consumer)} but forwards partial transcripts
     * ({@code conversation.item.input_audio_transcription.text}) for live subtitles.
     *
     * @param onPartial May be null if partials are not needed
     */
    public void startTranscription(
            String sessionId,
            Consumer<String> onFinal,
            Consumer<String> onPartial,
            Consumer<Throwable> onError) {
        startTranscription(sessionId, onFinal, onPartial, null, onError);
    }

    public void startTranscription(
            String sessionId,
            Consumer<String> onFinal,
            Consumer<String> onPartial,
            Runnable onReady,
            Consumer<Throwable> onError) {
        synchronized (lockForSession(sessionId)) {
            startTranscriptionLocked(sessionId, onFinal, onPartial, onReady, onError);
        }
    }

    /**
     * 停止旧连接并重新建立（用于 ASR WebSocket 被服务端关闭后恢复识别）。
     */
    public void restartTranscription(
            String sessionId,
            Consumer<String> onFinal,
            Consumer<String> onPartial,
            Consumer<Throwable> onError) {
        restartTranscription(sessionId, onFinal, onPartial, null, onError);
    }

    public void restartTranscription(
            String sessionId,
            Consumer<String> onFinal,
            Consumer<String> onPartial,
            Runnable onReady,
            Consumer<Throwable> onError) {
        synchronized (lockForSession(sessionId)) {
            log.info("[Session: {}] Restarting DashScope ASR (stop + start)", sessionId);
            stopTranscription(sessionId);
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            startTranscriptionLocked(sessionId, onFinal, onPartial, onReady, onError);

            // Verify reconnection succeeded
            for (int attempt = 0; attempt < 10; attempt++) {
                try {
                    Thread.sleep(100);
                    AsrSession newSession = sessions.get(sessionId);
                    if (newSession != null && newSession.isReady()) {
                        log.info("[Session: {}] ASR reconnection verified successfully", sessionId);
                        return;
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    log.warn("[Session: {}] ASR reconnection verification interrupted", sessionId);
                    return;
                }
            }

            log.warn("[Session: {}] ASR reconnection may not be fully ready after 1 second", sessionId);
        }
    }

    private void startTranscriptionLocked(
            String sessionId,
            Consumer<String> onFinal,
            Consumer<String> onPartial,
            Runnable onReady,
            Consumer<Throwable> onError) {
        if (sessions.containsKey(sessionId)) {
            throw new IllegalStateException("Session already exists: " + sessionId);
        }

        try {
            // Build OmniRealtimeParam with connection settings
            OmniRealtimeParam param = OmniRealtimeParam.builder()
                    .model(model)
                    .url(url)
                    .apikey(apiKey)
                    .build();

            final AtomicReference<OmniRealtimeConversation> conversationRef = new AtomicReference<>();

            // Create callback handler for WebSocket events
            OmniRealtimeCallback callback = new OmniRealtimeCallback() {
                @Override
                public void onOpen() {
                    log.debug("[Session: {}] WebSocket connection established", sessionId);
                }

                @Override
                public void onEvent(JsonObject message) {
                    // TODO: 感觉转换不太好
                    String jsonString = message.toString();
                    ObjectNode m = jsonMapper.readTree(jsonString).asObject();

                    handleServerEvent(sessionId, m, onFinal, onPartial, onError);
                }

                @Override
                public void onClose(int code, String reason) {
                    OmniRealtimeConversation closed = conversationRef.get();
                    log.warn("[Session: {}] DashScope ASR WebSocket closed - code: {}, reason: {}",
                            sessionId, code, reason);
                    // 仅移除与本次连接对应的会话，避免重连后旧 onClose 误删新连接（典型「第三轮起无声」根因）
                    sessions.compute(sessionId, (id, existing) -> {
                        if (existing != null && closed != null && existing.getConversation() == closed) {
                            return null;
                        }
                        return existing;
                    });
                }
            };

            // Create OmniRealtimeConversation instance
            OmniRealtimeConversation conversation = new OmniRealtimeConversation(param, callback);
            conversationRef.set(conversation);
            AsrSession asrSession = new AsrSession(conversation, onFinal, onPartial, onError);

            // Store session in map BEFORE connecting to ensure hasActiveSession() returns true
            sessions.put(sessionId, asrSession);

            // Connect to server asynchronously (non-blocking)
            Thread connectionThread = new Thread(() -> {
                try {
                    conversation.connect();

                    // Configure session with transcription parameters
                    OmniRealtimeTranscriptionParam transcriptionParam = new OmniRealtimeTranscriptionParam();
                    transcriptionParam.setLanguage(language);
                    transcriptionParam.setInputSampleRate(sampleRate);
                    transcriptionParam.setInputAudioFormat(format);

                    OmniRealtimeConfig config = OmniRealtimeConfig.builder()
                            .modalities(Collections.singletonList(OmniRealtimeModality.TEXT))
                            .enableTurnDetection(enableTurnDetection)
                            .turnDetectionType(turnDetectionType)
                            .turnDetectionThreshold(turnDetectionThreshold)
                            .turnDetectionSilenceDurationMs(turnDetectionSilenceDurationMs)
                            .transcriptionConfig(transcriptionParam)
                            .build();

                    // Update session with configuration
                    conversation.updateSession(config);
                    if (sessions.get(sessionId) != asrSession) {
                        log.debug("[Session: {}] Ignoring stale ASR connection ready callback", sessionId);
                        return;
                    }
                    asrSession.markReady();
                    if (onReady != null) {
                        onReady.run();
                    }

                    log.info("[Session: {}] Transcription session started successfully", sessionId);

                } catch (Exception e) {
                    log.error("[Session: {}] Failed to establish connection", sessionId, e);
                    sessions.compute(sessionId, (id, existing) -> {
                        if (existing != null && existing.getConversation() == conversation) {
                            return null;
                        }
                        return existing;
                    });
                    onError.accept(e);
                }
            }, "ASR-Connection-" + sessionId);
            connectionThread.setDaemon(true);
            connectionThread.start();

        } catch (Exception e) {
            String errorMsg = "Failed to create transcription session: " + sessionId;
            log.error(errorMsg, e);
            sessions.remove(sessionId);
            onError.accept(new IllegalStateException(errorMsg, e));
            throw new IllegalStateException(errorMsg, e);
        }
    }

    /**
     * Send audio data to the ASR service for transcription.
     * <p>
     * The audio data should be in PCM format at 16kHz sample rate.
     * The data is Base64-encoded before being sent to the DashScope service.
     * <p>
     * With server-side VAD enabled, the service will automatically detect
     * speech segments and trigger transcription when silence is detected.
     *
     * @param sessionId Session identifier
     * @param audioData Raw PCM audio bytes
     * @throws IllegalStateException if session does not exist
     */
    public void sendAudio(String sessionId, byte[] audioData) {
        AsrSession session = sessions.get(sessionId);
        if (session == null) {
            throw new IllegalStateException("No active session found: " + sessionId);
        }

        try {
            if (!session.awaitReady(1200)) {
                throw new IllegalStateException("ASR session not ready: " + sessionId);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("ASR session ready wait interrupted: " + sessionId, e);
        }

        try {
            // Convert audio data to Base64
            String audioBase64 = Base64.getEncoder().encodeToString(audioData);

            // Send to ASR service
            session.getConversation().appendAudio(audioBase64);

            log.trace("[Session: {}] Sent {} bytes of audio data", sessionId, audioData.length);

        } catch (Exception e) {
            log.error("[Session: {}] appendAudio failed (upstream may reconnect)", sessionId, e);
            // 抛出以便 WebSocket 层执行 restartTranscription；不在此重复 onError 避免用户先看到红条再恢复
            throw new IllegalStateException("ASR append failed: " + sessionId, e);
        }
    }

    /**
     * Stop transcription and close the session.
     * <p>
     * This method notifies the ASR service to complete any pending transcription,
     * waits for the final results, and then closes the WebSocket connection.
     *
     * @param sessionId Session identifier
     */
    public void stopTranscription(String sessionId) {
        synchronized (lockForSession(sessionId)) {
            AsrSession session = sessions.remove(sessionId);
            // Clean up the session lock to prevent memory leak
            sessionLocks.remove(sessionId);
            if (session == null) {
                log.warn("[Session: {}] Attempted to stop non-existent session", sessionId);
                return;
            }

            try {
                session.getConversation().endSession();
                log.info("[Session: {}] Transcription session stopped", sessionId);
            } catch (InterruptedException e) {
                log.error("[Session: {}] Thread interrupted while ending session", sessionId, e);
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                log.warn("[Session: {}] Error while ending session (may already be closed): {}", sessionId, e.getMessage());
            }

            try {
                session.getConversation().close();
            } catch (Exception e) {
                log.debug("[Session: {}] Connection already closed: {}", sessionId, e.getMessage());
            }
        }
    }

    /**
     * Check if a session with the given ID is currently active.
     *
     * @param sessionId Session identifier
     * @return true if session exists and is active, false otherwise
     */
    public boolean hasActiveSession(String sessionId) {
        return sessions.containsKey(sessionId);
    }

    public boolean isReady(String sessionId) {
        AsrSession session = sessions.get(sessionId);
        return session != null && session.isReady();
    }

    /**
     * Destroy the service and cleanup all active sessions.
     * <p>
     * This method is called automatically when the Spring container shuts down.
     * It stops all active sessions and releases resources.
     */
    @PreDestroy
    public void destroy() {
        log.info("Destroying QwenAsrService with {} active sessions", sessions.size());

        // Stop all active sessions
        sessions.keySet().forEach(sessionId -> {
            try {
                stopTranscription(sessionId);
            } catch (Exception e) {
                log.error("[Session: {}] Error during cleanup", sessionId, e);
            }
        });

        sessions.clear();
        log.info("QwenAsrService destroyed successfully");
    }

    /**
     * Handle server events from the DashScope ASR service.
     * <p>
     * This method processes various event types:
     * - session.created: Session successfully created
     * - session.updated: Session configuration updated
     * - conversation.item.input_audio_transcription.completed: Final transcription result
     * - conversation.item.input_audio_transcription.text / .delta: Partial transcription (live subtitles)
     * - error: Error occurred
     *
     * @param sessionId Session identifier
     * @param message   JSON event message from server
     * @param onFinal   Callback for finalized segment text
     * @param onPartial Callback for streaming partial text (optional)
     * @param onError   Callback for errors
     */
    private void handleServerEvent(
            String sessionId,
            ObjectNode message,
            Consumer<String> onFinal,
            Consumer<String> onPartial,
            Consumer<Throwable> onError) {
        try {
            String eventType = message.get("type").asString();

            log.trace("[Session: {}] Received event: {}", sessionId, eventType);

            switch (eventType) {
                case "session.created":
                    log.debug("[Session: {}] Session created on server", sessionId);
                    break;

                case "session.updated":
                    log.debug("[Session: {}] Session configuration updated", sessionId);
                    break;

                case "conversation.item.input_audio_transcription.completed":
                    // Final transcription result
                    String transcript = message.get("transcript").asString();
                    String language = message.has("language") ?
                            message.get("language").asString() : "unknown";
                    String emotion = message.has("emotion") ?
                            message.get("emotion").asString() : "neutral";

                    log.debug("[Session: {}] Transcription completed - language: {}, emotion: {}, textLength: {}",
                            sessionId, language, emotion, transcript.length());

                    onFinal.accept(transcript);
                    break;

                case "conversation.item.input_audio_transcription.text":
                case "conversation.item.input_audio_transcription.delta":
                    dispatchPartialTranscript(sessionId, message, onPartial);
                    break;

                case "error":
                    // Error event
                    ObjectNode errorObj = message.get("error").asObject();
                    String errorType = errorObj.has("type") ? errorObj.get("type").asString() : "unknown";
                    String errorCode = errorObj.has("code") ? errorObj.get("code").asString() : "unknown";

                    String fullErrorMessage = String.format("ASR Error [%s/%s]: external-error",
                            errorType, errorCode);
                    log.error("[Session: {}] {}", sessionId, fullErrorMessage);

                    onError.accept(new IllegalStateException(fullErrorMessage));
                    break;

                case "session.finished":
                    log.debug("[Session: {}] Session finished on server", sessionId);
                    break;

                case "conversation.item.input_audio_transcription.failed":
                    log.error("[Session: {}] ASR transcription failed (single utterance)", sessionId);
                    break;

                default:
                    if (eventType.contains("transcription")) {
                        log.debug("[Session: {}] Unhandled transcription-related event: type={}", sessionId, eventType);
                    } else {
                        log.trace("[Session: {}] Unhandled event type: {}", sessionId, eventType);
                    }
            }

        } catch (Exception e) {
            log.error("[Session: {}] Error processing server event", sessionId, e);
            onError.accept(e);
        }
    }

    /**
     * Forward partial / streaming ASR text for real-time UI (VAD alone does not imply visible STT).
     */
    private void dispatchPartialTranscript(
            String sessionId, ObjectNode message, Consumer<String> onPartial) {
        if (onPartial == null) {
            log.trace("[Session: {}] Partial transcription received (no consumer)", sessionId);
            return;
        }
        String text = extractTranscriptPayload(message);
        if (text != null && !text.isBlank()) {
            onPartial.accept(text);
        } else {
            log.trace("[Session: {}] Partial ASR event without extractable text", sessionId);
        }
    }

    /**
     * Internal class to hold session data.
     */
    @Getter
    private static class AsrSession {
        private final OmniRealtimeConversation conversation;
        private final Consumer<String> onFinal;
        private final Consumer<String> onPartial;
        private final Consumer<Throwable> onError;
        private final CountDownLatch readyLatch = new CountDownLatch(1);

        AsrSession(
                OmniRealtimeConversation conversation,
                Consumer<String> onFinal,
                Consumer<String> onPartial,
                Consumer<Throwable> onError) {
            this.conversation = conversation;
            this.onFinal = onFinal;
            this.onPartial = onPartial;
            this.onError = onError;
        }

        void markReady() {
            readyLatch.countDown();
        }

        boolean isReady() {
            return readyLatch.getCount() == 0;
        }

        boolean awaitReady(long timeoutMs) throws InterruptedException {
            return readyLatch.await(timeoutMs, TimeUnit.MILLISECONDS);
        }
    }
}
