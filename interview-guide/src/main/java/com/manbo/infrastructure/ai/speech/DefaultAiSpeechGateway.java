package com.manbo.infrastructure.ai.speech;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.infrastructure.ai.gateway.AiExceptionTranslator;
import com.manbo.infrastructure.ai.model.AiModelType;
import com.manbo.infrastructure.ai.port.AiUserContext;
import com.manbo.infrastructure.ai.protocol.AiProtocolAdapter;
import com.manbo.infrastructure.ai.protocol.AiProtocolRegistry;
import com.manbo.infrastructure.ai.runtime.AiConfigResolver;
import com.manbo.infrastructure.ai.runtime.ResolvedAiConfig;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

/**
 * {@link AiSpeechGateway} 默认实现：
 * 统一托管 ASR 会话生命周期、并发锁、重连防误删，以及 ASR / TTS 的四级路由、策略分发、异常归一化与指标采集。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DefaultAiSpeechGateway implements AiSpeechGateway {

    private static final long ASR_READY_WAIT_MS = 1200L;
    private static final long ASR_RESTART_BACKOFF_MS = 200L;
    private static final int ASR_RECONNECT_VERIFY_ATTEMPTS = 10;
    private static final long ASR_RECONNECT_VERIFY_INTERVAL_MS = 100L;

    private final AiConfigResolver configResolver;
    private final AiProtocolRegistry protocolRegistry;
    private final AiUserContext userContext;
    private final AiExceptionTranslator exceptionTranslator;
    private final AiSpeechMetrics metrics;

    /**
     * 活跃 ASR 会话表：key = 业务 sessionId，value = 底层厂商句柄。
     */
    private final Map<String, AsrSessionHandle> activeSessions = new ConcurrentHashMap<>();

    /**
     * 按 sessionId 细粒度加锁，串行化同一会话的 start / restart / stop。
     */
    private final ConcurrentHashMap<String, Object> sessionLocks = new ConcurrentHashMap<>();

    @Override
    public void startAsr(String sessionId, AiSpeechRouteRequest route, AsrCallbacks callbacks) {
        requireSessionId(sessionId);
        synchronized (lockForSession(sessionId)) {
            startAsrLocked(sessionId, safeRoute(route), safeCallbacks(callbacks));
        }
    }

    @Override
    public void restartAsr(String sessionId, AiSpeechRouteRequest route, AsrCallbacks callbacks) {
        requireSessionId(sessionId);
        AiSpeechRouteRequest effectiveRoute = safeRoute(route);
        AsrCallbacks effectiveCallbacks = safeCallbacks(callbacks);

        synchronized (lockForSession(sessionId)) {
            log.info("[SpeechGateway][Session: {}] 正在重启 ASR 会话（stop + start）", sessionId);
            stopAsrLocked(sessionId, false);
            try {
                Thread.sleep(ASR_RESTART_BACKOFF_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }

            startAsrLocked(sessionId, effectiveRoute, effectiveCallbacks);

            // 短轮询确认重连就绪（与原 QwenAsrService 行为对齐）
            for (int attempt = 0; attempt < ASR_RECONNECT_VERIFY_ATTEMPTS; attempt++) {
                try {
                    Thread.sleep(ASR_RECONNECT_VERIFY_INTERVAL_MS);
                    AsrSessionHandle handle = activeSessions.get(sessionId);
                    if (handle != null && handle.isReady()) {
                        log.info("[SpeechGateway][Session: {}] ASR 重连已就绪", sessionId);
                        return;
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    log.warn("[SpeechGateway][Session: {}] 等待 ASR 重连就绪被中断", sessionId);
                    return;
                }
            }
            log.warn("[SpeechGateway][Session: {}] ASR 重连超过 1 秒仍未就绪，交由上层重试检查", sessionId);
        }
    }

    @Override
    public void sendAsrAudio(String sessionId, byte[] pcmData) {
        requireSessionId(sessionId);
        if (pcmData == null || pcmData.length == 0) {
            return;
        }
        AsrSessionHandle handle = activeSessions.get(sessionId);
        if (handle == null) {
            throw new IllegalStateException("No active ASR session found: " + sessionId);
        }
        try {
            if (!handle.awaitReady(ASR_READY_WAIT_MS)) {
                // 保留 "not ready" 关键字，供上层 WebSocketHandler 判定丢帧而非直接报错
                throw new IllegalStateException("ASR session not ready: " + sessionId);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("ASR session ready wait interrupted: " + sessionId, e);
        }

        handle.sendAudio(pcmData);
    }

    @Override
    public boolean isAsrReady(String sessionId) {
        if (!StringUtils.hasText(sessionId)) {
            return false;
        }
        AsrSessionHandle handle = activeSessions.get(sessionId);
        return handle != null && handle.isReady();
    }

    @Override
    public boolean hasActiveAsrSession(String sessionId) {
        return StringUtils.hasText(sessionId) && activeSessions.containsKey(sessionId);
    }

    @Override
    public void stopAsr(String sessionId) {
        if (!StringUtils.hasText(sessionId)) {
            return;
        }
        synchronized (lockForSession(sessionId)) {
            stopAsrLocked(sessionId, true);
        }
    }

    @Override
    public byte[] synthesize(AiSpeechRouteRequest route, String text) {
        if (!StringUtils.hasText(text)) {
            return new byte[0];
        }
        AiSpeechRouteRequest effectiveRoute = safeRoute(route);
        long startNanos = System.nanoTime();
        String protocol = "unknown";
        try {
            ResolvedAiConfig resolved = configResolver.resolve(
                    effectiveRoute.toRouteRequest(AiModelType.TTS, userContext));
            protocol = resolved.effectiveProtocol();
            RealtimeTtsProvider provider = resolveTtsProvider(protocol);

            byte[] audio = provider.synthesize(resolved, text);
            metrics.recordSuccess("tts", protocol, effectiveRoute.scene(), startNanos);
            return audio != null ? audio : new byte[0];
        } catch (Throwable t) {
            BusinessException normalized = exceptionTranslator.translate(t);
            metrics.recordFailure("tts", protocol, effectiveRoute.scene(), normalized.getCode(), startNanos);
            throw normalized;
        }
    }

    @PreDestroy
    public void destroy() {
        log.info("[SpeechGateway] 正在销毁并清理 {} 个活跃 ASR 会话", activeSessions.size());
        activeSessions.keySet().forEach(sessionId -> {
            try {
                stopAsr(sessionId);
            } catch (Exception e) {
                log.warn("[SpeechGateway][Session: {}] 清理 ASR 会话异常: {}", sessionId, e.getMessage());
            }
        });
        activeSessions.clear();
        sessionLocks.clear();
    }

    // ==================== 内部辅助方法 ====================

    private void startAsrLocked(String sessionId, AiSpeechRouteRequest route, AsrCallbacks callbacks) {
        if (activeSessions.containsKey(sessionId)) {
            throw new IllegalStateException("ASR session already exists: " + sessionId);
        }
        long startNanos = System.nanoTime();
        String protocol = "unknown";
        try {
            ResolvedAiConfig resolved = configResolver.resolve(
                    route.toRouteRequest(AiModelType.ASR, userContext));
            protocol = resolved.effectiveProtocol();
            RealtimeAsrProvider provider = resolveAsrProvider(protocol);

            AtomicReference<AsrSessionHandle> handleRef = new AtomicReference<>();
            // 仅当 activeSessions 中仍是当前句柄时才移除，杜绝重连后旧 onClose 误删新会话
            AsrCallbacks guardedCallbacks = callbacks.withOnClosed(() -> {
                AsrSessionHandle current = handleRef.get();
                if (current == null) {
                    return;
                }
                activeSessions.compute(sessionId, (id, existing) -> existing == current ? null : existing);
            });

            AsrSessionHandle handle = provider.openSession(sessionId, resolved, guardedCallbacks);
            Objects.requireNonNull(handle, "RealtimeAsrProvider.openSession returned null");
            handleRef.set(handle);
            activeSessions.put(sessionId, handle);

            metrics.recordSuccess("asr_open", protocol, route.scene(), startNanos);
            log.info("[SpeechGateway][Session: {}] ASR 会话已启动: protocol={}, model={}",
                    sessionId, protocol, resolved.modelName());
        } catch (Throwable t) {
            BusinessException normalized = exceptionTranslator.translate(t);
            metrics.recordFailure("asr_open", protocol, route.scene(), normalized.getCode(), startNanos);
            callbacks.emitError(normalized);
            throw normalized;
        }
    }

    private void stopAsrLocked(String sessionId, boolean cleanupLock) {
        AsrSessionHandle handle = activeSessions.remove(sessionId);
        if (cleanupLock) {
            sessionLocks.remove(sessionId);
        }
        if (handle == null) {
            log.debug("[SpeechGateway][Session: {}] 停止不存在的 ASR 会话，忽略", sessionId);
            return;
        }
        try {
            handle.close();
            log.info("[SpeechGateway][Session: {}] ASR 会话已关闭", sessionId);
        } catch (Exception e) {
            log.warn("[SpeechGateway][Session: {}] 关闭 ASR 会话异常: {}", sessionId, e.getMessage());
        }
    }

    private RealtimeAsrProvider resolveAsrProvider(String protocol) {
        AiProtocolAdapter adapter = protocolRegistry.getRequired(protocol);
        if (adapter instanceof RealtimeAsrProvider asrProvider) {
            return asrProvider;
        }
        throw new BusinessException(ErrorCode.AI_PROTOCOL_MISMATCH,
                "协议 '" + protocol + "' 未实现实时 ASR 能力");
    }

    private RealtimeTtsProvider resolveTtsProvider(String protocol) {
        AiProtocolAdapter adapter = protocolRegistry.getRequired(protocol);
        if (adapter instanceof RealtimeTtsProvider ttsProvider) {
            return ttsProvider;
        }
        throw new BusinessException(ErrorCode.AI_PROTOCOL_MISMATCH,
                "协议 '" + protocol + "' 未实现实时 TTS 能力");
    }

    private Object lockForSession(String sessionId) {
        return sessionLocks.computeIfAbsent(sessionId, k -> new Object());
    }

    private void requireSessionId(String sessionId) {
        if (!StringUtils.hasText(sessionId)) {
            throw new IllegalArgumentException("ASR sessionId 不能为空");
        }
    }

    private AiSpeechRouteRequest safeRoute(AiSpeechRouteRequest route) {
        return route != null ? route : AiSpeechRouteRequest.voiceInterview();
    }

    private AsrCallbacks safeCallbacks(AsrCallbacks callbacks) {
        return callbacks != null ? callbacks : AsrCallbacks.builder().build();
    }
}
