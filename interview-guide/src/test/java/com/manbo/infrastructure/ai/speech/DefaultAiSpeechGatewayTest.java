package com.manbo.infrastructure.ai.speech;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.infrastructure.ai.gateway.AiExceptionTranslator;
import com.manbo.infrastructure.ai.model.AiModelType;
import com.manbo.infrastructure.ai.port.AiUserContext;
import com.manbo.infrastructure.ai.protocol.AiProtocolAdapter;
import com.manbo.infrastructure.ai.protocol.AiProtocolRegistry;
import com.manbo.infrastructure.ai.protocol.ProtocolDescriptor;
import com.manbo.infrastructure.ai.runtime.AiConfigResolver;
import com.manbo.infrastructure.ai.runtime.AiRouteRequest;
import com.manbo.infrastructure.ai.runtime.ResolvedAiConfig;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link DefaultAiSpeechGateway} 单元测试。
 *
 * <p>覆盖 ASR 会话生命周期（start / restart / stop / sendAudio）、并发防重入、
 * 重连后旧 onClosed 防误删、协议能力校验、异常归一化与指标采集。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("实时语音网关")
class DefaultAiSpeechGatewayTest {

    private static final String SESSION_ID = "1001";
    private static final String ASR_PROTOCOL = "TEST_ASR_REALTIME";
    private static final String TTS_PROTOCOL = "TEST_TTS_REALTIME";
    private static final String CHAT_PROTOCOL = "TEST_CHAT";
    private static final byte[] PCM = new byte[]{1, 2, 3, 4};

    @Mock
    private AiConfigResolver configResolver;

    @Mock
    private AiUserContext userContext;

    @Mock
    private RealtimeAsrProvider asrProvider;

    @Mock
    private RealtimeTtsProvider ttsProvider;

    @Mock
    private AiProtocolAdapter chatAdapter;

    @Mock
    private AsrSessionHandle handle;

    private SimpleMeterRegistry meterRegistry;
    private DefaultAiSpeechGateway gateway;

    @BeforeEach
    void setUp() throws Exception {
        when(asrProvider.protocol()).thenReturn(ASR_PROTOCOL);
        when(asrProvider.descriptor()).thenReturn(descriptor(ASR_PROTOCOL, AiModelType.ASR));
        when(ttsProvider.protocol()).thenReturn(TTS_PROTOCOL);
        when(ttsProvider.descriptor()).thenReturn(descriptor(TTS_PROTOCOL, AiModelType.TTS));
        when(chatAdapter.protocol()).thenReturn(CHAT_PROTOCOL);
        when(chatAdapter.descriptor()).thenReturn(descriptor(CHAT_PROTOCOL, AiModelType.CHAT));

        meterRegistry = new SimpleMeterRegistry();
        AiProtocolRegistry registry = new AiProtocolRegistry(List.of(asrProvider, ttsProvider, chatAdapter));
        gateway = new DefaultAiSpeechGateway(
                configResolver,
                registry,
                userContext,
                new AiExceptionTranslator(),
                new AiSpeechMetrics(meterRegistry)
        );

        when(userContext.currentUserId()).thenReturn(7L);
        when(configResolver.resolve(any())).thenAnswer(invocation -> {
            AiRouteRequest request = invocation.getArgument(0);
            // 重新打桩时 Mockito 会以 null 实参调用旧 answer，这里做空值保护
            return request == null ? configFor(AiModelType.ASR) : configFor(request.modelType());
        });
        when(asrProvider.openSession(eq(SESSION_ID), any(), any())).thenReturn(handle);
        when(handle.isReady()).thenReturn(true);
        when(handle.awaitReady(anyLong())).thenReturn(true);
        when(ttsProvider.synthesize(any(), anyString())).thenReturn(PCM);
    }

    // ==================== ASR 会话启动 ====================

