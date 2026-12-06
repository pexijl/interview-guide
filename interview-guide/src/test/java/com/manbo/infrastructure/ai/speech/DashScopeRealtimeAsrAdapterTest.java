package com.manbo.infrastructure.ai.speech;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.infrastructure.ai.model.AiModelType;
import com.manbo.infrastructure.ai.model.AiProtocol;
import com.manbo.infrastructure.ai.model.AiScope;
import com.manbo.infrastructure.ai.model.ProviderTestResult;
import com.manbo.infrastructure.ai.port.AiModelSnapshot;
import com.manbo.infrastructure.ai.port.AiProviderSnapshot;
import com.manbo.infrastructure.ai.runtime.ResolvedAiConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.json.JsonMapper;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link DashScopeRealtimeAsrAdapter} 单元测试。
 *
 * <p>覆盖协议元数据、转写文本提取、入库参数校验、会话参数解析、错误文案格式化、
 * 打开会话与探活的前置校验，以及会话句柄的状态判定、关闭幂等与服务端事件分发。
 * 真实 WebSocket 握手链路不在本测试范围内。</p>
 */
@DisplayName("DashScope 实时 ASR 协议适配器")
class DashScopeRealtimeAsrAdapterTest {

    private static final String ADAPTER_CLASS = "com.manbo.infrastructure.ai.speech.DashScopeRealtimeAsrAdapter";
    private static final String BASE_URL = "wss://dashscope.aliyuncs.com/api-ws/v1";
    private static final String SESSION_ID = "1001";

    private final JsonMapper jsonMapper = JsonMapper.builder().build();
    private final List<String> finals = new ArrayList<>();
    private final List<String> partials = new ArrayList<>();
    private final List<Throwable> errors = new ArrayList<>();
    private final AtomicInteger closedCount = new AtomicInteger();

    private DashScopeRealtimeAsrAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = new DashScopeRealtimeAsrAdapter(jsonMapper);
    }

    // ==================== 协议元数据 ====================

    @Test
    @DisplayName("应声明 ALIYUN_ASR_REALTIME 协议与 WebSocket 默认端点")
    void shouldExposeRealtimeAsrDescriptor() {
        assertThat(adapter.protocol()).isEqualTo(AiProtocol.ALIYUN_ASR_REALTIME.name());

        var descriptor = adapter.descriptor();
        assertThat(descriptor.protocol()).isEqualTo(AiProtocol.ALIYUN_ASR_REALTIME.name());
        assertThat(descriptor.displayName()).contains("ASR");
        assertThat(descriptor.apiKeyRequired()).isTrue();
        assertThat(descriptor.defaultBaseUrl()).isEqualTo(BASE_URL);
        assertThat(descriptor.defaultEndpointPath()).isEqualTo("/realtime");
        assertThat(descriptor.supportedModelTypes()).containsExactly(AiModelType.ASR);
        assertThat(descriptor.allowedSchemes()).containsExactlyInAnyOrder("ws", "wss");
    }

    // ==================== 转写文本提取 ====================

    @Test
    @DisplayName("transcript 字段为字符串时应直接返回")
    void shouldExtractTranscriptField() {
        assertThat(DashScopeRealtimeAsrAdapter.extractTranscriptPayload(node("{\"transcript\":\"你好\"}")))
                .isEqualTo("你好");
    }

    @Test
    @DisplayName("text 与 stash 应拼接为增量文本")
    void shouldConcatenateTextAndStash() {
        assertThat(DashScopeRealtimeAsrAdapter.extractTranscriptPayload(node("{\"text\":\"你\",\"stash\":\"好\"}")))
                .isEqualTo("你好");
        assertThat(DashScopeRealtimeAsrAdapter.extractTranscriptPayload(node("{\"text\":\"只有前缀\"}")))
                .isEqualTo("只有前缀");
        assertThat(DashScopeRealtimeAsrAdapter.extractTranscriptPayload(node("{\"stash\":\"只有后缀\"}")))
                .isEqualTo("只有后缀");
    }

    @Test
    @DisplayName("delta 为字符串或对象时应分别取文本")
    void shouldExtractDeltaVariants() {
        assertThat(DashScopeRealtimeAsrAdapter.extractTranscriptPayload(node("{\"delta\":\"增量\"}")))
                .isEqualTo("增量");
        assertThat(DashScopeRealtimeAsrAdapter.extractTranscriptPayload(node("{\"delta\":{\"text\":\"增量文本\"}}")))
                .isEqualTo("增量文本");
        assertThat(DashScopeRealtimeAsrAdapter.extractTranscriptPayload(node("{\"delta\":{\"transcript\":\"增量转写\"}}")))
                .isEqualTo("增量转写");
    }

    @Test
    @DisplayName("item.transcript 应作为兜底来源")
    void shouldExtractItemTranscript() {
        assertThat(DashScopeRealtimeAsrAdapter.extractTranscriptPayload(node("{\"item\":{\"transcript\":\"条目转写\"}}")))
                .isEqualTo("条目转写");
    }

    @Test
    @DisplayName("无有效文本字段时应返回 null")
    void shouldReturnNullWhenNoTextAvailable() {
        assertThat(DashScopeRealtimeAsrAdapter.extractTranscriptPayload(null)).isNull();
        assertThat(DashScopeRealtimeAsrAdapter.extractTranscriptPayload(node("{\"type\":\"session.created\"}"))).isNull();
        assertThat(DashScopeRealtimeAsrAdapter.extractTranscriptPayload(node("{\"transcript\":null}"))).isNull();
        assertThat(DashScopeRealtimeAsrAdapter.extractTranscriptPayload(node("{\"transcript\":{\"nested\":\"x\"}}"))).isNull();
        assertThat(DashScopeRealtimeAsrAdapter.extractTranscriptPayload(node("{\"text\":\"\",\"stash\":\"\"}"))).isNull();
        assertThat(DashScopeRealtimeAsrAdapter.extractTranscriptPayload(node("{\"delta\":{\"other\":\"x\"}}"))).isNull();
        assertThat(DashScopeRealtimeAsrAdapter.extractTranscriptPayload(node("{\"item\":{\"other\":\"x\"}}"))).isNull();
    }

    // ==================== 模型入库校验 ====================

    @Test
    @DisplayName("USER 作用域仅允许 wss + 阿里云官方域名白名单，防 DNS Rebinding SSRF")
    void shouldEnforceOfficialDomainWhitelistForUserScope() {
        AiProviderSnapshot validUser = AiProviderSnapshot.builder()
                .id(2L).scope(AiScope.USER).ownerUserId(7L)
                .baseUrl("wss://dashscope.aliyuncs.com/api-ws/v1").build();
        assertThatCode(() -> adapter.validateProvider(validUser)).doesNotThrowAnyException();

        AiProviderSnapshot nonOfficialHost = AiProviderSnapshot.builder()
                .id(3L).scope(AiScope.USER).ownerUserId(7L)
                .baseUrl("wss://evil.example.com/api-ws/v1").build();
        assertThatThrownBy(() -> adapter.validateProvider(nonOfficialHost))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                        .isEqualTo(ErrorCode.AI_INVALID_BASE_URL.getCode()));

        AiProviderSnapshot insecureWs = AiProviderSnapshot.builder()
                .id(4L).scope(AiScope.USER).ownerUserId(7L)
                .baseUrl("ws://dashscope.aliyuncs.com/api-ws/v1").build();
        assertThatThrownBy(() -> adapter.validateProvider(insecureWs))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                        .isEqualTo(ErrorCode.AI_INVALID_BASE_URL.getCode()));

        AiProviderSnapshot systemCustom = AiProviderSnapshot.builder()
                .id(5L).scope(AiScope.SYSTEM)
                .baseUrl("ws://127.0.0.1:8080/api-ws/v1").build();
        assertThatCode(() -> adapter.validateProvider(systemCustom)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("合法参数应通过校验")
    void shouldAcceptValidParams() {
        assertThatCode(() -> adapter.validateModel(provider(),
                model(Map.of("sample_rate", 16000, "turn_detection_silence_duration_ms", 2000))))
                .doesNotThrowAnyException();
        assertThatCode(() -> adapter.validateModel(provider(), model(null))).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -16000})
    @DisplayName("sample_rate 非正数应被拦截")
    void shouldRejectNonPositiveSampleRate(int sampleRate) {
        BusinessException ex = catchBusinessException(() ->
                adapter.validateModel(provider(), model(Map.of("sample_rate", sampleRate))));

        assertThat(ex).isNotNull();
        assertThat(ex.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(ex.getMessage()).contains("sample_rate");
    }

    @Test
    @DisplayName("静音时长为负数应被拦截而 0 允许")
    void shouldRejectNegativeSilenceDuration() {
        BusinessException ex = catchBusinessException(() -> adapter.validateModel(provider(),
                model(Map.of("turn_detection_silence_duration_ms", -1))));

        assertThat(ex).isNotNull();
        assertThat(ex.getMessage()).contains("turn_detection_silence_duration_ms");
        assertThatCode(() -> adapter.validateModel(provider(),
                model(Map.of("turn_detection_silence_duration_ms", 0)))).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("字符串数值应被解析、非法字符串应被忽略")
    void shouldParseStringParamsAndIgnoreInvalidOnes() {
        assertThatCode(() -> adapter.validateModel(provider(),
                model(Map.of("sample_rate", "16000", "turn_detection_silence_duration_ms", "2000"))))
                .doesNotThrowAnyException();

        assertThatCode(() -> adapter.validateModel(provider(),
                model(Map.of("sample_rate", "not-a-number", "turn_detection_silence_duration_ms", " "))))
                .doesNotThrowAnyException();
    }

    // ==================== 会话参数解析 ====================

    @Test
    @DisplayName("参数缺省时应使用默认 VAD 与音频配置")
    void shouldUseDefaultSessionOptions() throws Exception {
        Object options = parseOptions(Map.of());

        assertThat(accessor(options, "language")).isEqualTo("zh");
        assertThat(accessor(options, "format")).isEqualTo("pcm");
        assertThat(accessor(options, "sampleRate")).isEqualTo(16000);
        assertThat(accessor(options, "enableTurnDetection")).isEqualTo(true);
        assertThat(accessor(options, "turnDetectionType")).isEqualTo("server_vad");
        assertThat(accessor(options, "turnDetectionThreshold")).isEqualTo(0.0f);
        assertThat(accessor(options, "turnDetectionSilenceDurationMs")).isEqualTo(1000);
    }

    @Test
    @DisplayName("参数覆盖时应读取自定义 VAD 与音频配置")
    void shouldUseOverriddenSessionOptions() throws Exception {
        Object options = parseOptions(Map.of(
                "language", "en",
                "format", "wav",
                "sample_rate", "24000",
                "enable_turn_detection", false,
                "turn_detection_type", "client_vad",
                "turn_detection_threshold", "0.6",
                "turn_detection_silence_duration_ms", 2000));

        assertThat(accessor(options, "language")).isEqualTo("en");
        assertThat(accessor(options, "format")).isEqualTo("wav");
        assertThat(accessor(options, "sampleRate")).isEqualTo(24000);
        assertThat(accessor(options, "enableTurnDetection")).isEqualTo(false);
        assertThat(accessor(options, "turnDetectionType")).isEqualTo("client_vad");
        assertThat(accessor(options, "turnDetectionThreshold")).isEqualTo(0.6f);
        assertThat(accessor(options, "turnDetectionSilenceDurationMs")).isEqualTo(2000);
    }

    // ==================== 错误文案 ====================

    @Test
    @DisplayName("error 事件应格式化为类型与错误码")
    void shouldFormatAsrError() throws Exception {
        String message = formatAsrError("{\"type\":\"error\",\"error\":{\"type\":\"invalid_request_error\",\"code\":\"401\"}}");

        assertThat(message).isEqualTo("ASR Error [invalid_request_error/401]: external-error");
    }

    @Test
    @DisplayName("error 字段缺失时应以 unknown 兜底")
    void shouldFormatFallbackAsrError() throws Exception {
        assertThat(formatAsrError("{\"type\":\"error\"}"))
                .isEqualTo("ASR Error [unknown/unknown]: external-error");
        assertThat(formatAsrError("{\"type\":\"error\",\"error\":{\"code\":\"rate_limit\"}}"))
                .isEqualTo("ASR Error [unknown/rate_limit]: external-error");
    }

    // ==================== 打开会话与探活前置校验 ====================

    @Test
    @DisplayName("打开会话缺少 API Key 时应抛出密钥无效异常")
    void shouldRejectOpenSessionWithoutApiKey() {
        BusinessException ex = catchBusinessException(() ->
                adapter.openSession(SESSION_ID, config("  ", BASE_URL), callbacks()));

        assertThat(ex).isNotNull();
        assertThat(ex.getCode()).isEqualTo(ErrorCode.AI_API_KEY_INVALID.getCode());
        assertThat(ex.getMessage()).contains("API Key");
    }

    @Test
    @DisplayName("打开会话 baseUrl 为空时应抛出 Base URL 非法异常")
    void shouldRejectOpenSessionWithBlankBaseUrl() {
        BusinessException ex = catchBusinessException(() ->
                adapter.openSession(SESSION_ID, config("sk-test", " "), callbacks()));

        assertThat(ex).isNotNull();
        assertThat(ex.getCode()).isEqualTo(ErrorCode.AI_INVALID_BASE_URL.getCode());
    }

    @Test
    @DisplayName("探活缺少 API Key 时应返回失败结果而不发起连接")
    void shouldFailProbeWithoutApiKey() {
        ProviderTestResult result = adapter.testConnectivity(config(null, BASE_URL), null);

        assertThat(result.success()).isFalse();
        assertThat(result.message()).contains("未配置 API Key");
        assertThat(result.model()).isEqualTo("qwen3-asr-flash-realtime");
    }

    @Test
    @DisplayName("探活 baseUrl 为空时应抛出 Base URL 非法异常")
    void shouldFailProbeWithBlankBaseUrl() {
        BusinessException ex = catchBusinessException(() -> adapter.testConnectivity(config("sk-test", " "), null));

        assertThat(ex).isNotNull();
        assertThat(ex.getCode()).isEqualTo(ErrorCode.AI_INVALID_BASE_URL.getCode());
    }

    // ==================== 会话句柄 ====================

    @Test
    @Timeout(10)
    @DisplayName("新建句柄在握手完成前应处于未就绪状态")
    void shouldNotBeReadyBeforeHandshake() throws Exception {
        Object handle = newHandle(callbacks());

        assertThat(isReady(handle)).isFalse();
        assertThat(awaitReady(handle, 50L)).isFalse();
    }

    @Test
    @Timeout(10)
    @DisplayName("关闭句柄应幂等且只触发一次关闭回调")
    void shouldCloseHandleIdempotently() throws Exception {
        Object handle = newHandle(callbacks());

        close(handle);
        close(handle);

        assertThat(closedCount.get()).isEqualTo(1);
        assertThat(isReady(handle)).isFalse();
        assertThat(awaitReady(handle, 50L)).isFalse();
    }

    @Test
    @Timeout(10)
    @DisplayName("关闭后再发送音频应抛出已关闭异常")
    void shouldRejectAudioAfterClose() throws Exception {
        Object handle = newHandle(callbacks());
        close(handle);

        assertThatThrownBy(() -> sendAudio(handle, new byte[]{1, 2}))
                .hasMessageContaining("already closed");
    }

    @Test
    @Timeout(10)
    @DisplayName("定稿转写事件应回调 onFinal")
    void shouldEmitFinalOnTranscriptionCompleted() throws Exception {
        Object handle = newHandle(callbacks());

        dispatch(handle, "{\"type\":\"conversation.item.input_audio_transcription.completed\","
                + "\"transcript\":\"完整句子\",\"language\":\"zh\",\"emotion\":\"neutral\"}");

        assertThat(finals).containsExactly("完整句子");
        assertThat(partials).isEmpty();
        assertThat(errors).isEmpty();
    }

    @Test
    @Timeout(10)
    @DisplayName("增量转写事件应回调 onPartial")
    void shouldEmitPartialOnIncrementalEvents() throws Exception {
        Object handle = newHandle(callbacks());

        dispatch(handle, "{\"type\":\"conversation.item.input_audio_transcription.text\","
                + "\"text\":\"你\",\"stash\":\"好\"}");
        dispatch(handle, "{\"type\":\"conversation.item.input_audio_transcription.delta\","
                + "\"delta\":{\"text\":\"增量\"}}");
        dispatch(handle, "{\"type\":\"conversation.item.input_audio_transcription.text\",\"text\":\"\"}");

        assertThat(partials).containsExactly("你好", "增量");
        assertThat(finals).isEmpty();
    }

    @Test
    @Timeout(10)
    @DisplayName("错误事件应回调 onError 并带上类型与错误码")
    void shouldEmitErrorOnErrorEvent() throws Exception {
        Object handle = newHandle(callbacks());

        dispatch(handle, "{\"type\":\"error\",\"error\":{\"type\":\"invalid_request_error\",\"code\":\"401\"}}");

        assertThat(errors).hasSize(1);
        assertThat(errors.get(0)).isInstanceOf(IllegalStateException.class);
        assertThat(errors.get(0).getMessage()).isEqualTo("ASR Error [invalid_request_error/401]: external-error");
    }

    @Test
    @Timeout(10)
    @DisplayName("会话生命周期与未知事件不应触发业务回调")
    void shouldIgnoreLifecycleAndUnknownEvents() throws Exception {
        Object handle = newHandle(callbacks());

        dispatch(handle, "{\"type\":\"session.created\"}");
        dispatch(handle, "{\"type\":\"session.updated\"}");
        dispatch(handle, "{\"type\":\"session.finished\"}");
        dispatch(handle, "{\"type\":\"conversation.item.input_audio_transcription.failed\"}");
        dispatch(handle, "{\"type\":\"unknown.event\"}");

        assertThat(finals).isEmpty();
        assertThat(partials).isEmpty();
        assertThat(errors).isEmpty();
    }

    @Test
    @Timeout(10)
    @DisplayName("关闭后的服务端事件应被忽略")
    void shouldIgnoreEventsAfterClose() throws Exception {
        Object handle = newHandle(callbacks());
        close(handle);

        dispatch(handle, "{\"type\":\"conversation.item.input_audio_transcription.completed\",\"transcript\":\"迟到\"}");

        assertThat(finals).isEmpty();
        assertThat(errors).isEmpty();
    }

    @Test
    @Timeout(10)
    @DisplayName("事件解析异常应转为 onError 回调而不向外抛出")
    void shouldEmitErrorWhenEventParsingFails() throws Exception {
        Object handle = newHandle(callbacks());

        dispatch(handle, "{\"type\":\"conversation.item.input_audio_transcription.completed\",\"transcript\":{}}");

        assertThat(errors).hasSize(1);
        assertThat(finals).isEmpty();
    }

    // ==================== 测试辅助 ====================

    private AsrCallbacks callbacks() {
        return AsrCallbacks.builder()
                .onFinal(finals::add)
                .onPartial(partials::add)
                .onError(errors::add)
                .onClosed(closedCount::incrementAndGet)
                .build();
    }

    private ObjectNode node(String json) {
        return jsonMapper.readTree(json).asObject();
    }

    private static Object parseOptions(Map<String, Object> params) throws Exception {
        Method method = Class.forName(ADAPTER_CLASS).getDeclaredMethod("parseOptions", Map.class);
        method.setAccessible(true);
        return method.invoke(null, params);
    }

    private static Object accessor(Object record, String name) throws Exception {
        Method method = record.getClass().getDeclaredMethod(name);
        method.setAccessible(true);
        return method.invoke(record);
    }

    private static String formatAsrError(String json) throws Exception {
        Method method = Class.forName(ADAPTER_CLASS).getDeclaredMethod("formatAsrError", ObjectNode.class);
        method.setAccessible(true);
        ObjectNode node = JsonMapper.builder().build().readTree(json).asObject();
        return (String) method.invoke(null, node);
    }

    private Object newHandle(AsrCallbacks callbacks) throws Exception {
        Class<?> optionsType = Class.forName(ADAPTER_CLASS + "$AsrSessionOptions");
        Class<?> handleType = Class.forName(ADAPTER_CLASS + "$DashScopeAsrSessionHandle");
        Constructor<?> constructor = handleType.getDeclaredConstructor(
                String.class, String.class, String.class, String.class,
                optionsType, AsrCallbacks.class, JsonMapper.class);
        constructor.setAccessible(true);
        return constructor.newInstance(
                SESSION_ID,
                BASE_URL + "/realtime",
                "qwen3-asr-flash-realtime",
                "sk-test",
                parseOptions(Map.of()),
                callbacks,
                jsonMapper);
    }

    private static boolean isReady(Object handle) throws Exception {
        return (boolean) invoke(handle, "isReady", new Class<?>[0]);
    }

    private static boolean awaitReady(Object handle, long timeoutMs) throws Exception {
        return (boolean) invoke(handle, "awaitReady", new Class<?>[]{long.class}, timeoutMs);
    }

    private static void sendAudio(Object handle, byte[] pcm) throws Exception {
        invoke(handle, "sendAudio", new Class<?>[]{byte[].class}, pcm);
    }

    private static void close(Object handle) throws Exception {
        invoke(handle, "close", new Class<?>[0]);
    }

    private static void dispatch(Object handle, String json) throws Exception {
        JsonObject message = JsonParser.parseString(json).getAsJsonObject();
        invoke(handle, "handleServerEvent", new Class<?>[]{JsonObject.class}, message);
    }

    private static Object invoke(Object target, String name, Class<?>[] paramTypes, Object... args) throws Exception {
        Method method = target.getClass().getDeclaredMethod(name, paramTypes);
        method.setAccessible(true);
        try {
            return method.invoke(target, args);
        } catch (java.lang.reflect.InvocationTargetException ex) {
            if (ex.getCause() instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw ex;
        }
    }

    private static AiProviderSnapshot provider() {
        return AiProviderSnapshot.builder()
                .id(1L)
                .providerCode("bailian")
                .baseUrl(BASE_URL)
                .build();
    }

    private static AiModelSnapshot model(Map<String, Object> defaultParams) {
        return AiModelSnapshot.builder()
                .id(1L)
                .modelName("qwen3-asr-flash-realtime")
                .modelType(AiModelType.ASR)
                .apiProtocol(AiProtocol.ALIYUN_ASR_REALTIME.name())
                .defaultParams(defaultParams)
                .build();
    }

    private static ResolvedAiConfig config(String apiKey, String baseUrl) {
        return ResolvedAiConfig.builder()
                .modelType(AiModelType.ASR)
                .effectiveProtocol(AiProtocol.ALIYUN_ASR_REALTIME.name())
                .baseUrl(baseUrl)
                .endpointPath("/realtime")
                .modelName("qwen3-asr-flash-realtime")
                .decryptedApiKey(apiKey)
                .timeoutMs(5_000)
                .build();
    }

    private static BusinessException catchBusinessException(Runnable action) {
        try {
            action.run();
            return null;
        } catch (BusinessException ex) {
            return ex;
        }
    }
}
