package com.manbo.modules.voiceinterview.handler;

import com.manbo.infrastructure.ai.port.AiUserContext;
import com.manbo.infrastructure.ai.runtime.AiUserScope;
import com.manbo.infrastructure.ai.speech.AiSpeechGateway;
import com.manbo.infrastructure.ai.speech.AiSpeechRouteRequest;
import com.manbo.infrastructure.ai.speech.AsrCallbacks;
import com.manbo.modules.auth.model.UserRole;
import com.manbo.modules.auth.security.AuthenticatedUser;
import com.manbo.modules.voiceinterview.config.VoiceInterviewProperties;
import com.manbo.modules.voiceinterview.context.VoiceHistoryLoader;
import com.manbo.modules.voiceinterview.model.VoiceInterviewSession;
import com.manbo.modules.voiceinterview.service.VoiceInterviewDialogueService;
import com.manbo.modules.voiceinterview.service.VoiceInterviewService;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link VoiceInterviewWebSocketHandler} 单元测试。
 *
 * <p>覆盖连接建立 / 关闭、音频上行与 ASR 断线重连、STT 回调合并、控制消息分发、
 * LLM + TTS 管线（整段与流式分块）、暂停超时与定时清理。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("语音面试 WebSocket 处理器")
class VoiceInterviewWebSocketHandlerTest {

    private static final String SESSION_ID = "1001";
    private static final Long SESSION_ID_LONG = 1001L;
    private static final byte[] PCM = new byte[]{1, 2, 3, 4, 5, 6, 7, 8};
    private static final long AWAIT_TIMEOUT_MS = 5_000L;

    private final JsonMapper jsonMapper = JsonMapper.builder().build();
    private final List<String> sentPayloads = new CopyOnWriteArrayList<>();
    private final AtomicInteger synthesizeCalls = new AtomicInteger();

    @Mock
    private AiSpeechGateway speechGateway;

    @Mock
    private VoiceInterviewDialogueService dialogueService;

    @Mock
    private VoiceInterviewService interviewService;

    @Mock
    private VoiceHistoryLoader voiceHistoryLoader;

    @SuppressWarnings("unchecked")
    private final ObjectProvider<MeterRegistry> meterRegistryProvider = mock(ObjectProvider.class);

    private VoiceInterviewProperties properties;
    private VoiceInterviewWebSocketHandler handler;
    private WebSocketSession session;

    @BeforeEach
    void setUp() throws Exception {
        properties = new VoiceInterviewProperties();
        properties.setLlmStreamingEnabled(false);
        properties.setChunkedAudioEnabled(false);
        properties.setMaxConcurrentTtsPerSession(2);
        properties.setTtsTimeoutSeconds(5);

        handler = new VoiceInterviewWebSocketHandler(
                jsonMapper,
                speechGateway,
                dialogueService,
                interviewService,
                voiceHistoryLoader,
                properties,
                meterRegistryProvider
        );

        session = mock(WebSocketSession.class);
        when(session.getUri()).thenReturn(URI.create("ws://localhost:8080/ws/voice-interview/" + SESSION_ID));
        when(session.getId()).thenReturn("ws-" + SESSION_ID);
        when(session.isOpen()).thenReturn(true);
        when(session.getPrincipal()).thenReturn(authToken(7L, UserRole.USER));
        doAnswer(invocation -> {
            sentPayloads.add(((TextMessage) invocation.getArgument(0)).getPayload());
            return null;
        }).when(session).sendMessage(any());

        when(speechGateway.isAsrReady(anyString())).thenReturn(true);
        when(speechGateway.synthesize(any(), anyString())).thenAnswer(invocation -> {
            synthesizeCalls.incrementAndGet();
            return PCM;
        });
        when(interviewService.getSession(SESSION_ID_LONG)).thenReturn(sessionEntity("java-backend"));
        when(voiceHistoryLoader.loadHistory(eq(SESSION_ID), any())).thenReturn(List.of("面试官：历史问题"));
    }

    @AfterEach
    void tearDown() {
        handler.destroy();
    }

    // ==================== 连接建立与开场 ====================

    @Test
    @DisplayName("建立连接时应放大消息上限、启动 ASR 并下发欢迎消息")
    void shouldStartAsrAndSendWelcomeOnConnect() throws Exception {
        connect();

        verify(session).setTextMessageSizeLimit(256 * 1024);
        verify(session).setBinaryMessageSizeLimit(256 * 1024);
        verify(speechGateway).startAsr(eq(SESSION_ID), any(AiSpeechRouteRequest.class), any(AsrCallbacks.class));

        JsonNode welcome = controlPayload("welcome");
        assertThat(text(welcome, "message")).contains("连接成功");
    }

    @Test
    @DisplayName("无历史对话时应自动下发开场问题文本与语音并先落库")
    void shouldSendOpeningQuestionWhenHistoryEmpty() throws Exception {
        when(voiceHistoryLoader.loadHistory(eq(SESSION_ID), any())).thenReturn(List.of());

        connect();

        String expected = properties.getOpening().getBackendQuestion();
        awaitUntil(() -> !payloadsOfType("audio").isEmpty());

        JsonNode textPayload = firstOfType("text");
        assertThat(text(textPayload, "content")).isEqualTo(expected);
        assertThat(bool(textPayload, "final")).isTrue();

        JsonNode audioPayload = firstOfType("audio");
        assertThat(text(audioPayload, "text")).isEqualTo(expected);
        byte[] wav = Base64.getDecoder().decode(text(audioPayload, "data"));
        assertThat(new String(Arrays.copyOfRange(wav, 0, 4), StandardCharsets.US_ASCII)).isEqualTo("RIFF");
        assertThat(wav).hasSize(PCM.length + 44);

        verify(interviewService).saveMessage(eq(SESSION_ID), isNull(), eq(expected));
    }

    @Test
    @DisplayName("已有历史对话时不应重复开场")
    void shouldSkipOpeningWhenHistoryExists() throws Exception {
        connect();

        sleep(300);
        verify(interviewService, never()).saveMessage(anyString(), any(), anyString());
        assertThat(payloadsOfType("text")).isEmpty();
        assertThat(payloadsOfType("audio")).isEmpty();
    }