    @Test
    @DisplayName("启动 ASR 应解析配置、打开会话并记录成功指标")
    void shouldOpenAsrSessionAndRecordSuccessMetric() {
        gateway.startAsr(SESSION_ID, AiSpeechRouteRequest.voiceInterview(9L), AsrCallbacks.builder().build());

        verify(asrProvider).openSession(eq(SESSION_ID), any(ResolvedAiConfig.class), any(AsrCallbacks.class));
        assertThat(gateway.hasActiveAsrSession(SESSION_ID)).isTrue();
        assertThat(gateway.isAsrReady(SESSION_ID)).isTrue();
        assertThat(counterCount("asr_open", "success")).isEqualTo(1.0);

        ArgumentCaptor<AiRouteRequest> routeCaptor = ArgumentCaptor.forClass(AiRouteRequest.class);
        verify(configResolver).resolve(routeCaptor.capture());
        assertThat(routeCaptor.getValue().modelType()).isEqualTo(AiModelType.ASR);
        assertThat(routeCaptor.getValue().userId()).isEqualTo(9L);
        assertThat(routeCaptor.getValue().scene()).isEqualTo(AiSpeechRouteRequest.SCENE_VOICE_INTERVIEW);
    }

    @Test
    @DisplayName("路由与回调为空时应回退默认语音面试路由与空回调")
    void shouldFallbackToDefaultRouteAndCallbacks() {
        gateway.startAsr(SESSION_ID, null, null);

        ArgumentCaptor<AiRouteRequest> routeCaptor = ArgumentCaptor.forClass(AiRouteRequest.class);
        verify(configResolver).resolve(routeCaptor.capture());
        assertThat(routeCaptor.getValue().userId()).isEqualTo(7L);
        assertThat(routeCaptor.getValue().scene()).isEqualTo(AiSpeechRouteRequest.SCENE_VOICE_INTERVIEW);

        ArgumentCaptor<AsrCallbacks> callbacksCaptor = ArgumentCaptor.forClass(AsrCallbacks.class);
        verify(asrProvider).openSession(eq(SESSION_ID), any(), callbacksCaptor.capture());
        assertThat(callbacksCaptor.getValue()).isNotNull();
    }

