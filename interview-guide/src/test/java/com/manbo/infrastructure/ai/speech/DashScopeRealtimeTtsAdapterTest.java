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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * {@link DashScopeRealtimeTtsAdapter} 单元测试。
 *
 * <p>仅覆盖不依赖真实 WebSocket 链路的分支：协议自描述元数据、入库参数校验、
 * 参数与端点前置校验、探活缺省分支，以及服务端事件解析（音频帧累积 / 完成 / 错误）。</p>
 */
@DisplayName("DashScope 实时 TTS 协议适配器")
class DashScopeRealtimeTtsAdapterTest {

    private static final String BASE_URL = "wss://dashscope.aliyuncs.com/api-ws/v1";

    private DashScopeRealtimeTtsAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = new DashScopeRealtimeTtsAdapter();
    }

    // ==================== 协议元数据 ====================

    @Test
    @DisplayName("应声明 ALIYUN_TTS_REALTIME 协议与 WebSocket 默认端点")
    void shouldExposeRealtimeTtsDescriptor() {
        assertThat(adapter.protocol()).isEqualTo(AiProtocol.ALIYUN_TTS_REALTIME.name());

        var descriptor = adapter.descriptor();
        assertThat(descriptor.protocol()).isEqualTo(AiProtocol.ALIYUN_TTS_REALTIME.name());
        assertThat(descriptor.displayName()).contains("TTS");
        assertThat(descriptor.apiKeyRequired()).isTrue();
        assertThat(descriptor.defaultBaseUrl()).isEqualTo(BASE_URL);
        assertThat(descriptor.defaultEndpointPath()).isEqualTo("/realtime");
        assertThat(descriptor.supportedModelTypes()).containsExactly(AiModelType.TTS);
        assertThat(descriptor.allowedSchemes()).containsExactlyInAnyOrder("ws", "wss");
    }

    // ==================== 模型入库校验 ====================

    @Test
    @DisplayName("USER 作用域 TTS 仅允许 wss + 阿里云官方域名白名单")
    void shouldEnforceOfficialDomainWhitelistForUserScope() {
        AiProviderSnapshot validUser = AiProviderSnapshot.builder()
                .id(2L).scope(AiScope.USER).ownerUserId(7L)
                .baseUrl("wss://dashscope-intl.aliyuncs.com/api-ws/v1").build();
        assertThatCode(() -> adapter.validateProvider(validUser)).doesNotThrowAnyException();

        AiProviderSnapshot evilUser = AiProviderSnapshot.builder()
                .id(3L).scope(AiScope.USER).ownerUserId(7L)
                .baseUrl("wss://attacker.example.com/api-ws/v1").build();
        BusinessException ex = catchBusinessException(() -> adapter.validateProvider(evilUser));
        assertThat(ex).isNotNull();
        assertThat(ex.getCode()).isEqualTo(ErrorCode.AI_INVALID_BASE_URL.getCode());
    }

    @ParameterizedTest
    @ValueSource(strings = {"cosyvoice-v1", "CosyVoice-V2", "sambert-zhichu-v1", "qwen-audio-3.1-tts-flash"})
    @DisplayName("走旧版协议的不兼容模型应被拦截")
    void shouldRejectIncompatibleModels(String modelName) {
        BusinessException ex = catchBusinessException(() -> adapter.validateModel(provider(), model(modelName, Map.of())));

        assertThat(ex).isNotNull();
        assertThat(ex.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(ex.getMessage()).contains("不兼容").contains("qwen3-tts");
    }

    @Test
    @DisplayName("实时系列模型与合法参数应通过校验")
    void shouldAcceptRealtimeModelWithValidParams() {
        assertThatCode(() -> adapter.validateModel(provider(),
                model("qwen3-tts-flash-realtime", Map.of(
                        "sample_rate", 24000,
                        "speech_rate", 1.2f,
                        "volume", 60))))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("参数缺省或为 null 时应通过校验")
    void shouldAcceptModelWithoutParams() {
        assertThatCode(() -> adapter.validateModel(provider(), model("qwen3-tts-flash-realtime", null)))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("sample_rate 非正数应被拦截")
    void shouldRejectNonPositiveSampleRate() {
        BusinessException ex = catchBusinessException(() -> adapter.validateModel(provider(),
                model("qwen3-tts-flash-realtime", Map.of("sample_rate", 0))));

        assertThat(ex).isNotNull();
        assertThat(ex.getMessage()).contains("sample_rate");
    }

    @Test
    @DisplayName("speech_rate 非正数应被拦截")
    void shouldRejectNonPositiveSpeechRate() {
        BusinessException ex = catchBusinessException(() -> adapter.validateModel(provider(),
                model("qwen3-tts-flash-realtime", Map.of("speech_rate", 0f))));

        assertThat(ex).isNotNull();
        assertThat(ex.getMessage()).contains("speech_rate");
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 101})
    @DisplayName("volume 超出 0~100 应被拦截")
    void shouldRejectVolumeOutOfRange(int volume) {
        BusinessException ex = catchBusinessException(() -> adapter.validateModel(provider(),
                model("qwen3-tts-flash-realtime", Map.of("volume", volume))));

        assertThat(ex).isNotNull();
        assertThat(ex.getMessage()).contains("volume");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 100})
    @DisplayName("volume 边界值应通过校验")
    void shouldAcceptVolumeBoundaries(int volume) {
        assertThatCode(() -> adapter.validateModel(provider(),
                model("qwen3-tts-flash-realtime", Map.of("volume", volume))))
                .doesNotThrowAnyException();
    }

    // ==================== 合成前置校验 ====================

    @Test
    @DisplayName("空白文本应直接返回空数组且不建立连接")
    void shouldReturnEmptyAudioForBlankText() {
        assertThat(adapter.synthesize(config("sk-test", BASE_URL), null)).isEmpty();
        assertThat(adapter.synthesize(config("sk-test", BASE_URL), "   ")).isEmpty();
    }

    @Test
    @DisplayName("缺少 API Key 时应抛出密钥无效异常")
    void shouldRejectMissingApiKey() {
        BusinessException ex = catchBusinessException(() -> adapter.synthesize(config("  ", BASE_URL), "你好"));

        assertThat(ex).isNotNull();
        assertThat(ex.getCode()).isEqualTo(ErrorCode.AI_API_KEY_INVALID.getCode());
        assertThat(ex.getMessage()).contains("API Key");
    }

    @Test
    @DisplayName("baseUrl 为空时应抛出 Base URL 非法异常")
    void shouldRejectBlankBaseUrl() {
        BusinessException ex = catchBusinessException(() -> adapter.synthesize(config("sk-test", " "), "你好"));

        assertThat(ex).isNotNull();
        assertThat(ex.getCode()).isEqualTo(ErrorCode.AI_INVALID_BASE_URL.getCode());
        assertThat(ex.getMessage()).contains("baseUrl");
    }

    @Test
    @DisplayName("探活缺少 API Key 时应返回失败结果而不发起连接")
    void shouldFailProbeWithoutApiKey() {
        ProviderTestResult result = adapter.testConnectivity(config(null, BASE_URL), null);

        assertThat(result.success()).isFalse();
        assertThat(result.message()).contains("未配置 API Key");
        assertThat(result.model()).isEqualTo("qwen3-tts-flash-realtime");
    }

    // ==================== 服务端事件解析 ====================

    @Test
    @DisplayName("音频增量事件应按序累积解码后的 PCM 字节")
    void shouldAccumulateAudioDeltaEvents() throws Exception {
        Object container = newAudioContainer();
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<Throwable> errorRef = new AtomicReference<>();

        handleEvent(json("{\"type\":\"session.created\"}"), container, latch, errorRef);
        handleEvent(json("{\"type\":\"response.audio.delta\",\"delta\":\""
                + Base64.getEncoder().encodeToString(new byte[]{1, 2}) + "\"}"), container, latch, errorRef);
        handleEvent(json("{\"type\":\"response.audio.delta\",\"delta\":\""
                + Base64.getEncoder().encodeToString(new byte[]{3, 4}) + "\"}"), container, latch, errorRef);
        handleEvent(json("{\"type\":\"response.audio.delta\",\"delta\":\"\"}"), container, latch, errorRef);

        assertThat(containerBytes(container)).containsExactly(1, 2, 3, 4);
        assertThat(latch.getCount()).isEqualTo(1);
        assertThat(errorRef.get()).isNull();
    }

    @Test
    @DisplayName("response.done 事件应释放合成完成闩锁")
    void shouldReleaseLatchOnResponseDone() throws Exception {
        Object container = newAudioContainer();
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<Throwable> errorRef = new AtomicReference<>();

        handleEvent(json("{\"type\":\"response.done\"}"), container, latch, errorRef);

        assertThat(latch.getCount()).isZero();
        assertThat(errorRef.get()).isNull();
    }

    @Test
    @DisplayName("error 事件应记录错误并释放闩锁")
    void shouldRecordErrorEvent() throws Exception {
        Object container = newAudioContainer();
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<Throwable> errorRef = new AtomicReference<>();

        handleEvent(json("{\"type\":\"error\",\"error\":{\"type\":\"invalid_request_error\","
                + "\"code\":\"invalid_model\",\"message\":\"model not supported\"}}"), container, latch, errorRef);

        assertThat(latch.getCount()).isZero();
        assertThat(errorRef.get()).isInstanceOf(IllegalStateException.class);
        assertThat(errorRef.get().getMessage())
                .contains("TTS Error [invalid_request_error/invalid_model]")
                .contains("model not supported");
    }

    @Test
    @DisplayName("未知事件类型应被忽略且不影响合成状态")
    void shouldIgnoreUnknownEvent() throws Exception {
        Object container = newAudioContainer();
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<Throwable> errorRef = new AtomicReference<>();

        handleEvent(json("{\"type\":\"response.audio_transcript.delta\"}"), container, latch, errorRef);

        assertThat(latch.getCount()).isEqualTo(1);
        assertThat(errorRef.get()).isNull();
        assertThat(containerBytes(container)).isEmpty();
    }

    @Test
    @DisplayName("错误事件缺少 error 字段时应给出兜底错误文案")
    void shouldFormatFallbackErrorMessage() {
        String message = ReflectionTestUtils.invokeMethod(adapter, "extractTtsError", json("{\"type\":\"error\"}"));

        assertThat(message).isEqualTo("TTS Error [unknown/unknown]: Unknown error");
    }

    @Test
    @DisplayName("错误事件字段缺失时应以 unknown 兜底")
    void shouldFormatPartialErrorMessage() {
        String message = ReflectionTestUtils.invokeMethod(adapter, "extractTtsError",
                json("{\"type\":\"error\",\"error\":{\"code\":\"rate_limit\"}}"));

        assertThat(message).isEqualTo("TTS Error [unknown/rate_limit]: Unknown error");
    }

    @Test
    @DisplayName("error 字段非对象时应直接拼接原始内容")
    void shouldFormatNonObjectErrorMessage() {
        String message = ReflectionTestUtils.invokeMethod(adapter, "extractTtsError",
                json("{\"type\":\"error\",\"error\":\"boom\"}"));

        assertThat(message).startsWith("TTS Error: ").contains("boom");
    }

    // ==================== 测试辅助 ====================

    private void handleEvent(JsonObject message, Object container, CountDownLatch latch,
                             AtomicReference<Throwable> errorRef) {
        ReflectionTestUtils.invokeMethod(adapter, "handleServerEvent", message, container, latch, errorRef);
    }

    private static JsonObject json(String raw) {
        return JsonParser.parseString(raw).getAsJsonObject();
    }

    private static Object newAudioContainer() throws Exception {
        Class<?> type = Class.forName(
                "com.manbo.infrastructure.ai.speech.DashScopeRealtimeTtsAdapter$ByteArrayContainer");
        Constructor<?> constructor = type.getDeclaredConstructor();
        constructor.setAccessible(true);
        return constructor.newInstance();
    }

    private static byte[] containerBytes(Object container) throws Exception {
        Method method = container.getClass().getDeclaredMethod("toByteArray");
        method.setAccessible(true);
        return (byte[]) method.invoke(container);
    }

    private static AiProviderSnapshot provider() {
        return AiProviderSnapshot.builder()
                .id(1L)
                .providerCode("bailian")
                .baseUrl(BASE_URL)
                .build();
    }

    private static AiModelSnapshot model(String modelName, Map<String, Object> defaultParams) {
        return AiModelSnapshot.builder()
                .id(1L)
                .modelName(modelName)
                .modelType(AiModelType.TTS)
                .apiProtocol(AiProtocol.ALIYUN_TTS_REALTIME.name())
                .defaultParams(defaultParams)
                .build();
    }

    private static ResolvedAiConfig config(String apiKey, String baseUrl) {
        return ResolvedAiConfig.builder()
                .modelType(AiModelType.TTS)
                .effectiveProtocol(AiProtocol.ALIYUN_TTS_REALTIME.name())
                .baseUrl(baseUrl)
                .endpointPath("/realtime")
                .modelName("qwen3-tts-flash-realtime")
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