    @Test
    @DisplayName("skillId 命中配置时应使用专属开场白")
    void shouldUseSkillSpecificOpeningQuestion() throws Exception {
        when(voiceHistoryLoader.loadHistory(eq(SESSION_ID), any())).thenReturn(List.of());
        when(interviewService.getSession(SESSION_ID_LONG)).thenReturn(sessionEntity("algorithm"));
        properties.getOpening().setSkillQuestions(new LinkedHashMap<>(Map.of("algorithm", "自定义算法开场白")));

        connect();

        awaitUntil(() -> !payloadsOfType("text").isEmpty());
        assertThat(text(firstOfType("text"), "content")).isEqualTo("自定义算法开场白");
    }

    @Test
    @DisplayName("未命中技能模板但属于算法类技能时应回退算法开场白")
    void shouldFallbackToAlgorithmOpeningQuestion() throws Exception {
        when(voiceHistoryLoader.loadHistory(eq(SESSION_ID), any())).thenReturn(List.of());
        when(interviewService.getSession(SESSION_ID_LONG)).thenReturn(sessionEntity("bytedance-backend"));

        connect();

        awaitUntil(() -> !payloadsOfType("text").isEmpty());
        assertThat(text(firstOfType("text"), "content"))
                .isEqualTo(properties.getOpening().getAlgorithmQuestion());
    }

    @Test
    @DisplayName("开场白音频预热关闭时不应触发任何 TTS 调用")
    void shouldSkipWarmupWhenDisabled() {
        properties.setOpeningAudioWarmupEnabled(false);

        handler.warmupOpeningAudioCache();

        sleep(200);
        verify(speechGateway, never()).synthesize(any(), anyString());
    }

    @Test
    @DisplayName("开场白音频预热开启时应按模板逐条合成")
    void shouldPreloadOpeningAudioWhenWarmupEnabled() {
        properties.setOpeningAudioWarmupEnabled(true);
        properties.getOpening().setSkillQuestions(new LinkedHashMap<>(Map.of("java-backend", "模板A")));

        handler.warmupOpeningAudioCache();

        awaitUntil(() -> synthesizeCalls.get() >= 3);
    }

    // ==================== 音频上行与 ASR 恢复 ====================

    @Test
    @DisplayName("收到音频消息时应解码后转发给语音网关")
    void shouldForwardDecodedAudioToGateway() throws Exception {
        connect();
        byte[] pcm = new byte[]{9, 8, 7};

        sendAudioMessage(pcm);

        ArgumentCaptor<byte[]> captor = ArgumentCaptor.forClass(byte[].class);
        verify(speechGateway).sendAsrAudio(eq(SESSION_ID), captor.capture());
        assertThat(captor.getValue()).containsExactly(9, 8, 7);
    }

    @Test
    @DisplayName("音频消息缺少 data 时应忽略且不调用网关")
    void shouldIgnoreAudioMessageWithoutData() throws Exception {
        connect();

        handler.handleTextMessage(session, new TextMessage("{\"type\":\"audio\"}"));

        verify(speechGateway, never()).sendAsrAudio(anyString(), any());
        assertThat(payloadsOfType("error")).isEmpty();
    }

    @Test
    @DisplayName("ASR 尚未就绪时应静默丢弃音频分片")
    void shouldDropAudioWhenAsrNotReady() throws Exception {
        connect();
        doThrow(new IllegalStateException("ASR session not ready: " + SESSION_ID))
                .when(speechGateway).sendAsrAudio(eq(SESSION_ID), any());

        sendAudioMessage(new byte[]{1, 2});

        verify(speechGateway, never()).restartAsr(anyString(), any(), any());
        assertThat(payloadsOfType("error")).isEmpty();
    }

    @Test
    @DisplayName("ASR 会话丢失时应重启并重试当前分片")
    void shouldRestartAsrAndRetryChunkWhenConnectionLost() throws Exception {
        connect();
        doThrow(new IllegalStateException("No active ASR session found: " + SESSION_ID))
                .doNothing()
                .when(speechGateway).sendAsrAudio(eq(SESSION_ID), any());

        sendAudioMessage(new byte[]{1, 2});

        verify(speechGateway).restartAsr(eq(SESSION_ID), any(AiSpeechRouteRequest.class), any(AsrCallbacks.class));
        verify(speechGateway, org.mockito.Mockito.times(2)).sendAsrAudio(eq(SESSION_ID), any());
        assertThat(payloadsOfType("error")).isEmpty();
    }

    @Test
    @DisplayName("ASR 重启后仍持续失败应提示前端刷新重试")
    void shouldNotifyFrontendWhenAsrStillDownAfterRestart() throws Exception {
        connect();
        doThrow(new IllegalStateException("ASR append failed: " + SESSION_ID))
                .when(speechGateway).sendAsrAudio(eq(SESSION_ID), any());

        sendAudioMessage(new byte[]{1, 2});

        awaitUntil(() -> !payloadsOfType("error").isEmpty());
        assertThat(text(firstOfType("error"), "message")).contains("语音识别连接中断");
    }

    // ==================== STT 回调与字幕 ====================

    @Test
    @DisplayName("partial 与 final 识别结果应分别下发非定稿与定稿字幕")
    void shouldSendSubtitleForPartialAndFinalResults() throws Exception {
        connect();
        AsrCallbacks callbacks = captureAsrCallbacks();

        callbacks.emitPartial("你好");
        JsonNode partial = firstOfType("subtitle");
        assertThat(text(partial, "text")).isEqualTo("你好");
        assertThat(bool(partial, "isFinal")).isFalse();

        callbacks.emitFinal("你好世界");
        JsonNode last = lastOfType("subtitle");
        assertThat(text(last, "text")).isEqualTo("你好世界");
        assertThat(bool(last, "isFinal")).isFalse();
    }

    @Test
    @DisplayName("多段 final 识别结果应合并为一条字幕")
    void shouldMergeMultipleFinalSegments() throws Exception {
        connect();
        AsrCallbacks callbacks = captureAsrCallbacks();

        callbacks.emitFinal("第一段");
        callbacks.emitFinal("第二段");

        assertThat(text(lastOfType("subtitle"), "text")).isEqualTo("第一段，第二段");
    }