    @Test
    @DisplayName("sessionId 为空时应拒绝启动")
    void shouldRejectBlankSessionId() {
        assertThatThrownBy(() -> gateway.startAsr("  ", AiSpeechRouteRequest.voiceInterview(), null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("sessionId");
        verify(asrProvider, never()).openSession(anyString(), any(), any());
    }

    @Test
    @DisplayName("同一 sessionId 重复启动应抛出已存在异常")
    void shouldRejectDuplicateSession() {
        gateway.startAsr(SESSION_ID, AiSpeechRouteRequest.voiceInterview(), null);

        assertThatThrownBy(() -> gateway.startAsr(SESSION_ID, AiSpeechRouteRequest.voiceInterview(), null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already exists");
        verify(asrProvider, times(1)).openSession(eq(SESSION_ID), any(), any());
    }

    @Test
    @DisplayName("协议未实现实时 ASR 能力时应抛出协议不匹配并回调错误")
    void shouldFailWhenProtocolNotAsrCapable() {
        when(configResolver.resolve(any())).thenReturn(configWithProtocol(CHAT_PROTOCOL));
        List<Throwable> errors = new ArrayList<>();
        AsrCallbacks callbacks = AsrCallbacks.builder().onError(errors::add).build();

        assertThatThrownBy(() -> gateway.startAsr(SESSION_ID, AiSpeechRouteRequest.voiceInterview(), callbacks))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("未实现实时 ASR 能力");

        assertThat(errors).hasSize(1);
        assertThat(((BusinessException) errors.get(0)).getCode())
                .isEqualTo(ErrorCode.AI_PROTOCOL_MISMATCH.getCode());
        assertThat(gateway.hasActiveAsrSession(SESSION_ID)).isFalse();
        assertThat(counterCount("asr_open", "error")).isEqualTo(1.0);
    }

    @Test
    @DisplayName("适配器返回空句柄时应归一化为业务异常并回调错误")
    void shouldTranslateNullHandleToBusinessException() {
        when(asrProvider.openSession(eq(SESSION_ID), any(), any())).thenReturn(null);
        List<Throwable> errors = new ArrayList<>();

        assertThatThrownBy(() -> gateway.startAsr(SESSION_ID, AiSpeechRouteRequest.voiceInterview(),
                AsrCallbacks.builder().onError(errors::add).build()))
                .isInstanceOf(BusinessException.class);

        assertThat(errors).hasSize(1);
        assertThat(gateway.hasActiveAsrSession(SESSION_ID)).isFalse();
        assertThat(counterCount("asr_open", "error")).isEqualTo(1.0);
    }

    // ==================== 会话表清理与重连保护 ====================

    @Test
    @DisplayName("底层连接关闭回调应移除会话表中的句柄")
    void shouldRemoveSessionWhenUnderlyingConnectionClosed() {
        gateway.startAsr(SESSION_ID, AiSpeechRouteRequest.voiceInterview(), null);
        AsrCallbacks guarded = captureGuardedCallbacks(0);

        guarded.emitClosed();

        assertThat(gateway.hasActiveAsrSession(SESSION_ID)).isFalse();
    }

    @Test
    @DisplayName("重连后旧连接的关闭回调不应误删新会话")
    void shouldNotRemoveNewSessionWhenOldConnectionClosed() {
        AsrSessionHandle firstHandle = handle;
        AsrSessionHandle secondHandle = org.mockito.Mockito.mock(AsrSessionHandle.class);
        when(secondHandle.isReady()).thenReturn(true);
        when(asrProvider.openSession(eq(SESSION_ID), any(), any()))
                .thenReturn(firstHandle)
                .thenReturn(secondHandle);

        gateway.startAsr(SESSION_ID, AiSpeechRouteRequest.voiceInterview(), null);
        AsrCallbacks oldCallbacks = captureGuardedCallbacks(0);

        gateway.restartAsr(SESSION_ID, AiSpeechRouteRequest.voiceInterview(), null);
        AsrCallbacks newCallbacks = captureGuardedCallbacks(1);

        oldCallbacks.emitClosed();
        assertThat(gateway.hasActiveAsrSession(SESSION_ID)).isTrue();

        newCallbacks.emitClosed();
        assertThat(gateway.hasActiveAsrSession(SESSION_ID)).isFalse();
    }

    @Test
    @DisplayName("重启应先关闭旧会话再建立新会话")
    void shouldCloseOldSessionOnRestart() {
        AsrSessionHandle secondHandle = org.mockito.Mockito.mock(AsrSessionHandle.class);
        when(secondHandle.isReady()).thenReturn(true);
        when(asrProvider.openSession(eq(SESSION_ID), any(), any()))
                .thenReturn(handle)
                .thenReturn(secondHandle);

        gateway.startAsr(SESSION_ID, AiSpeechRouteRequest.voiceInterview(), null);
        gateway.restartAsr(SESSION_ID, AiSpeechRouteRequest.voiceInterview(), null);

        verify(handle).close();
        verify(asrProvider, times(2)).openSession(eq(SESSION_ID), any(), any());
        assertThat(gateway.hasActiveAsrSession(SESSION_ID)).isTrue();
    }

    // ==================== 音频上行 ====================

    @Test
    @DisplayName("会话就绪时应把音频转发给底层句柄")
    void shouldForwardAudioWhenSessionReady() {
        gateway.startAsr(SESSION_ID, AiSpeechRouteRequest.voiceInterview(), null);

        gateway.sendAsrAudio(SESSION_ID, PCM);

        verify(handle).sendAudio(PCM);
    }

    @Test
    @DisplayName("空音频分片应直接忽略")
    void shouldIgnoreEmptyAudioChunk() {
        gateway.startAsr(SESSION_ID, AiSpeechRouteRequest.voiceInterview(), null);

        gateway.sendAsrAudio(SESSION_ID, null);
        gateway.sendAsrAudio(SESSION_ID, new byte[0]);

        verify(handle, never()).sendAudio(any());
    }

    @Test
    @DisplayName("无活跃会话时应抛出可识别的丢失异常")
    void shouldThrowWhenNoActiveSession() {
        assertThatThrownBy(() -> gateway.sendAsrAudio(SESSION_ID, PCM))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("No active ASR session");
    }

    @Test
    @DisplayName("会话未就绪时应抛出 not ready 异常供上层丢帧")
    void shouldThrowNotReadyWhenAwaitReadyTimesOut() throws Exception {
        when(handle.awaitReady(anyLong())).thenReturn(false);
        gateway.startAsr(SESSION_ID, AiSpeechRouteRequest.voiceInterview(), null);

        assertThatThrownBy(() -> gateway.sendAsrAudio(SESSION_ID, PCM))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ASR session not ready");
        verify(handle, never()).sendAudio(any());
    }

    @Test
    @DisplayName("等待就绪被中断时应抛出中断异常并保留中断标记")
    void shouldThrowWhenReadyWaitInterrupted() throws Exception {
        when(handle.awaitReady(anyLong())).thenThrow(new InterruptedException("interrupted"));
        gateway.startAsr(SESSION_ID, AiSpeechRouteRequest.voiceInterview(), null);

        try {
            assertThatThrownBy(() -> gateway.sendAsrAudio(SESSION_ID, PCM))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("ready wait interrupted");
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    @DisplayName("空白 sessionId 的就绪与存在性查询应返回 false")
    void shouldReturnFalseForBlankSessionIdQueries() {
        assertThat(gateway.isAsrReady(" ")).isFalse();
        assertThat(gateway.hasActiveAsrSession(" ")).isFalse();
        assertThat(gateway.isAsrReady(SESSION_ID)).isFalse();
        assertThat(gateway.hasActiveAsrSession(SESSION_ID)).isFalse();
    }

    // ==================== 停止与销毁 ====================

    @Test
    @DisplayName("停止会话应关闭句柄且重复停止保持幂等")
    void shouldCloseHandleOnStopAndBeIdempotent() {
        gateway.startAsr(SESSION_ID, AiSpeechRouteRequest.voiceInterview(), null);

        gateway.stopAsr(SESSION_ID);
        gateway.stopAsr(SESSION_ID);

        verify(handle, times(1)).close();
        assertThat(gateway.hasActiveAsrSession(SESSION_ID)).isFalse();
    }

    @Test
    @DisplayName("停止空白或不存在的会话应静默忽略")
    void shouldIgnoreStopForBlankOrUnknownSession() {
        assertThatCode(() -> {
            gateway.stopAsr(" ");
            gateway.stopAsr(SESSION_ID);
        }).doesNotThrowAnyException();
        verify(handle, never()).close();
    }

    @Test
    @DisplayName("销毁时应清理全部活跃会话")
    void shouldCleanupAllSessionsOnDestroy() {
        AsrSessionHandle secondHandle = org.mockito.Mockito.mock(AsrSessionHandle.class);
        when(secondHandle.isReady()).thenReturn(true);
        when(asrProvider.openSession(eq("1002"), any(), any())).thenReturn(secondHandle);

        gateway.startAsr(SESSION_ID, AiSpeechRouteRequest.voiceInterview(), null);
        gateway.startAsr("1002", AiSpeechRouteRequest.voiceInterview(), null);

        gateway.destroy();

        verify(handle).close();
        verify(secondHandle).close();
        assertThat(gateway.hasActiveAsrSession(SESSION_ID)).isFalse();
        assertThat(gateway.hasActiveAsrSession("1002")).isFalse();
    }

    // ==================== TTS 合成 ====================

    @Test
    @DisplayName("合成应按 TTS 能力路由并返回音频字节")
    void shouldSynthesizeThroughTtsProvider() {
        byte[] audio = gateway.synthesize(AiSpeechRouteRequest.voiceInterview(9L), "你好");

        assertThat(audio).isEqualTo(PCM);
        verify(ttsProvider).synthesize(any(ResolvedAiConfig.class), eq("你好"));
        assertThat(counterCount("tts", "success")).isEqualTo(1.0);

        ArgumentCaptor<AiRouteRequest> routeCaptor = ArgumentCaptor.forClass(AiRouteRequest.class);
        verify(configResolver).resolve(routeCaptor.capture());
        assertThat(routeCaptor.getValue().modelType()).isEqualTo(AiModelType.TTS);
    }

    @Test
    @DisplayName("空白文本应直接返回空数组且不触发路由解析")
    void shouldReturnEmptyAudioForBlankText() {
        assertThat(gateway.synthesize(AiSpeechRouteRequest.voiceInterview(), "  ")).isEmpty();
        assertThat(gateway.synthesize(AiSpeechRouteRequest.voiceInterview(), null)).isEmpty();
        verify(configResolver, never()).resolve(any());
    }

    @Test
    @DisplayName("适配器返回 null 时应降级为空数组")
    void shouldReturnEmptyAudioWhenProviderReturnsNull() {
        when(ttsProvider.synthesize(any(), anyString())).thenReturn(null);

        assertThat(gateway.synthesize(AiSpeechRouteRequest.voiceInterview(), "你好")).isEmpty();
    }

    @Test
    @DisplayName("协议未实现实时 TTS 能力时应抛出协议不匹配")
    void shouldFailWhenProtocolNotTtsCapable() {
        when(configResolver.resolve(any())).thenReturn(configWithProtocol(CHAT_PROTOCOL));

        assertThatThrownBy(() -> gateway.synthesize(AiSpeechRouteRequest.voiceInterview(), "你好"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("未实现实时 TTS 能力");
        assertThat(counterCount("tts", "error")).isEqualTo(1.0);
    }

    @Test
    @DisplayName("合成异常应归一化为业务异常并记录失败指标")
    void shouldTranslateSynthesizeFailure() {
        when(ttsProvider.synthesize(any(), anyString()))
                .thenThrow(new IllegalStateException("tts down"));

        assertThatThrownBy(() -> gateway.synthesize(AiSpeechRouteRequest.voiceInterview(), "你好"))
                .isInstanceOf(BusinessException.class);
        assertThat(counterCount("tts", "error")).isEqualTo(1.0);
    }

    // ==================== 测试辅助 ====================

    private AsrCallbacks captureGuardedCallbacks(int index) {
        ArgumentCaptor<AsrCallbacks> captor = ArgumentCaptor.forClass(AsrCallbacks.class);
        verify(asrProvider, org.mockito.Mockito.atLeastOnce())
                .openSession(eq(SESSION_ID), any(), captor.capture());
        List<AsrCallbacks> all = captor.getAllValues();
        return all.get(index);
    }

    private double counterCount(String operation, String status) {
        var counter = meterRegistry.find("app.ai.speech.requests")
                .tag("operation", operation)
                .tag("status", status)
                .counter();
        return counter == null ? 0.0 : counter.count();
    }

    private static ProtocolDescriptor descriptor(String protocol, AiModelType... modelTypes) {
        return ProtocolDescriptor.builder()
                .protocol(protocol)
                .displayName(protocol)
                .apiKeyRequired(true)
                .defaultBaseUrl("wss://dashscope.aliyuncs.com/api-ws/v1")
                .defaultEndpointPath("/realtime")
                .supportedModelTypes(Set.of(modelTypes))
                .allowedSchemes(ProtocolDescriptor.WS_SCHEMES)
                .build();
    }

    private static ResolvedAiConfig configFor(AiModelType modelType) {
        String protocol = modelType == AiModelType.ASR
                ? ASR_PROTOCOL
                : modelType == AiModelType.TTS ? TTS_PROTOCOL : CHAT_PROTOCOL;
        return configWithProtocol(protocol, modelType);
    }

    private static ResolvedAiConfig configWithProtocol(String protocol) {
        return configWithProtocol(protocol, AiModelType.ASR);
    }

    private static ResolvedAiConfig configWithProtocol(String protocol, AiModelType modelType) {
        return ResolvedAiConfig.builder()
                .modelType(modelType)
                .effectiveProtocol(protocol)
                .baseUrl("wss://dashscope.aliyuncs.com/api-ws/v1")
                .endpointPath("/realtime")
                .modelName("qwen3-test-realtime")
                .decryptedApiKey("sk-test")
                .timeoutMs(5_000)
                .build();
    }
}
