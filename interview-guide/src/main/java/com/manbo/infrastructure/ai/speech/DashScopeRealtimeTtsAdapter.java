package com.manbo.infrastructure.ai.speech;

import com.alibaba.dashscope.audio.qwen_tts_realtime.*;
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
import lombok.extern.slf4j.Slf4j;
import okhttp3.Response;
import okhttp3.WebSocket;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.ByteArrayOutputStream;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 阿里云百炼 DashScope 实时语音合成（TTS）协议适配器（无配置状态）。
 *
 * <p>策略 Key：{@link AiProtocol#ALIYUN_TTS_REALTIME}。基于 WebSocket
 * {@code session.update + input_text_buffer.commit} 协议同步合成 PCM 音频。</p>
 */
@Slf4j
@Component
public class DashScopeRealtimeTtsAdapter implements RealtimeTtsProvider {

    private static final String DEFAULT_BASE_URL = "wss://dashscope.aliyuncs.com/api-ws/v1";
    private static final String DEFAULT_ENDPOINT_PATH = "/realtime";
    private static final String DEFAULT_VOICE = "Cherry";
    private static final String DEFAULT_MODE = "commit";
    private static final String DEFAULT_LANGUAGE_TYPE = "Chinese";
    private static final float DEFAULT_SPEECH_RATE = 1.0f;
    private static final int DEFAULT_VOLUME = 60;
    private static final int MAX_CONNECT_TIMEOUT_MS = 10_000;
    private static final String PROBE_SAMPLE_TEXT = "测试";

    /**
     * 走旧版 SpeechSynthesizer（/api-ws/v1/inference）协议的模型前缀，不兼容 QwenTtsRealtime。
     */
    private static final List<String> INCOMPATIBLE_MODEL_PREFIXES = List.of(
            "cosyvoice-",
            "sambert-",
            "qwen-audio-"
    );

    private static final ProtocolDescriptor DESCRIPTOR = ProtocolDescriptor.builder()
            .protocol(AiProtocol.ALIYUN_TTS_REALTIME.name())
            .displayName("阿里云百炼实时 TTS (WebSocket)")
            .apiKeyRequired(true)
            .defaultBaseUrl(DEFAULT_BASE_URL)
            .defaultEndpointPath(DEFAULT_ENDPOINT_PATH)
            .supportedModelTypes(Set.of(AiModelType.TTS))
            .allowedSchemes(ProtocolDescriptor.WS_SCHEMES)
            .build();

    private static TtsSessionOptions parseOptions(Map<String, Object> params) {
        return new TtsSessionOptions(
                SpeechParamSupport.getStringParam(params, "voice", DEFAULT_VOICE),
                SpeechParamSupport.getStringParam(params, "mode", DEFAULT_MODE),
                SpeechParamSupport.getStringParam(params, "language_type", DEFAULT_LANGUAGE_TYPE),
                SpeechParamSupport.getFloatParam(params, "speech_rate", DEFAULT_SPEECH_RATE),
                SpeechParamSupport.getIntParam(params, "volume", DEFAULT_VOLUME)
        );
    }

    @Override
    public String protocol() {
        return AiProtocol.ALIYUN_TTS_REALTIME.name();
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
        String lowerName = model.modelName() == null ? "" : model.modelName().trim().toLowerCase(Locale.ROOT);
        for (String prefix : INCOMPATIBLE_MODEL_PREFIXES) {
            if (lowerName.startsWith(prefix)) {
                throw new BusinessException(ErrorCode.BAD_REQUEST,
                        "模型 '" + model.modelName() + "' 不兼容 ALIYUN_TTS_REALTIME 协议，请使用 qwen3-tts-*-realtime 系列模型");
            }
        }

        Map<String, Object> params = model.defaultParams();
        Integer sampleRate = SpeechParamSupport.getOptionalIntParam(params, "sample_rate");
        if (sampleRate != null && sampleRate <= 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "TTS 参数 sample_rate 必须为正整数");
        }
        Float speechRate = SpeechParamSupport.getOptionalFloatParam(params, "speech_rate");
        if (speechRate != null && speechRate <= 0f) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "TTS 参数 speech_rate 必须大于 0");
        }
        Integer volume = SpeechParamSupport.getOptionalIntParam(params, "volume");
        if (volume != null && (volume < 0 || volume > 100)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "TTS 参数 volume 必须在 0~100 之间");
        }
    }

    @Override
    public byte[] synthesize(ResolvedAiConfig config, String text) {
        if (!StringUtils.hasText(text)) {
            return new byte[0];
        }
        return doSynthesize(config, text, config.timeoutMs());
    }

    @Override
    public ProviderTestResult testConnectivity(ResolvedAiConfig config, ModelBuildContext ctx) {
        SpeechParamSupport.validateDashScopeEndpoint(config.scope(), config.baseUrl());
        if (!StringUtils.hasText(config.decryptedApiKey())) {
            return ProviderTestResult.builder()
                    .success(false)
                    .message("连接失败: 未配置 API Key")
                    .model(config.modelName())
                    .build();
        }
        int probeTimeoutMs = Math.min(config.timeoutMs(), SpeechParamSupport.MAX_PROBE_TIMEOUT_MS);
        try {
            byte[] audio = doSynthesize(config, PROBE_SAMPLE_TEXT, probeTimeoutMs);
            if (audio.length == 0) {
                return ProviderTestResult.builder()
                        .success(false)
                        .message("连接失败: 握手成功但未收到音频帧，请检查模型是否为 qwen3-tts-*-realtime 系列及音色配置")
                        .model(config.modelName())
                        .build();
            }
            log.info("DashScope TTS 探活成功: model={}, audioBytes={}", config.modelName(), audio.length);
            return ProviderTestResult.builder()
                    .success(true)
                    .message("TTS 合成探测成功 (" + audio.length + " bytes)")
                    .model(config.modelName())
                    .build();
        } catch (Exception e) {
            log.warn("DashScope TTS 探活失败: model={}, error={}", config.modelName(), e.getMessage());
            return ProviderTestResult.builder()
                    .success(false)
                    .message("连接失败: " + e.getMessage())
                    .model(config.modelName())
                    .build();
        }
    }

    private byte[] doSynthesize(ResolvedAiConfig config, String text, int totalTimeoutMs) {
        SpeechParamSupport.validateDashScopeEndpoint(config.scope(), config.baseUrl());
        String wsUrl = SpeechParamSupport.joinWsUrl(config.baseUrl(), config.endpointPath(), DEFAULT_ENDPOINT_PATH);
        String apiKey = SpeechParamSupport.requireApiKey(config.decryptedApiKey(), protocol());
        TtsSessionOptions options = parseOptions(config.mergedParams());

        CountDownLatch synthesisLatch = new CountDownLatch(1);
        ByteArrayContainer audioContainer = new ByteArrayContainer();
        AtomicReference<Throwable> errorRef = new AtomicReference<>();

        QwenTtsRealtimeParam param = QwenTtsRealtimeParam.builder()
                .model(config.modelName())
                .apikey(apiKey)
                .build();
        param.setUrl(wsUrl);

        QwenTtsRealtimeCallback callback = new QwenTtsRealtimeCallback() {
            @Override
            public void onOpen() {
                log.debug("[DashScopeTTS] WebSocket connection established: url={}", wsUrl);
            }

            @Override
            public void onEvent(JsonObject message) {
                handleServerEvent(message, audioContainer, synthesisLatch, errorRef);
            }

            @Override
            public void onClose(int code, String reason) {
                log.debug("[DashScopeTTS] WebSocket closed - code: {}, reason: {}", code, reason);
                synthesisLatch.countDown();
            }
        };

        AtomicReference<Throwable> connectionFailureRef = new AtomicReference<>();
        CountDownLatch connectionFinishedLatch = new CountDownLatch(1);
        QwenTtsRealtime client = createClient(param, callback, connectionFailureRef, connectionFinishedLatch);

        try {
            int connectTimeoutMs = Math.min(Math.max(1000, totalTimeoutMs), MAX_CONNECT_TIMEOUT_MS);
            connectWithTimeout(client, connectionFailureRef, connectionFinishedLatch, connectTimeoutMs);

            QwenTtsRealtimeConfig sessionConfig = QwenTtsRealtimeConfig.builder()
                    .voice(options.voice())
                    .responseFormat(QwenTtsRealtimeAudioFormat.PCM_24000HZ_MONO_16BIT)
                    .mode(options.mode())
                    .languageType(options.languageType())
                    .speechRate(options.speechRate())
                    .volume(options.volume())
                    .build();

            client.updateSession(sessionConfig);
            client.appendText(text);
            client.commit();

            long waitMs = Math.max(1000L, totalTimeoutMs);
            boolean completed = synthesisLatch.await(waitMs, TimeUnit.MILLISECONDS);
            if (!completed) {
                throw new BusinessException(ErrorCode.AI_SERVICE_TIMEOUT,
                        "TTS 语音合成超时 (" + waitMs + "ms)");
            }

            Throwable error = errorRef.get();
            if (error != null) {
                throw new IllegalStateException("TTS synthesis failed: " + error.getMessage(), error);
            }

            byte[] audioData = audioContainer.toByteArray();
            log.debug("[DashScopeTTS] Synthesis completed - model={}, voice={}, bytes={}",
                    config.modelName(), options.voice(), audioData.length);
            return audioData;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("TTS synthesis interrupted", e);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("TTS synthesis failed: " + e.getMessage(), e);
        } finally {
            try {
                client.close();
            } catch (Exception e) {
                log.debug("[DashScopeTTS] Error closing TTS connection: {}", e.getMessage());
            }
        }
    }

    private QwenTtsRealtime createClient(
            QwenTtsRealtimeParam param,
            QwenTtsRealtimeCallback callback,
            AtomicReference<Throwable> connectionFailureRef,
            CountDownLatch connectionFinishedLatch
    ) {
        return new QwenTtsRealtime(param, callback) {
            @Override
            public void onFailure(WebSocket webSocket, Throwable throwable, Response response) {
                if (response != null && (response.code() == 401 || response.code() == 403)) {
                    connectionFailureRef.compareAndSet(null, new BusinessException(
                            ErrorCode.AI_API_KEY_INVALID,
                            "TTS WebSocket 鉴权失败 (HTTP " + response.code() + ")", throwable));
                } else {
                    String status = response == null
                            ? "no HTTP response"
                            : "HTTP " + response.code() + " " + response.message();
                    connectionFailureRef.compareAndSet(null,
                            new IllegalStateException("TTS WebSocket handshake failed: " + status, throwable));
                }
                connectionFinishedLatch.countDown();
            }
        };
    }

    private void connectWithTimeout(
            QwenTtsRealtime client,
            AtomicReference<Throwable> connectionFailureRef,
            CountDownLatch connectionFinishedLatch,
            int connectTimeoutMs
    ) throws Exception {
        Thread connectThread = Thread.ofVirtual()
                .name("dashscope-tts-connect")
                .start(() -> {
                    try {
                        client.connect();
                    } catch (Throwable throwable) {
                        connectionFailureRef.compareAndSet(null, throwable);
                    } finally {
                        connectionFinishedLatch.countDown();
                    }
                });

        try {
            boolean completed = connectionFinishedLatch.await(connectTimeoutMs, TimeUnit.MILLISECONDS);
            if (!completed) {
                throw new TimeoutException(
                        "TTS WebSocket connection timed out after " + connectTimeoutMs + "ms");
            }
        } finally {
            if (connectThread.isAlive()) {
                connectThread.interrupt();
            }
        }

        Throwable failure = connectionFailureRef.get();
        if (failure instanceof Exception exception) {
            throw exception;
        }
        if (failure != null) {
            throw new IllegalStateException("TTS WebSocket connection failed", failure);
        }
    }

    private void handleServerEvent(
            JsonObject message,
            ByteArrayContainer audioContainer,
            CountDownLatch synthesisLatch,
            AtomicReference<Throwable> errorRef
    ) {
        try {
            String eventType = message.has("type") ? message.get("type").getAsString() : "";
            log.trace("[DashScopeTTS] Received event: {}", eventType);

            switch (eventType) {
                case "session.created", "session.updated" -> log.debug("[DashScopeTTS] {}", eventType);
                case "response.audio.delta" -> {
                    if (message.has("delta")) {
                        String audioBase64 = message.get("delta").getAsString();
                        if (StringUtils.hasText(audioBase64)) {
                            audioContainer.append(Base64.getDecoder().decode(audioBase64));
                        }
                    }
                }
                case "response.done" -> synthesisLatch.countDown();
                case "error" -> {
                    String errMsg = extractTtsError(message);
                    log.error("[DashScopeTTS] {}", errMsg);
                    errorRef.set(new IllegalStateException(errMsg));
                    synthesisLatch.countDown();
                }
                default -> log.trace("[DashScopeTTS] Unhandled event type: {}", eventType);
            }
        } catch (Exception e) {
            log.error("[DashScopeTTS] Error processing server event", e);
            errorRef.set(e);
            synthesisLatch.countDown();
        }
    }

    private String extractTtsError(JsonObject message) {
        if (!message.has("error")) {
            return "TTS Error [unknown/unknown]: Unknown error";
        }
        var errorElement = message.get("error");
        if (errorElement.isJsonObject()) {
            JsonObject errorObj = errorElement.getAsJsonObject();
            String errorType = errorObj.has("type") ? errorObj.get("type").getAsString() : "unknown";
            String errorCode = errorObj.has("code") ? errorObj.get("code").getAsString() : "unknown";
            String errorMessage = errorObj.has("message") ? errorObj.get("message").getAsString() : "Unknown error";
            return String.format("TTS Error [%s/%s]: %s", errorType, errorCode, errorMessage);
        }
        return "TTS Error: " + errorElement;
    }

    private record TtsSessionOptions(
            String voice,
            String mode,
            String languageType,
            float speechRate,
            int volume
    ) {
    }

    private static final class ByteArrayContainer {
        private final ByteArrayOutputStream baos = new ByteArrayOutputStream();

        synchronized void append(byte[] chunk) {
            baos.write(chunk, 0, chunk.length);
        }

        synchronized byte[] toByteArray() {
            return baos.toByteArray();
        }
    }
}