    @Test
    @DisplayName("AI 说话或冷却期内应丢弃迟到的识别结果")
    void shouldDiscardLateSttResultDuringAiSpeaking() throws Exception {
        connect();
        AsrCallbacks callbacks = captureAsrCallbacks();
        when(dialogueService.chat(eq("我的回答"), any(), any())).thenReturn("AI 回复");

        handler.handleTextMessage(session, new TextMessage(
                "{\"type\":\"control\",\"action\":\"submit\",\"data\":{\"text\":\"我的回答\"}}"));
        awaitUntil(() -> !payloadsOfType("text").isEmpty());

        int subtitleCount = payloadsOfType("subtitle").size();
        callbacks.emitPartial("迟到的识别结果");

        assertThat(payloadsOfType("subtitle")).hasSize(subtitleCount);
    }

    @Test
    @DisplayName("ASR 就绪回调应下发 asr_ready 控制消息")
    void shouldSendAsrReadyControlOnCallback() throws Exception {
        connect();

        captureAsrCallbacks().emitReady();

        assertThat(text(controlPayload("asr_ready"), "message")).contains("已就绪");
    }

    @Test
    @DisplayName("ASR 错误回调应下发错误消息")
    void shouldSendErrorOnAsrCallbackError() throws Exception {
        connect();

        captureAsrCallbacks().emitError(new IllegalStateException("ASR Error [invalid/401]"));

        assertThat(text(firstOfType("error"), "message")).contains("语音识别失败");
    }

    // ==================== 控制消息 ====================

    @Test
    @DisplayName("submit 携带文本时应触发 LLM 管线并落库、下发文本与音频")
    void shouldRunLlmPipelineOnSubmitWithText() throws Exception {
        connect();
        when(dialogueService.chat(eq("我的回答"), any(), any())).thenReturn("AI 回复");

        handler.handleTextMessage(session, new TextMessage(
                "{\"type\":\"control\",\"action\":\"submit\",\"data\":{\"text\":\"我的回答\"}}"));

        awaitUntil(() -> !payloadsOfType("audio").isEmpty());
        verify(dialogueService).chat(eq("我的回答"), any(VoiceInterviewSession.class), any());
        verify(interviewService).saveMessage(SESSION_ID, "我的回答", "AI 回复");

        JsonNode textPayload = firstOfType("text");
        assertThat(text(textPayload, "content")).isEqualTo("AI 回复");
        assertThat(bool(textPayload, "final")).isTrue();

        JsonNode subtitle = lastOfType("subtitle");
        assertThat(text(subtitle, "text")).isEqualTo("我的回答");
        assertThat(bool(subtitle, "isFinal")).isTrue();
    }

    @Test
    @DisplayName("submit 未带文本时应提交 STT 合并缓冲中的内容")
    void shouldSubmitMergedSttBufferWhenNoTextProvided() throws Exception {
        connect();
        AsrCallbacks callbacks = captureAsrCallbacks();
        when(dialogueService.chat(eq("用户口述"), any(), any())).thenReturn("AI 回复");

        callbacks.emitFinal("用户口述");
        handler.handleTextMessage(session, new TextMessage("{\"type\":\"control\",\"action\":\"submit\"}"));

        awaitUntil(() -> !payloadsOfType("text").isEmpty());
        verify(dialogueService).chat(eq("用户口述"), any(VoiceInterviewSession.class), any());
    }

    @Test
    @DisplayName("submit 时合并缓冲为空不应触发 LLM")
    void shouldNotTriggerLlmWhenMergeBufferEmpty() throws Exception {
        connect();

        handler.handleTextMessage(session, new TextMessage("{\"type\":\"control\",\"action\":\"submit\"}"));

        sleep(300);
        verify(dialogueService, never()).chat(anyString(), any(), any());
        verify(interviewService, never()).saveMessage(anyString(), any(), anyString());
    }

    @Test
    @DisplayName("TTS 失败时应降级为纯文本下发")
    void shouldFallbackToTextOnlyWhenTtsFails() throws Exception {
        connect();
        when(dialogueService.chat(eq("我的回答"), any(), any())).thenReturn("AI 回复");
        when(speechGateway.synthesize(any(), anyString())).thenThrow(new RuntimeException("TTS down"));

        handler.handleTextMessage(session, new TextMessage(
                "{\"type\":\"control\",\"action\":\"submit\",\"data\":{\"text\":\"我的回答\"}}"));

        awaitUntil(() -> !payloadsOfType("text").isEmpty());
        sleep(200);
        assertThat(payloadsOfType("audio")).isEmpty();
        verify(interviewService).saveMessage(SESSION_ID, "我的回答", "AI 回复");
    }

    @Test
    @DisplayName("end_interview 与 start_phase 应委托给面试服务")
    void shouldDelegateEndInterviewAndStartPhase() throws Exception {
        connect();

        handler.handleTextMessage(session, new TextMessage("{\"type\":\"control\",\"action\":\"end_interview\"}"));
        handler.handleTextMessage(session, new TextMessage(
                "{\"type\":\"control\",\"action\":\"start_phase\",\"phase\":\"TECH\"}"));

        verify(interviewService).endSession(SESSION_ID);
        verify(interviewService).startPhase(SESSION_ID, "TECH");
    }

    @Test
    @DisplayName("控制消息缺少 action 时应下发处理失败错误")
    void shouldSendErrorWhenControlActionMissing() throws Exception {
        connect();

        handler.handleTextMessage(session, new TextMessage("{\"type\":\"control\"}"));

        assertThat(text(firstOfType("error"), "message")).contains("控制消息处理失败");
    }

    @Test
    @DisplayName("非法 JSON 消息应下发处理失败错误且不影响会话")
    void shouldSendErrorOnInvalidJson() throws Exception {
        connect();

        handler.handleTextMessage(session, new TextMessage("not-a-json"));

        assertThat(text(firstOfType("error"), "message")).contains("消息处理失败");
    }

    @Test
    @DisplayName("未知消息类型应被忽略")
    void shouldIgnoreUnknownMessageType() throws Exception {
        connect();

        handler.handleTextMessage(session, new TextMessage("{\"type\":\"ping\"}"));

        assertThat(payloadsOfType("error")).isEmpty();
        verify(speechGateway, never()).sendAsrAudio(anyString(), any());
    }

    // ==================== 流式分块 TTS ====================

