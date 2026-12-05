package com.manbo.modules.voiceinterview.handler;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.manbo.modules.voiceinterview.speech.QwenAsrService;
import com.manbo.modules.voiceinterview.speech.QwenTtsService;
import com.manbo.modules.voiceinterview.config.VoiceInterviewProperties;
import com.manbo.modules.voiceinterview.context.VoiceHistoryLoader;
import com.manbo.modules.voiceinterview.service.VoiceInterviewDialogueService;
import com.manbo.modules.voiceinterview.service.VoiceInterviewService;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.json.JsonMapper;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class VoiceInterviewWebSocketHandlerTest {

    private final JsonMapper jsonMapper = new JsonMapper();
    @Mock
    private QwenAsrService sttService;
    @Mock
    private QwenTtsService ttsService;
    @Mock
    private VoiceInterviewDialogueService voiceInterviewDialogueService;
    @Mock
    private VoiceInterviewService voiceInterviewService;
    @Mock
    private VoiceHistoryLoader voiceHistoryLoader;
    @Mock
    private ObjectProvider<MeterRegistry> meterRegistryProvider;

    private VoiceInterviewWebSocketHandler handler;

    @AfterEach
    void tearDown() {
        if (handler != null) {
            handler.destroy();
        }
    }

    @Test
    @DisplayName("默认关闭开场音频预热，应用启动时不调用云端 TTS")
    void shouldNotWarmupOpeningAudioByDefault() throws InterruptedException {
        VoiceInterviewProperties properties = new VoiceInterviewProperties();
        CountDownLatch ttsCalled = new CountDownLatch(1);
        lenient().when(ttsService.synthesize(anyString())).thenAnswer(invocation -> {
            ttsCalled.countDown();
            return new byte[0];
        });
        handler = newHandler(properties);

        assertThat(properties.isOpeningAudioWarmupEnabled()).isFalse();

        handler.warmupOpeningAudioCache();

        assertThat(ttsCalled.await(300, TimeUnit.MILLISECONDS)).isFalse();
    }

    @Test
    @DisplayName("显式开启开场音频预热后才调用云端 TTS")
    void shouldWarmupOpeningAudioWhenExplicitlyEnabled() throws InterruptedException {
        VoiceInterviewProperties properties = new VoiceInterviewProperties();
        properties.setOpeningAudioWarmupEnabled(true);
        properties.getOpening().setSkillQuestions(Map.of("java-backend", "你好，开始面试。"));
        properties.getOpening().setAlgorithmQuestion("");
        properties.getOpening().setBackendQuestion("");
        CountDownLatch ttsCalled = new CountDownLatch(1);
        when(ttsService.synthesize("你好，开始面试。")).thenAnswer(invocation -> {
            ttsCalled.countDown();
            return new byte[0];
        });
        handler = newHandler(properties);

        handler.warmupOpeningAudioCache();

        assertThat(ttsCalled.await(1, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    @DisplayName("上一轮提交后到达的临时字幕不会推送到当前轮")
    void shouldIgnoreLatePartialAfterPreviousTurnWasSubmitted() throws Exception {
        WebSocketSession session = mock(WebSocketSession.class);
        handler = newHandler(new VoiceInterviewProperties(), new JsonMapper());
        prepareSttState("49", session, true);

        invokeHandleSttResult("49", "这是上一轮回答", false);

        verify(session, never()).sendMessage(any(TextMessage.class));
    }

    @Test
    @DisplayName("上一轮处理完成后当前轮临时字幕可以正常推送")
    void shouldSendPartialForCurrentTurnWhenNotProcessing() throws Exception {
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.isOpen()).thenReturn(true);
        handler = newHandler(new VoiceInterviewProperties(), new JsonMapper());
        prepareSttState("49", session, false);

        invokeHandleSttResult("49", "这是当前轮回答", false);

        ArgumentCaptor<TextMessage> messageCaptor = ArgumentCaptor.forClass(TextMessage.class);
        verify(session).sendMessage(messageCaptor.capture());
        assertThat(messageCaptor.getValue().getPayload())
                .contains("\"type\":\"subtitle\"")
                .contains("这是当前轮回答");
    }

    private VoiceInterviewWebSocketHandler newHandler(VoiceInterviewProperties properties) {
        return newHandler(properties, jsonMapper);
    }

    private VoiceInterviewWebSocketHandler newHandler(
            VoiceInterviewProperties properties,
            JsonMapper jsonMapper) {
        return new VoiceInterviewWebSocketHandler(
                jsonMapper,
                sttService,
                ttsService,
                voiceInterviewDialogueService,
                voiceInterviewService,
                voiceHistoryLoader,
                properties,
                meterRegistryProvider
        );
    }

    private void prepareSttState(
            String sessionId,
            WebSocketSession session,
            boolean processing) throws Exception {
        fieldMap("sessions").put(sessionId, session);

        Class<?> stateType = Class.forName(
                VoiceInterviewWebSocketHandler.class.getName() + "$SessionState");
        Constructor<?> constructor = stateType.getDeclaredConstructor();
        constructor.setAccessible(true);
        Object state = constructor.newInstance();
        Method isProcessing = stateType.getDeclaredMethod("isProcessing");
        isProcessing.setAccessible(true);
        ((AtomicBoolean) isProcessing.invoke(state)).set(processing);
        fieldMap("sessionStates").put(sessionId, state);
    }

    private void invokeHandleSttResult(
            String sessionId,
            String text,
            boolean finalSegment) throws Exception {
        Method method = VoiceInterviewWebSocketHandler.class.getDeclaredMethod(
                "handleSttResult", String.class, String.class, boolean.class);
        method.setAccessible(true);
        method.invoke(handler, sessionId, text, finalSegment);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> fieldMap(String fieldName) throws Exception {
        Field field = VoiceInterviewWebSocketHandler.class.getDeclaredField(fieldName);
        field.setAccessible(true);
        return (Map<String, Object>) field.get(handler);
    }

    @Nested
    @DisplayName("STT 日志隐私")
    class SttLogPrivacy {

        private final Logger handlerLogger =
                (Logger) LoggerFactory.getLogger(VoiceInterviewWebSocketHandler.class);
        private final ListAppender<ILoggingEvent> logAppender = new ListAppender<>();
        private ch.qos.logback.classic.Level originalLevel;

        @BeforeEach
        void setUpAppender() {
            originalLevel = handlerLogger.getLevel();
            handlerLogger.setLevel(ch.qos.logback.classic.Level.DEBUG);
            logAppender.start();
            handlerLogger.addAppender(logAppender);
        }

        @AfterEach
        void tearDownAppender() {
            handlerLogger.setLevel(originalLevel);
            handlerLogger.detachAppender(logAppender);
        }

        @Test
        @DisplayName("迟到与最终转写片段日志不包含转写原文，只记录长度")
        void shouldNotLogSttText() throws Exception {
            String lateMarker = "迟到转写敏感标记MARKER-STT-LATE-2e9b";
            String finalMarker = "最终转写敏感标记MARKER-STT-FINAL-c47a";
            WebSocketSession session = mock(WebSocketSession.class);
            when(session.isOpen()).thenReturn(true);
            handler = newHandler(new VoiceInterviewProperties(), new JsonMapper());
            prepareSttState("51", session, true);

            invokeHandleSttResult("51", lateMarker, false);

            prepareSttState("52", session, false);
            invokeHandleSttResult("52", finalMarker, true);

            StringBuilder logs = new StringBuilder();
            for (ILoggingEvent event : logAppender.list) {
                logs.append(event.getFormattedMessage()).append('\n');
            }
            assertThat(logs.toString()).doesNotContain(lateMarker);
            assertThat(logs.toString()).doesNotContain(finalMarker);
            assertThat(logs.toString()).contains("textLength=" + lateMarker.length());
            assertThat(logs.toString()).contains("textLength=" + finalMarker.length());
        }
    }
}
