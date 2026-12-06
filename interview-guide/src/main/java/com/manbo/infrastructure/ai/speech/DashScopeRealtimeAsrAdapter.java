package com.manbo.infrastructure.ai.speech;

import com.alibaba.dashscope.audio.omni.*;
import com.google.gson.JsonObject;
import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.infrastructure.ai.model.AiModelType;
import com.manbo.infrastructure.ai.model.AiProtocol;
import com.manbo.infrastructure.ai.model.ProviderTestResult;
import com.manbo.infrastructure.ai.port.AiModelSnapshot;
import com.manbo.infrastructure.ai.port.AiProviderSnapshot;
import com.manbo.infrastructure.ai.protocol.ModelBuildContext;
import com.manbo.infrastructure.ai.protocol.ProtocolDescriptor;
import com.manbo.infrastructure.ai.runtime.ResolvedAiConfig;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.Base64;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 阿里云百炼 DashScope 实时语音识别（ASR）协议适配器（无配置状态）。
 *
 * <p>策略 Key：{@link AiProtocol#ALIYUN_ASR_REALTIME}。所有连接地址、密钥、模型名与 VAD 参数均从
 * {@link ResolvedAiConfig} 读取，自动接入 {@code AiProtocolRegistry} 与 {@code DefaultAiSpeechGateway}。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DashScopeRealtimeAsrAdapter implements RealtimeAsrProvider {

    private static final String DEFAULT_BASE_URL = "wss://dashscope.aliyuncs.com/api-ws/v1";
    private static final String DEFAULT_ENDPOINT_PATH = "/realtime";
    private static final String DEFAULT_LANGUAGE = "zh";
    private static final String DEFAULT_FORMAT = "pcm";
    private static final int DEFAULT_SAMPLE_RATE = 16000;
    private static final boolean DEFAULT_ENABLE_TURN_DETECTION = true;
    private static final String DEFAULT_TURN_DETECTION_TYPE = "server_vad";
    private static final float DEFAULT_TURN_DETECTION_THRESHOLD = 0.0f;
    private static final int DEFAULT_SILENCE_DURATION_MS = 1000;
    private static final long PROBE_TIMEOUT_MS = 5_000L;

    private static final ProtocolDescriptor DESCRIPTOR = ProtocolDescriptor.builder()
            .protocol(AiProtocol.ALIYUN_ASR_REALTIME.name())
            .displayName("阿里云百炼实时 ASR (WebSocket)")
            .apiKeyRequired(true)
            .defaultBaseUrl(DEFAULT_BASE_URL)
            .defaultEndpointPath(DEFAULT_ENDPOINT_PATH)
            .supportedModelTypes(Set.of(AiModelType.ASR))
            .allowedSchemes(ProtocolDescriptor.WS_SCHEMES)
            .build();

    private final JsonMapper jsonMapper;

    /**
     * 从 DashScope ASR 服务端 JSON 事件中提取可展示的实时转写文本（保留供单测直接覆盖）。
     */
    public static String extractTranscriptPayload(ObjectNode message) {
        if (message == null) {
            return null;
        }
        if (message.has("transcript") && !message.get("transcript").isNull()) {
            JsonNode el = message.get("transcript");
            if (el.isValueNode()) {
                return el.asString();
            }
        }
        // Real-time partial: text + stash (DashScope qwen-asr-realtime)
        if (message.has("text") || message.has("stash")) {
            String prefix = (message.has("text") && !message.get("text").isNull() && message.get("text").isValueNode())
                    ? message.get("text").asString() : "";
            String suffix = (message.has("stash") && !message.get("stash").isNull() && message.get("stash").isValueNode())
                    ? message.get("stash").asString() : "";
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

    private static AsrSessionOptions parseOptions(Map<String, Object> params) {
        return new AsrSessionOptions(
                SpeechParamSupport.getStringParam(params, "language", DEFAULT_LANGUAGE),
                SpeechParamSupport.getStringParam(params, "format", DEFAULT_FORMAT),
                SpeechParamSupport.getIntParam(params, "sample_rate", DEFAULT_SAMPLE_RATE),
                SpeechParamSupport.getBooleanParam(params, "enable_turn_detection", DEFAULT_ENABLE_TURN_DETECTION),
                SpeechParamSupport.getStringParam(params, "turn_detection_type", DEFAULT_TURN_DETECTION_TYPE),
                SpeechParamSupport.getFloatParam(params, "turn_detection_threshold", DEFAULT_TURN_DETECTION_THRESHOLD),
                SpeechParamSupport.getIntParam(params, "turn_detection_silence_duration_ms", DEFAULT_SILENCE_DURATION_MS)
        );
    }

    private static OmniRealtimeConfig buildRealtimeConfig(AsrSessionOptions options) {
        OmniRealtimeTranscriptionParam transcriptionParam = new OmniRealtimeTranscriptionParam();
        transcriptionParam.setLanguage(options.language());
        transcriptionParam.setInputSampleRate(options.sampleRate());
        transcriptionParam.setInputAudioFormat(options.format());

        return OmniRealtimeConfig.builder()
                .modalities(Collections.singletonList(OmniRealtimeModality.TEXT))
                .enableTurnDetection(options.enableTurnDetection())
                .turnDetectionType(options.turnDetectionType())
                .turnDetectionThreshold(options.turnDetectionThreshold())
                .turnDetectionSilenceDurationMs(options.turnDetectionSilenceDurationMs())
                .transcriptionConfig(transcriptionParam)
                .build();
    }

    private static String formatAsrError(ObjectNode message) {
        if (!message.has("error") || !message.get("error").isObject()) {
            return "ASR Error [unknown/unknown]: external-error";
        }
        ObjectNode errorObj = message.get("error").asObject();
        String errorType = errorObj.has("type") ? errorObj.get("type").asString() : "unknown";
        String errorCode = errorObj.has("code") ? errorObj.get("code").asString() : "unknown";
        return String.format("ASR Error [%s/%s]: external-error", errorType, errorCode);
    }

    private static void closeConversationQuietly(OmniRealtimeConversation conversation, String sessionId) {
        if (conversation == null) {
            return;
        }
        try {
            conversation.endSession();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.debug("[DashScopeASR][Session: {}] endSession ignored: {}", sessionId, e.getMessage());
        }
        try {
            conversation.close();
        } catch (Exception e) {
            log.debug("[DashScopeASR][Session: {}] close ignored: {}", sessionId, e.getMessage());
        }
    }

    @Override
    public String protocol() {
        return AiProtocol.ALIYUN_ASR_REALTIME.name();
    }

    @Override
    public ProtocolDescriptor descriptor() {
        return DESCRIPTOR;
    }

    @Override
    public void validateProvider(AiProviderSnapshot provider) {
        if (provider != null) {
            SpeechParamSupport.validateDashScopeEndpoint(provider.scope(), provider.baseUrl());
        }
    }

    @Override
    public void validateModel(AiProviderSnapshot provider, AiModelSnapshot model) {
        Map<String, Object> params = model.defaultParams();
        Integer sampleRate = SpeechParamSupport.getOptionalIntParam(params, "sample_rate");
        if (sampleRate != null && sampleRate <= 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "ASR 参数 sample_rate 必须为正整数");
        }
        Integer silenceMs = SpeechParamSupport.getOptionalIntParam(params, "turn_detection_silence_duration_ms");
        if (silenceMs != null && silenceMs < 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "ASR 参数 turn_detection_silence_duration_ms 不能为负数");
        }
    }

    @Override
    public AsrSessionHandle openSession(String sessionId, ResolvedAiConfig config, AsrCallbacks callbacks) {
        SpeechParamSupport.validateDashScopeEndpoint(config.scope(), config.baseUrl());
        String wsUrl = SpeechParamSupport.joinWsUrl(config.baseUrl(), config.endpointPath(), DEFAULT_ENDPOINT_PATH);
        String apiKey = SpeechParamSupport.requireApiKey(config.decryptedApiKey(), protocol());
        AsrSessionOptions options = parseOptions(config.mergedParams());

        DashScopeAsrSessionHandle handle = new DashScopeAsrSessionHandle(
                sessionId, wsUrl, config.modelName(), apiKey, options, callbacks, jsonMapper);
        handle.startAsync();
        return handle;
    }

    @Override
    public ProviderTestResult testConnectivity(ResolvedAiConfig config, ModelBuildContext ctx) {
        SpeechParamSupport.validateDashScopeEndpoint(config.scope(), config.baseUrl());
        String wsUrl = SpeechParamSupport.joinWsUrl(config.baseUrl(), config.endpointPath(), DEFAULT_ENDPOINT_PATH);
        if (config.decryptedApiKey() == null || config.decryptedApiKey().isBlank()) {
            return ProviderTestResult.builder()
                    .success(false)
                    .message("连接失败: 未配置 API Key")
                    .model(config.modelName())
                    .build();
        }

        long timeoutMs = Math.min(Math.max(1000L, config.timeoutMs()), PROBE_TIMEOUT_MS);
        CountDownLatch doneLatch = new CountDownLatch(1);
        AtomicReference<Throwable> errorRef = new AtomicReference<>();
        AtomicBoolean connected = new AtomicBoolean(false);

        OmniRealtimeParam param = OmniRealtimeParam.builder()
                .model(config.modelName())
                .url(wsUrl)
                .apikey(config.decryptedApiKey().trim())
                .build();

        OmniRealtimeCallback callback = new OmniRealtimeCallback() {
            @Override
            public void onOpen() {
                log.debug("DashScope ASR probe WebSocket opened: url={}", wsUrl);
            }

            @Override
            public void onEvent(JsonObject message) {
                try {
                    ObjectNode node = jsonMapper.readTree(message.toString()).asObject();
                    if (node.has("type") && "error".equals(node.get("type").asString())) {
                        errorRef.compareAndSet(null, new IllegalStateException(formatAsrError(node)));
                        doneLatch.countDown();
                    }
                } catch (Exception ignored) {
                    // 忽略探活阶段的非错误事件解析异常
                }
            }

            @Override
            public void onClose(int code, String reason) {
                if (!connected.get()) {
                    errorRef.compareAndSet(null, new IllegalStateException(
                            "WebSocket closed before ready (code=" + code + ", reason=" + reason + ")"));
                    doneLatch.countDown();
                }
            }
        };

        OmniRealtimeConversation conversation = new OmniRealtimeConversation(param, callback);
        AsrSessionOptions options = parseOptions(config.mergedParams());

        Thread probeThread = Thread.ofVirtual()
                .name("dashscope-asr-probe")
                .start(() -> {
                    try {
                        conversation.connect();
                        conversation.updateSession(buildRealtimeConfig(options));
                        connected.set(true);
                    } catch (Throwable t) {
                        errorRef.compareAndSet(null, t);
                    } finally {
                        doneLatch.countDown();
                    }
                });

        try {
            boolean finished = doneLatch.await(timeoutMs, TimeUnit.MILLISECONDS);
            if (!finished) {
                return ProviderTestResult.builder()
                        .success(false)
                        .message("连接失败: ASR WebSocket 握手超时 (" + timeoutMs + "ms) on " + wsUrl)
                        .model(config.modelName())
                        .build();
            }
            Throwable error = errorRef.get();
            if (error != null) {
                return ProviderTestResult.builder()
                        .success(false)
                        .message("连接失败: " + error.getMessage())
                        .model(config.modelName())
                        .build();
            }
            log.info("DashScope ASR 探活成功: url={}, model={}", wsUrl, config.modelName());
            return ProviderTestResult.builder()
                    .success(true)
                    .message("ASR WebSocket 握手与会话配置成功")
                    .model(config.modelName())
                    .build();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return ProviderTestResult.builder()
                    .success(false)
                    .message("连接失败: 探活线程被中断")
                    .model(config.modelName())
                    .build();
        } finally {
            if (probeThread.isAlive()) {
                probeThread.interrupt();
            }
            closeConversationQuietly(conversation, "probe");
        }
    }

    private record AsrSessionOptions(
            String language,
            String format,
            int sampleRate,
            boolean enableTurnDetection,
            String turnDetectionType,
            float turnDetectionThreshold,
            int turnDetectionSilenceDurationMs
    ) {
    }

    /**
     * 单条 DashScope ASR 实时连接句柄。
     */
    private static final class DashScopeAsrSessionHandle implements AsrSessionHandle {

        private final String sessionId;
        private final AsrSessionOptions options;
        private final AsrCallbacks callbacks;
        private final JsonMapper jsonMapper;
        private final OmniRealtimeConversation conversation;
        private final CountDownLatch readyLatch = new CountDownLatch(1);
        private final AtomicBoolean closed = new AtomicBoolean(false);
        private final AtomicBoolean closeNotified = new AtomicBoolean(false);

        DashScopeAsrSessionHandle(
                String sessionId,
                String wsUrl,
                String modelName,
                String apiKey,
                AsrSessionOptions options,
                AsrCallbacks callbacks,
                JsonMapper jsonMapper
        ) {
            this.sessionId = sessionId;
            this.options = options;
            this.callbacks = callbacks;
            this.jsonMapper = jsonMapper;

            OmniRealtimeParam param = OmniRealtimeParam.builder()
                    .model(modelName)
                    .url(wsUrl)
                    .apikey(apiKey)
                    .build();

            OmniRealtimeCallback sdkCallback = new OmniRealtimeCallback() {
                @Override
                public void onOpen() {
                    log.debug("[DashScopeASR][Session: {}] WebSocket connection established", sessionId);
                }

                @Override
                public void onEvent(JsonObject message) {
                    handleServerEvent(message);
                }

                @Override
                public void onClose(int code, String reason) {
                    log.warn("[DashScopeASR][Session: {}] WebSocket closed - code: {}, reason: {}",
                            sessionId, code, reason);
                    closed.set(true);
                    notifyClosedOnce();
                }
            };
            this.conversation = new OmniRealtimeConversation(param, sdkCallback);
        }

        void startAsync() {
            Thread connectionThread = new Thread(() -> {
                try {
                    conversation.connect();
                    conversation.updateSession(buildRealtimeConfig(options));
                    if (closed.get()) {
                        log.debug("[DashScopeASR][Session: {}] 会话在建连期间已关闭，放弃就绪回调", sessionId);
                        closeConversationQuietly(conversation, sessionId);
                        return;
                    }
                    readyLatch.countDown();
                    callbacks.emitReady();
                    log.info("[DashScopeASR][Session: {}] Transcription session started successfully", sessionId);
                } catch (Exception e) {
                    log.error("[DashScopeASR][Session: {}] Failed to establish connection", sessionId, e);
                    closed.set(true);
                    notifyClosedOnce();
                    callbacks.emitError(e);
                }
            }, "ASR-Connection-" + sessionId);
            connectionThread.setDaemon(true);
            connectionThread.start();
        }

        @Override
        public boolean isReady() {
            return !closed.get() && readyLatch.getCount() == 0;
        }

        @Override
        public boolean awaitReady(long timeoutMs) throws InterruptedException {
            if (closed.get()) {
                return false;
            }
            return readyLatch.await(timeoutMs, TimeUnit.MILLISECONDS) && !closed.get();
        }

        @Override
        public void sendAudio(byte[] pcmData) {
            if (closed.get()) {
                throw new IllegalStateException("ASR session already closed: " + sessionId);
            }
            try {
                String audioBase64 = Base64.getEncoder().encodeToString(pcmData);
                conversation.appendAudio(audioBase64);
                log.trace("[DashScopeASR][Session: {}] Sent {} bytes of audio data", sessionId, pcmData.length);
            } catch (Exception e) {
                log.error("[DashScopeASR][Session: {}] appendAudio failed (upstream may reconnect)", sessionId, e);
                // 抛出供 WebSocket 层触发 restartAsr，不在此重复 emitError
                throw new IllegalStateException("ASR append failed: " + sessionId, e);
            }
        }

        @Override
        public void close() {
            if (!closed.compareAndSet(false, true)) {
                return;
            }
            closeConversationQuietly(conversation, sessionId);
            notifyClosedOnce();
        }

        private void notifyClosedOnce() {
            if (closeNotified.compareAndSet(false, true)) {
                callbacks.emitClosed();
            }
        }

        private void handleServerEvent(JsonObject rawMessage) {
            if (closed.get()) {
                return;
            }
            try {
                ObjectNode message = jsonMapper.readTree(rawMessage.toString()).asObject();
                String eventType = message.has("type") ? message.get("type").asString() : "";
                log.trace("[DashScopeASR][Session: {}] Received event: {}", sessionId, eventType);

                switch (eventType) {
                    case "session.created" ->
                            log.debug("[DashScopeASR][Session: {}] Session created on server", sessionId);
                    case "session.updated" ->
                            log.debug("[DashScopeASR][Session: {}] Session configuration updated", sessionId);
                    case "conversation.item.input_audio_transcription.completed" -> {
                        String transcript = message.has("transcript") && !message.get("transcript").isNull()
                                ? message.get("transcript").asString() : "";
                        String language = message.has("language") ? message.get("language").asString() : "unknown";
                        String emotion = message.has("emotion") ? message.get("emotion").asString() : "neutral";
                        log.debug("[DashScopeASR][Session: {}] Transcription completed - language={}, emotion={}, len={}",
                                sessionId, language, emotion, transcript.length());
                        callbacks.emitFinal(transcript);
                    }
                    case "conversation.item.input_audio_transcription.text",
                         "conversation.item.input_audio_transcription.delta" -> {
                        String text = extractTranscriptPayload(message);
                        if (text != null && !text.isBlank()) {
                            callbacks.emitPartial(text);
                        }
                    }
                    case "error" -> {
                        String fullErrorMessage = formatAsrError(message);
                        log.error("[DashScopeASR][Session: {}] {}", sessionId, fullErrorMessage);
                        callbacks.emitError(new IllegalStateException(fullErrorMessage));
                    }
                    case "session.finished" ->
                            log.debug("[DashScopeASR][Session: {}] Session finished on server", sessionId);
                    case "conversation.item.input_audio_transcription.failed" ->
                            log.error("[DashScopeASR][Session: {}] ASR transcription failed (single utterance)", sessionId);
                    default -> log.trace("[DashScopeASR][Session: {}] Unhandled event type: {}", sessionId, eventType);
                }
            } catch (Exception e) {
                log.error("[DashScopeASR][Session: {}] Error processing server event", sessionId, e);
                callbacks.emitError(e);
            }
        }
    }
}