    @Test
    @DisplayName("流式分块模式下应按句下发 audio_chunk 并在结束时下发 audio_complete")
    @SuppressWarnings("unchecked")
    void shouldEmitOrderedAudioChunksWhenStreamingEnabled() throws Exception {
        properties.setLlmStreamingEnabled(true);
        properties.setChunkedAudioEnabled(true);
        connect();
        when(dialogueService.chatStreamSentences(eq("我的回答"), any(), any(), any(), any()))
                .thenAnswer(invocation -> {
                    Consumer<String> onToken = invocation.getArgument(1);
                    Consumer<String> onSentence = invocation.getArgument(2);
                    onToken.accept("增量文本");
                    onSentence.accept("第一句。");
                    onSentence.accept("第二句。");
                    return "第一句。第二句。";
                });

        handler.handleTextMessage(session, new TextMessage(
                "{\"type\":\"control\",\"action\":\"submit\",\"data\":{\"text\":\"我的回答\"}}"));

        awaitUntil(() -> controlPayloadOrNull("audio_complete") != null);
        List<JsonNode> chunks = payloadsOfType("audio_chunk");
        assertThat(chunks).hasSize(2);
        assertThat(chunks.get(0).get("index").toString()).isEqualTo("0");
        assertThat(chunks.get(1).get("index").toString()).isEqualTo("1");
        // 流式模式先下发增量文本，再下发定稿整段回复
        assertThat(text(firstOfType("text"), "content")).isEqualTo("增量文本");
        assertThat(bool(firstOfType("text"), "final")).isFalse();
        assertThat(text(lastOfType("text"), "content")).isEqualTo("第一句。第二句。");
        assertThat(bool(lastOfType("text"), "final")).isTrue();
    }

    @Test
    @DisplayName("流式模式未产出句子时应回退整段 TTS")
    void shouldFallbackToFullTextTtsWhenNoSentenceProduced() throws Exception {
        properties.setLlmStreamingEnabled(true);
        properties.setChunkedAudioEnabled(true);
        connect();
        when(dialogueService.chatStreamSentences(eq("我的回答"), any(), any(), any(), any()))
                .thenReturn("完整回复");

        handler.handleTextMessage(session, new TextMessage(
                "{\"type\":\"control\",\"action\":\"submit\",\"data\":{\"text\":\"我的回答\"}}"));

        awaitUntil(() -> !payloadsOfType("audio").isEmpty());
        assertThat(payloadsOfType("audio_chunk")).isEmpty();
        assertThat(text(firstOfType("audio"), "text")).isEqualTo("完整回复");
    }

    // ==================== 连接关闭与定时任务 ====================

    @Test
    @DisplayName("连接关闭时应停止 ASR 并兜底结束进行中的会话")
    void shouldStopAsrAndEndSessionOnClose() throws Exception {
        connect();

        handler.afterConnectionClosed(session, CloseStatus.NORMAL);

        verify(speechGateway).stopAsr(SESSION_ID);
        verify(interviewService).endSessionIfInProgress(SESSION_ID);
    }

    @Test
    @DisplayName("兜底结束会话抛异常时不应向上传播")
    void shouldSwallowExceptionWhenAutoEndSessionFails() throws Exception {
        connect();
        doThrow(new RuntimeException("db down")).when(interviewService).endSessionIfInProgress(anyString());

        assertThatCode(() -> handler.afterConnectionClosed(session, CloseStatus.NORMAL))
                .doesNotThrowAnyException();
        verify(speechGateway).stopAsr(SESSION_ID);
    }

    @Test
    @DisplayName("传输错误应被记录且不抛出异常")
    void shouldNotThrowOnTransportError() throws Exception {
        connect();

        assertThatCode(() -> handler.handleTransportError(session, new RuntimeException("boom")))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("空闲超过 4 分 30 秒应下发暂停警告但不暂停会话")
    void shouldSendPauseWarningBeforeTimeout() throws Exception {
        connect();
        lastActivityTime().put(SESSION_ID, System.currentTimeMillis() - (long) (4.6 * 60 * 1000));

        handler.checkPauseTimeout();

        assertThat(controlPayloadOrNull("pause_timeout_warning")).isNotNull();
        verify(interviewService, never()).pauseSession(anyString(), anyString());
        verify(speechGateway, never()).stopAsr(anyString());
    }

    @Test
    @DisplayName("空闲超过 5 分钟应暂停会话、关闭连接并释放 ASR")
    void shouldPauseSessionOnPauseTimeout() throws Exception {
        connect();
        lastActivityTime().put(SESSION_ID, System.currentTimeMillis() - 5 * 60 * 1000 - 1_000);

        handler.checkPauseTimeout();

        assertThat(controlPayloadOrNull("pause_timeout")).isNotNull();
        verify(interviewService).pauseSession(SESSION_ID, "timeout");
        verify(session).close(CloseStatus.GOING_AWAY);
        verify(speechGateway).stopAsr(SESSION_ID);
    }

    @Test
    @DisplayName("定时清理应委托面试服务并吞掉异常")
    void shouldDelegateStaleSessionCleanup() {
        when(interviewService.cleanupStaleSessions()).thenReturn(3);

        handler.cleanupStaleSessions();
        verify(interviewService).cleanupStaleSessions();

        doThrow(new RuntimeException("db down")).when(interviewService).cleanupStaleSessions();
        assertThatCode(() -> handler.cleanupStaleSessions()).doesNotThrowAnyException();
    }

    // ==================== 连接建立与开场（补充） ====================

    @Test
    @DisplayName("ASR 启动失败时应下发初始化失败错误")
    void shouldSendErrorWhenAsrStartFailsOnConnect() throws Exception {
        doThrow(new RuntimeException("asr down"))
                .when(speechGateway).startAsr(eq(SESSION_ID), any(AiSpeechRouteRequest.class), any(AsrCallbacks.class));

        connect();

        assertThat(text(firstOfType("error"), "message")).contains("初始化语音识别失败");
    }

    @Test
    @DisplayName("启动 ASR 时应按会话用户 ID 解析语音路由")
    void shouldResolveSpeechRouteWithSessionUserId() throws Exception {
        connect();

        ArgumentCaptor<AiSpeechRouteRequest> routeCaptor = ArgumentCaptor.forClass(AiSpeechRouteRequest.class);
        verify(speechGateway).startAsr(eq(SESSION_ID), routeCaptor.capture(), any(AsrCallbacks.class));

        assertThat(routeCaptor.getValue().userId()).isEqualTo(7L);
        assertThat(routeCaptor.getValue().scene()).isEqualTo(AiSpeechRouteRequest.SCENE_VOICE_INTERVIEW);
    }

    @Test
    @DisplayName("历史加载异常时应按空历史处理并照常开场")
    void shouldTreatHistoryAsEmptyWhenLoaderThrows() throws Exception {
        when(voiceHistoryLoader.loadHistory(eq(SESSION_ID), any())).thenThrow(new RuntimeException("db down"));

        connect();

        awaitUntil(() -> !payloadsOfType("text").isEmpty());
        assertThat(text(firstOfType("text"), "content"))
                .isEqualTo(properties.getOpening().getBackendQuestion());
    }

    @Test
    @DisplayName("sessionId 非数字或会话不存在时应拒绝 WebSocket 连接且不启动 ASR")
    void shouldRejectConnectionWhenSessionIdNotNumeric() throws Exception {
        WebSocketSession other = mock(WebSocketSession.class);
        when(other.getUri()).thenReturn(URI.create("ws://localhost:8080/ws/voice-interview/abc"));
        when(other.getId()).thenReturn("ws-abc");
        when(other.isOpen()).thenReturn(true);
        when(other.getPrincipal()).thenReturn(authToken(7L, UserRole.USER));
        doAnswer(invocation -> {
            sentPayloads.add(((TextMessage) invocation.getArgument(0)).getPayload());
            return null;
        }).when(other).sendMessage(any());

        handler.afterConnectionEstablished(other);

        verify(speechGateway, never()).startAsr(anyString(), any(), any());
        verify(other).close(any(CloseStatus.class));
        assertThat(text(firstOfType("error"), "message")).contains("会话不存在");
    }

    @Test
    @DisplayName("防 IDOR：非会话归属普通用户连接应以 POLICY_VIOLATION 拒绝且不启动 ASR")
    void shouldRejectCrossUserWebSocketAccess() throws Exception {
        when(session.getPrincipal()).thenReturn(authToken(999L, UserRole.USER));

        connect();

        verify(speechGateway, never()).startAsr(anyString(), any(), any());
        ArgumentCaptor<CloseStatus> statusCaptor = ArgumentCaptor.forClass(CloseStatus.class);
        verify(session).close(statusCaptor.capture());
        assertThat(statusCaptor.getValue().getCode()).isEqualTo(CloseStatus.POLICY_VIOLATION.getCode());
        assertThat(text(firstOfType("error"), "message")).contains("无权访问");
    }

    @Test
    @DisplayName("未认证 WebSocket 连接应被拒绝且不启动 ASR")
    void shouldRejectUnauthenticatedWebSocketConnection() throws Exception {
        when(session.getPrincipal()).thenReturn(null);

        connect();

        verify(speechGateway, never()).startAsr(anyString(), any(), any());
        ArgumentCaptor<CloseStatus> statusCaptor = ArgumentCaptor.forClass(CloseStatus.class);
        verify(session).close(statusCaptor.capture());
        assertThat(statusCaptor.getValue().getCode()).isEqualTo(CloseStatus.POLICY_VIOLATION.getCode());
    }

    @Test
    @DisplayName("管理员应允许连接他人的语音面试会话")
    void shouldAllowAdminToConnectVoiceSession() throws Exception {
        when(session.getPrincipal()).thenReturn(authToken(1L, UserRole.ADMIN));

        connect();

        verify(speechGateway).startAsr(eq(SESSION_ID), any(AiSpeechRouteRequest.class), any(AsrCallbacks.class));
        assertThat(controlPayloadOrNull("welcome")).isNotNull();
    }

    @Test
    @DisplayName("开场白合成应显式透传会话 userId 且绑定 AiUserScope")
    void shouldPropagateSessionUserIdForOpeningTts() throws Exception {
        when(voiceHistoryLoader.loadHistory(eq(SESSION_ID), any())).thenReturn(List.of());
        AtomicLong observedScopedUserId = new AtomicLong(-1L);
        ArgumentCaptor<AiSpeechRouteRequest> ttsRouteCaptor = ArgumentCaptor.forClass(AiSpeechRouteRequest.class);
        when(speechGateway.synthesize(ttsRouteCaptor.capture(), anyString())).thenAnswer(invocation -> {
            Long scoped = AiUserScope.currentUserId();
            observedScopedUserId.set(scoped != null ? scoped : -1L);
            synthesizeCalls.incrementAndGet();
            return PCM;
        });

        connect();

        awaitUntil(() -> !payloadsOfType("audio").isEmpty());
        assertThat(ttsRouteCaptor.getValue().userId()).isEqualTo(7L);
        assertThat(observedScopedUserId.get()).isEqualTo(7L);
    }

    @Test
    @DisplayName("启动预热开场白音频应显式使用 SYSTEM_OWNER_KEY 且绑定 AiUserScope")
    void shouldUseSystemOwnerKeyDuringOpeningAudioWarmup() {
        AtomicLong observedScopedUserId = new AtomicLong(-1L);
        ArgumentCaptor<AiSpeechRouteRequest> ttsRouteCaptor = ArgumentCaptor.forClass(AiSpeechRouteRequest.class);
        when(speechGateway.synthesize(ttsRouteCaptor.capture(), anyString())).thenAnswer(invocation -> {
            Long scoped = AiUserScope.currentUserId();
            observedScopedUserId.set(scoped != null ? scoped : -1L);
            return PCM;
        });

        ReflectionTestUtils.invokeMethod(handler, "preloadOpeningAudio", "开场预热测试文案");

        assertThat(ttsRouteCaptor.getValue().userId()).isEqualTo(AiUserContext.SYSTEM_OWNER_KEY);
        assertThat(observedScopedUserId.get()).isEqualTo(AiUserContext.SYSTEM_OWNER_KEY);
    }

    // ==================== ASR 就绪检查与重连 ====================

    @Test
    @DisplayName("ASR 未就绪时应下发重连状态并重启识别会话")
    void shouldSendReconnectingStatusAndRestartWhenAsrNotReady() throws Exception {
        connect();
        when(speechGateway.isAsrReady(anyString())).thenReturn(false);

        invokeAsrReadyCheck(0);

        assertThat(text(controlPayload("asr_reconnecting"), "message")).contains("自动重连");
        verify(speechGateway).restartAsr(eq(SESSION_ID), any(AiSpeechRouteRequest.class), any(AsrCallbacks.class));
    }

    @Test
    @DisplayName("ASR 重试次数耗尽后应下发准备超时错误且不再重启")
    void shouldSendTimeoutErrorWhenAsrRetriesExhausted() throws Exception {
        connect();
        when(speechGateway.isAsrReady(anyString())).thenReturn(false);

        invokeAsrReadyCheck(2);

        assertThat(text(firstOfType("error"), "message")).contains("语音识别连接准备超时");
        verify(speechGateway, never()).restartAsr(anyString(), any(), any());
    }

    @Test
    @DisplayName("连接已关闭时不应触发 ASR 重连")
    void shouldSkipAsrReadyCheckWhenSessionClosed() throws Exception {
        connect();
        when(session.isOpen()).thenReturn(false);
        when(speechGateway.isAsrReady(anyString())).thenReturn(false);

        invokeAsrReadyCheck(0);

        verify(speechGateway, never()).restartAsr(anyString(), any(), any());
        assertThat(payloadsOfType("error")).isEmpty();
    }

    // ==================== 音频上行（补充） ====================

    @Test
    @DisplayName("AI 说话期间应丢弃麦克风音频")
    void shouldDropAudioWhileAiSpeaking() throws Exception {
        connect();
        setAiSpeaking(true);

        sendAudioMessage(new byte[]{1, 2, 3});

        verify(speechGateway, never()).sendAsrAudio(anyString(), any());
        assertThat(payloadsOfType("error")).isEmpty();
    }

    @Test
    @DisplayName("AI 语音冷却期内应丢弃麦克风音频")
    void shouldDropAudioDuringAiSpeakCooldown() throws Exception {
        connect();
        setAiSpeakEndAt(System.currentTimeMillis() + 5_000);

        sendAudioMessage(new byte[]{1, 2, 3});

        verify(speechGateway, never()).sendAsrAudio(anyString(), any());
        assertThat(payloadsOfType("error")).isEmpty();
    }

    @Test
    @DisplayName("语音服务鉴权失败应映射为友好的认证错误提示")
    void shouldMapAuthFailureToFriendlyMessage() throws Exception {
        connect();
        doThrow(new RuntimeException("wrap", new IllegalStateException("403 ACCESS_DENIED")))
                .when(speechGateway).sendAsrAudio(eq(SESSION_ID), any());

        sendAudioMessage(new byte[]{1, 2});

        assertThat(text(firstOfType("error"), "message")).contains("认证失败");
    }

    @Test
    @DisplayName("语音服务连接超时应映射为超时提示")
    void shouldMapTimeoutToFriendlyMessage() throws Exception {
        connect();
        doThrow(new RuntimeException("wrap", new IllegalStateException("channel inactive")))
                .when(speechGateway).sendAsrAudio(eq(SESSION_ID), any());

        sendAudioMessage(new byte[]{1, 2});

        assertThat(text(firstOfType("error"), "message")).contains("连接超时");
    }

    // ==================== STT 回调与字幕（补充） ====================

    @Test
    @DisplayName("重复或包含关系的 final 分段应去重合并")
    void shouldDedupeOverlappingFinalSegments() throws Exception {
        connect();
        AsrCallbacks callbacks = captureAsrCallbacks();

        callbacks.emitFinal("重复");
        callbacks.emitFinal("重复");
        callbacks.emitFinal("重复内容");

        assertThat(text(lastOfType("subtitle"), "text")).isEqualTo("重复内容");
    }

    @Test
    @DisplayName("前一段以句号结尾时应以空格拼接下一段")
    void shouldJoinSegmentsWithSpaceAfterSentenceEnd() throws Exception {
        connect();
        AsrCallbacks callbacks = captureAsrCallbacks();

        callbacks.emitFinal("第一段。");
        callbacks.emitFinal("第二段");

        assertThat(text(lastOfType("subtitle"), "text")).isEqualTo("第一段。 第二段");
    }

    @Test
    @DisplayName("partial 字幕应叠加在已确认的合并缓冲之上")
    void shouldPreviewPartialOnTopOfConfirmedBuffer() throws Exception {
        connect();
        AsrCallbacks callbacks = captureAsrCallbacks();

        callbacks.emitFinal("已确认");
        callbacks.emitPartial("增量");

        assertThat(text(lastOfType("subtitle"), "text")).isEqualTo("已确认，增量");
    }

    @Test
    @DisplayName("连接关闭后迟到的识别回调不应再下发字幕")
    void shouldIgnoreSttCallbackAfterConnectionClosed() throws Exception {
        connect();
        AsrCallbacks callbacks = captureAsrCallbacks();
        handler.afterConnectionClosed(session, CloseStatus.NORMAL);

        callbacks.emitFinal("迟到的识别结果");

        assertThat(payloadsOfType("subtitle")).isEmpty();
    }

    // ==================== LLM + TTS 管线（补充） ====================

    @Test
    @DisplayName("submit 时会话实体不存在应下发会话不存在错误")
    void shouldSendErrorWhenSessionEntityMissingOnSubmit() throws Exception {
        connect();
        when(interviewService.getSession(SESSION_ID_LONG)).thenReturn(null);

        submitWithText("我的回答");

        awaitUntil(() -> !payloadsOfType("error").isEmpty());
        assertThat(text(firstOfType("error"), "message")).contains("会话不存在");
        verify(dialogueService, never()).chat(anyString(), any(), any());
    }

    @Test
    @DisplayName("LLM 调用异常应下发 AI 响应失败错误且不落库")
    void shouldSendErrorWhenLlmFails() throws Exception {
        connect();
        when(dialogueService.chat(eq("我的回答"), any(), any())).thenThrow(new RuntimeException("llm down"));

        submitWithText("我的回答");

        awaitUntil(() -> !payloadsOfType("error").isEmpty());
        assertThat(text(firstOfType("error"), "message")).contains("AI响应失败");
        verify(interviewService, never()).saveMessage(anyString(), any(), anyString());
    }

    @Test
    @DisplayName("连接已关闭时 submit 不应触发 LLM 管线")
    void shouldSkipLlmWhenSessionClosedOnSubmit() throws Exception {
        connect();
        when(session.isOpen()).thenReturn(false);

        submitWithText("我的回答");

        sleep(300);
        verify(dialogueService, never()).chat(anyString(), any(), any());
        assertThat(payloadsOfType("text")).isEmpty();
    }

    @Test
    @DisplayName("TTS 返回空音频时应仅下发文本")
    void shouldNotSendAudioWhenTtsReturnsEmpty() throws Exception {
        connect();
        when(dialogueService.chat(eq("我的回答"), any(), any())).thenReturn("AI 回复");
        when(speechGateway.synthesize(any(), anyString())).thenReturn(new byte[0]);

        submitWithText("我的回答");

        awaitUntil(() -> !payloadsOfType("text").isEmpty());
        sleep(200);
        assertThat(payloadsOfType("audio")).isEmpty();
    }

    @Test
    @DisplayName("TTS 返回 null 时应视为空音频且不抛异常")
    void shouldTreatNullTtsResultAsEmpty() throws Exception {
        connect();
        when(dialogueService.chat(eq("我的回答"), any(), any())).thenReturn("AI 回复");
        when(speechGateway.synthesize(any(), anyString())).thenReturn(null);

        submitWithText("我的回答");

        awaitUntil(() -> !payloadsOfType("text").isEmpty());
        sleep(200);
        assertThat(payloadsOfType("audio")).isEmpty();
        assertThat(payloadsOfType("error")).isEmpty();
    }

    @Test
    @DisplayName("下发的音频应为 24kHz 单声道 16bit 的 WAV 封装")
    void shouldWrapPcmIntoWavHeader() throws Exception {
        connect();
        when(dialogueService.chat(eq("我的回答"), any(), any())).thenReturn("AI 回复");

        submitWithText("我的回答");

        awaitUntil(() -> !payloadsOfType("audio").isEmpty());
        byte[] wav = Base64.getDecoder().decode(text(firstOfType("audio"), "data"));

        assertThat(new String(Arrays.copyOfRange(wav, 0, 4), StandardCharsets.US_ASCII)).isEqualTo("RIFF");
        assertThat(new String(Arrays.copyOfRange(wav, 8, 12), StandardCharsets.US_ASCII)).isEqualTo("WAVE");
        assertThat(readIntLE(wav, 4)).isEqualTo(PCM.length + 36);
        assertThat(readShortLE(wav, 20)).isEqualTo(1);
        assertThat(readShortLE(wav, 22)).isEqualTo(1);
        assertThat(readIntLE(wav, 24)).isEqualTo(24_000);
        assertThat(readIntLE(wav, 28)).isEqualTo(24_000 * 2);
        assertThat(readShortLE(wav, 32)).isEqualTo(2);
        assertThat(readShortLE(wav, 34)).isEqualTo(16);
        assertThat(readIntLE(wav, 40)).isEqualTo(PCM.length);
        assertThat(Arrays.copyOfRange(wav, 44, wav.length)).isEqualTo(PCM);
    }

    @Test
    @DisplayName("指标注册表可用时应记录本轮成功指标")
    void shouldRecordTurnMetricsWhenRegistryAvailable() throws Exception {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        when(meterRegistryProvider.getIfAvailable()).thenReturn(registry);
        connect();
        when(dialogueService.chat(eq("我的回答"), any(), any())).thenReturn("AI 回复");

        submitWithText("我的回答");

        awaitUntil(() -> registry.find("app.voice.interview.turn.completed").counter() != null);
        assertThat(registry.find("app.voice.interview.turn.completed").counter().count()).isEqualTo(1.0);
        assertThat(registry.find("app.voice.interview.llm.calls").counter().count()).isEqualTo(1.0);
        assertThat(registry.find("app.voice.interview.llm.duration").timer()).isNotNull();
        assertThat(registry.find("app.voice.interview.tts.duration").timer()).isNotNull();
    }

    // ==================== 流式 TTS（补充） ====================

    @Test
    @DisplayName("流式但未启用分块时应合并各句音频一次性下发")
    @SuppressWarnings("unchecked")
    void shouldMergeSentenceAudioWhenChunkedDisabled() throws Exception {
        properties.setLlmStreamingEnabled(true);
        properties.setChunkedAudioEnabled(false);
        connect();
        when(dialogueService.chatStreamSentences(eq("我的回答"), any(), any(), any(), any()))
                .thenAnswer(invocation -> {
                    Consumer<String> onSentence = invocation.getArgument(2);
                    onSentence.accept("第一句。");
                    onSentence.accept("第二句。");
                    return "第一句。第二句。";
                });

        submitWithText("我的回答");

        awaitUntil(() -> !payloadsOfType("audio").isEmpty());
        assertThat(payloadsOfType("audio_chunk")).isEmpty();
        assertThat(text(firstOfType("audio"), "text")).isEqualTo("第一句。第二句。");
        verify(speechGateway, times(2)).synthesize(any(), anyString());

        byte[] wav = Base64.getDecoder().decode(text(firstOfType("audio"), "data"));
        assertThat(wav).hasSize(PCM.length * 2 + 44);
    }

    @Test
    @DisplayName("流式合并模式下句子 TTS 全部为空时应不下发任何音频")
    @SuppressWarnings("unchecked")
    void shouldSkipAudioWhenAllSentenceTtsReturnEmpty() throws Exception {
        properties.setLlmStreamingEnabled(true);
        properties.setChunkedAudioEnabled(false);
        connect();
        when(speechGateway.synthesize(any(), anyString())).thenReturn(new byte[0]);
        when(dialogueService.chatStreamSentences(eq("我的回答"), any(), any(), any(), any()))
                .thenAnswer(invocation -> {
                    Consumer<String> onSentence = invocation.getArgument(2);
                    onSentence.accept("第一句。");
                    onSentence.accept("第二句。");
                    return "第一句。第二句。";
                });

        submitWithText("我的回答");

        awaitUntil(() -> !payloadsOfType("text").isEmpty());
        sleep(300);
        assertThat(payloadsOfType("audio")).isEmpty();
        assertThat(payloadsOfType("audio_chunk")).isEmpty();
    }

    @Test
    @DisplayName("分块模式下单句 TTS 失败应跳过该句并保序下发其余分块")
    @SuppressWarnings("unchecked")
    void shouldSkipFailedSentenceChunkAndKeepOrder() throws Exception {
        properties.setLlmStreamingEnabled(true);
        properties.setChunkedAudioEnabled(true);
        connect();
        when(speechGateway.synthesize(any(), eq("失败句。"))).thenThrow(new RuntimeException("tts down"));
        when(speechGateway.synthesize(any(), eq("成功句。"))).thenReturn(PCM);
        when(dialogueService.chatStreamSentences(eq("我的回答"), any(), any(), any(), any()))
                .thenAnswer(invocation -> {
                    Consumer<String> onSentence = invocation.getArgument(2);
                    onSentence.accept("失败句。");
                    onSentence.accept("成功句。");
                    return "失败句。成功句。";
                });

        submitWithText("我的回答");

        awaitUntil(() -> controlPayloadOrNull("audio_complete") != null);
        List<JsonNode> chunks = payloadsOfType("audio_chunk");
        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0).get("index").toString()).isEqualTo("1");
        assertThat(bool(chunks.get(0), "isLast")).isFalse();
    }

    // ==================== 暂停超时（补充） ====================

    @Test
    @DisplayName("连接已关闭时暂停超时仍应落库并释放 ASR 但不发送消息")
    void shouldPauseWithoutMessageWhenSessionClosed() throws Exception {
        connect();
        when(session.isOpen()).thenReturn(false);
        lastActivityTime().put(SESSION_ID, System.currentTimeMillis() - 5 * 60 * 1000 - 1_000);

        handler.checkPauseTimeout();

        verify(interviewService).pauseSession(SESSION_ID, "timeout");
        verify(speechGateway).stopAsr(SESSION_ID);
        assertThat(controlPayloadOrNull("pause_timeout")).isNull();
    }

    // ==================== 测试辅助 ====================

    private VoiceInterviewSession sessionEntity(String skillId) {
        return VoiceInterviewSession.builder()
                .id(SESSION_ID_LONG)
                .userId("7")
                .skillId(skillId)
                .aiProvider("openai")
                .build();
    }

    private UsernamePasswordAuthenticationToken authToken(long userId, UserRole role) {
        AuthenticatedUser principal = new AuthenticatedUser(userId, "user-" + userId, role);
        return new UsernamePasswordAuthenticationToken(principal, null, principal.toAuthorities());
    }

    private void connect() throws Exception {
        handler.afterConnectionEstablished(session);
    }

    private void sendAudioMessage(byte[] pcm) {
        String base64 = Base64.getEncoder().encodeToString(pcm);
        handler.handleTextMessage(session, new TextMessage(
                "{\"type\":\"audio\",\"data\":\"" + base64 + "\"}"));
    }

    private void submitWithText(String text) {
        handler.handleTextMessage(session, new TextMessage(
                "{\"type\":\"control\",\"action\":\"submit\",\"data\":{\"text\":\"" + text + "\"}}"));
    }

    private void invokeAsrReadyCheck(int retryCount) {
        ReflectionTestUtils.invokeMethod(handler, "checkAsrReadyOrRetry", SESSION_ID, session, retryCount);
    }

    private Object sessionState() {
        Map<?, ?> states = (Map<?, ?>) ReflectionTestUtils.getField(handler, "sessionStates");
        assertThat(states).as("未找到 sessionStates").isNotNull();
        Object state = states.get(SESSION_ID);
        assertThat(state).as("未找到会话状态").isNotNull();
        return state;
    }

    private void setAiSpeaking(boolean speaking) {
        AtomicBoolean aiSpeaking = (AtomicBoolean) ReflectionTestUtils.getField(sessionState(), "aiSpeaking");
        aiSpeaking.set(speaking);
    }

    private void setAiSpeakEndAt(long epochMillis) {
        AtomicLong aiSpeakEndAt = (AtomicLong) ReflectionTestUtils.getField(sessionState(), "aiSpeakEndAt");
        aiSpeakEndAt.set(epochMillis);
    }

    private static int readIntLE(byte[] buf, int pos) {
        return (buf[pos] & 0xFF)
                | ((buf[pos + 1] & 0xFF) << 8)
                | ((buf[pos + 2] & 0xFF) << 16)
                | ((buf[pos + 3] & 0xFF) << 24);
    }

    private static int readShortLE(byte[] buf, int pos) {
        return (buf[pos] & 0xFF) | ((buf[pos + 1] & 0xFF) << 8);
    }

    private AsrCallbacks captureAsrCallbacks() {
        ArgumentCaptor<AsrCallbacks> captor = ArgumentCaptor.forClass(AsrCallbacks.class);
        verify(speechGateway).startAsr(eq(SESSION_ID), any(AiSpeechRouteRequest.class), captor.capture());
        return captor.getValue();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Long> lastActivityTime() {
        return (Map<String, Long>) ReflectionTestUtils.getField(handler, "lastActivityTime");
    }

    private List<JsonNode> payloadsOfType(String type) {
        List<JsonNode> result = new ArrayList<>();
        for (String payload : sentPayloads) {
            JsonNode node = jsonMapper.readTree(payload);
            if (node != null && type.equals(text(node, "type"))) {
                result.add(node);
            }
        }
        return result;
    }

    private JsonNode firstOfType(String type) {
        List<JsonNode> nodes = payloadsOfType(type);
        assertThat(nodes).as("未收到 type=%s 的消息", type).isNotEmpty();
        return nodes.get(0);
    }

    private JsonNode lastOfType(String type) {
        List<JsonNode> nodes = payloadsOfType(type);
        assertThat(nodes).as("未收到 type=%s 的消息", type).isNotEmpty();
        return nodes.get(nodes.size() - 1);
    }

    private JsonNode controlPayloadOrNull(String action) {
        for (JsonNode node : payloadsOfType("control")) {
            if (action.equals(text(node, "action"))) {
                return node;
            }
        }
        return null;
    }

    private JsonNode controlPayload(String action) {
        JsonNode node = controlPayloadOrNull(action);
        assertThat(node).as("未收到 action=%s 的控制消息", action).isNotNull();
        return node;
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? null : value.asString();
    }

    private boolean bool(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value != null && "true".equalsIgnoreCase(value.toString());
    }

    private void awaitUntil(BooleanSupplier condition) {
        long deadline = System.currentTimeMillis() + AWAIT_TIMEOUT_MS;
        while (System.currentTimeMillis() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            sleep(20);
        }
        throw new AssertionError("条件在 " + AWAIT_TIMEOUT_MS + "ms 内未满足，已发送消息：" + sentPayloads);
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
