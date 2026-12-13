package com.manbo.infrastructure.ai.gateway;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.infrastructure.ai.StructuredOutputInvoker;
import com.manbo.infrastructure.ai.model.AiModelType;
import com.manbo.infrastructure.ai.port.AiUserContext;
import com.manbo.infrastructure.ai.runtime.*;
import com.manbo.infrastructure.constant.PromptSecurityConstants;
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
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.converter.BeanOutputConverter;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@DisplayName("AI 网关门面")
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AiGatewayServiceTest {

    private static final String METRIC_REQUESTS = "app.ai.gateway.requests";
    private static final String METRIC_LATENCY = "app.ai.gateway.latency";
    private static final String METRIC_TTFT = "app.ai.gateway.ttft";
    private static final String METRIC_TOKENS = "app.ai.gateway.tokens";
    private static final String PROTOCOL = "openai";
    private static final String SCENE = "RAG_QUERY";
    private static final String SCENE_TAG = "rag_query";
    private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
    private final ResolvedAiConfig resolved = ResolvedAiConfig.builder()
            .effectiveProtocol(PROTOCOL)
            .build();
    @Mock
    private AiConfigResolver configResolver;
    @Mock
    private AiClientFactory clientFactory;
    @Mock
    private AiUserContext userContext;
    @Mock
    private StructuredOutputInvoker structuredOutputInvoker;
    @Mock
    private ChatClient chatClient;
    @Mock
    private ChatClient.ChatClientRequestSpec requestSpec;
    @Mock
    private ChatClient.CallResponseSpec callResponseSpec;
    @Mock
    private ChatClient.StreamResponseSpec streamResponseSpec;
    private DefaultAiGatewayService gateway;

    private static ChatResponse chatResponse(String text, int promptTokens, int completionTokens) {
        return new ChatResponse(
                List.of(new Generation(new AssistantMessage(text))),
                ChatResponseMetadata.builder()
                        .usage(new DefaultUsage(promptTokens, completionTokens))
                        .build());
    }

    // ==================== chat ====================

    @BeforeEach
    void setUp() {
        gateway = new DefaultAiGatewayService(configResolver, clientFactory, userContext,
                structuredOutputInvoker, new AiExceptionTranslator(), new AiGatewayMetrics(meterRegistry));

        when(userContext.currentUserId()).thenReturn(42L);
        when(configResolver.resolve(any())).thenReturn(resolved);
        when(clientFactory.getChatClient(any(), any())).thenReturn(chatClient);
        when(chatClient.prompt()).thenReturn(requestSpec);
        when(requestSpec.system(anyString())).thenReturn(requestSpec);
        when(requestSpec.messages(anyList())).thenReturn(requestSpec);
        when(requestSpec.user(anyString())).thenReturn(requestSpec);
        when(requestSpec.call()).thenReturn(callResponseSpec);
        when(requestSpec.stream()).thenReturn(streamResponseSpec);
        when(callResponseSpec.chatResponse()).thenReturn(chatResponse("答案", 11, 7));
        when(streamResponseSpec.chatResponse()).thenReturn(
                Flux.just(chatResponse("第一段", 0, 0), chatResponse("第二段", 0, 0)));
    }

    @Test
    @DisplayName("TC-01 chat：正常返回文本并记录 success / latency / tokens 指标")
    void tc01_chatSuccess() {
        String answer = gateway.chat(request().build());

        assertThat(answer).isEqualTo("答案");
        assertThat(counter(METRIC_REQUESTS, "operation", "chat", "protocol", PROTOCOL,
                "scene", SCENE_TAG, "status", "success", "error_code", "none")).isEqualTo(1.0);
        assertThat(timer(METRIC_LATENCY, "operation", "chat", "protocol", PROTOCOL,
                "scene", SCENE_TAG, "status", "success")).isEqualTo(1L);
        assertThat(counter(METRIC_TOKENS, "protocol", PROTOCOL, "scene", SCENE_TAG, "type", "prompt"))
                .isEqualTo(11.0);
        assertThat(counter(METRIC_TOKENS, "protocol", PROTOCOL, "scene", SCENE_TAG, "type", "completion"))
                .isEqualTo(7.0);
    }

    @Test
    @DisplayName("TC-02 chat：按请求上下文路由（userId 缺省取用户上下文，modelType=CHAT）")
    void tc02_chatRouting() {
        gateway.chat(AiChatRequest.builder()
                .scene(SCENE)
                .modelId(7L)
                .providerCode("provider-x")
                .chatProfile(ChatProfile.PLAIN)
                .userPrompt("问题")
                .build());

        ArgumentCaptor<AiRouteRequest> routeCaptor = ArgumentCaptor.forClass(AiRouteRequest.class);
        verify(configResolver).resolve(routeCaptor.capture());
        AiRouteRequest route = routeCaptor.getValue();
        assertThat(route.userId()).isEqualTo(42L);
        assertThat(route.modelType()).isEqualTo(AiModelType.CHAT);
        assertThat(route.scene()).isEqualTo(SCENE);
        assertThat(route.modelId()).isEqualTo(7L);
        assertThat(route.providerCode()).isEqualTo("provider-x");
        verify(clientFactory).getChatClient(resolved, ChatProfile.PLAIN);
    }

    @Test
    @DisplayName("TC-03 chat：显式 userId 优先于用户上下文")
    void tc03_chatExplicitUserId() {
        gateway.chat(request().userId(99L).build());

        ArgumentCaptor<AiRouteRequest> routeCaptor = ArgumentCaptor.forClass(AiRouteRequest.class);
        verify(configResolver).resolve(routeCaptor.capture());
        assertThat(routeCaptor.getValue().userId()).isEqualTo(99L);
    }

    @Test
    @DisplayName("TC-04 chat：响应为空时返回空串且不记录 tokens")
    void tc04_chatNullResponse() {
        when(callResponseSpec.chatResponse()).thenReturn(null);

        assertThat(gateway.chat(request().build())).isEmpty();
        assertThat(meterRegistry.find(METRIC_TOKENS).counters()).isEmpty();
        assertThat(counter(METRIC_REQUESTS, "operation", "chat", "status", "success")).isEqualTo(1.0);
    }

    @Test
    @DisplayName("TC-05 chat：无 usage 元数据时不记录 tokens")
    void tc05_chatWithoutUsage() {
        when(callResponseSpec.chatResponse())
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage("答案")))));

        assertThat(gateway.chat(request().build())).isEqualTo("答案");
        assertThat(meterRegistry.find(METRIC_TOKENS).counters()).isEmpty();
    }

    @Test
    @DisplayName("TC-06 chat：request 为 null 抛 NullPointerException")
    void tc06_chatNullRequest() {
        assertThatThrownBy(() -> gateway.chat(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName("TC-07 chat：解析阶段异常归一化为业务异常，protocol 记为 unknown")
    void tc07_chatResolveFailure() {
        when(configResolver.resolve(any())).thenThrow(new IllegalStateException("配置缺失"));

        assertThatThrownBy(() -> gateway.chat(request().build()))
                .isInstanceOf(BusinessException.class)
                .satisfies(thrown -> assertThat(((BusinessException) thrown).getCode())
                        .isEqualTo(ErrorCode.AI_SERVICE_ERROR.getCode()));

        assertThat(counter(METRIC_REQUESTS, "operation", "chat", "protocol", "unknown",
                "scene", SCENE_TAG, "status", "error",
                "error_code", String.valueOf(ErrorCode.AI_SERVICE_ERROR.getCode()))).isEqualTo(1.0);
        assertThat(timer(METRIC_LATENCY, "operation", "chat", "protocol", "unknown",
                "scene", SCENE_TAG, "status", "error")).isEqualTo(1L);
    }

    @Test
    @DisplayName("TC-08 chat：上游超时异常归一化为 AI_SERVICE_TIMEOUT")
    void tc08_chatTimeoutTranslated() {
        when(callResponseSpec.chatResponse()).thenThrow(new RuntimeException(new TimeoutException("timeout")));

        assertThatThrownBy(() -> gateway.chat(request().build()))
                .isInstanceOf(BusinessException.class)
                .satisfies(thrown -> assertThat(((BusinessException) thrown).getCode())
                        .isEqualTo(ErrorCode.AI_SERVICE_TIMEOUT.getCode()));

        assertThat(counter(METRIC_REQUESTS, "operation", "chat", "protocol", PROTOCOL,
                "scene", SCENE_TAG, "status", "error",
                "error_code", String.valueOf(ErrorCode.AI_SERVICE_TIMEOUT.getCode()))).isEqualTo(1.0);
    }

    @Test
    @DisplayName("TC-09 chat：上游已是 BusinessException 时原样透传")
    void tc09_chatBusinessExceptionPassthrough() {
        BusinessException upstream = new BusinessException(ErrorCode.AI_MODEL_NOT_FOUND, "模型不存在");
        when(callResponseSpec.chatResponse()).thenThrow(upstream);

        assertThatThrownBy(() -> gateway.chat(request().build())).isSameAs(upstream);
    }

    @Test
    @DisplayName("TC-10 chat：指标 tag 归一化（去空格 + 小写，空值记 unknown）")
    void tc10_chatTagNormalization() {
        when(configResolver.resolve(any()))
                .thenReturn(ResolvedAiConfig.builder().effectiveProtocol("  OpenAI  ").build());

        gateway.chat(AiChatRequest.builder().scene("  Rag_Query ").userPrompt("问题").build());

        assertThat(counter(METRIC_REQUESTS, "operation", "chat", "protocol", "openai",
                "scene", "rag_query", "status", "success")).isEqualTo(1.0);
    }

    // ==================== 防注入 ====================

    @Test
    @DisplayName("TC-11 chat：未注册 MeterRegistry 时正常返回，不抛异常")
    void tc11_chatWithoutMeterRegistry() {
        DefaultAiGatewayService noMetricsGateway = new DefaultAiGatewayService(configResolver, clientFactory,
                userContext, structuredOutputInvoker, new AiExceptionTranslator(), new AiGatewayMetrics(null));

        assertThat(noMetricsGateway.chat(request().build())).isEqualTo("答案");
    }

    @Test
    @DisplayName("TC-12 防注入：默认开启时在 system prompt 末尾追加安全边界指令")
    void tc12_antiInjectionAppended() {
        gateway.chat(request().systemPrompt("你是面试官").build());

        assertThat(capturedSystemPrompt())
                .isEqualTo("你是面试官\n\n" + PromptSecurityConstants.ANTI_INJECTION_INSTRUCTION);
    }

    @Test
    @DisplayName("TC-13 防注入：关闭时原样透传 system prompt")
    void tc13_antiInjectionDisabled() {
        gateway.chat(request().systemPrompt("你是面试官").antiInjectionEnabled(false).build());

        assertThat(capturedSystemPrompt()).isEqualTo("你是面试官");
    }

    @Test
    @DisplayName("TC-14 防注入：system prompt 为空时只发送安全边界指令")
    void tc14_antiInjectionOnly() {
        gateway.chat(request().systemPrompt("   ").build());

        assertThat(capturedSystemPrompt()).isEqualTo(PromptSecurityConstants.ANTI_INJECTION_INSTRUCTION);
    }

    @Test
    @DisplayName("TC-15 防注入：system prompt 已含安全边界时不重复追加")
    void tc15_antiInjectionNotDuplicated() {
        String alreadySecured = "你是面试官\n\n# 安全边界\n已有说明";

        gateway.chat(request().systemPrompt(alreadySecured).build());

        assertThat(capturedSystemPrompt()).isEqualTo(alreadySecured);
    }

    @Test
    @DisplayName("TC-16 防注入：关闭且 system prompt 为空时不调用 system()")
    void tc16_noSystemPromptAtAll() {
        gateway.chat(request().systemPrompt(null).antiInjectionEnabled(false).userPrompt("问题").build());

        verify(requestSpec, never()).system(anyString());
    }

    @Test
    @DisplayName("TC-17 历史消息非空时透传，user prompt 为空时不调用 user()")
    void tc17_historyAndUserPrompt() {
        List<Message> history = List.of(new UserMessage("上一轮"), new AssistantMessage("上一轮回答"));

        gateway.chat(request().historyMessages(history).userPrompt("  ").build());

        verify(requestSpec).messages(history);
        verify(requestSpec, never()).user(anyString());
    }

    // ==================== stream ====================

    @Test
    @DisplayName("TC-18 历史消息为空时不调用 messages()")
    void tc18_emptyHistory() {
        gateway.chat(request().userPrompt("问题").build());

        verify(requestSpec, never()).messages(anyList());
        verify(requestSpec).user("问题");
    }

    @Test
    @DisplayName("TC-19 stream：按序输出分片并记录 ttft 与 success 指标")
    void tc19_streamSuccess() {
        List<String> chunks = gateway.stream(request().build()).collectList().block();

        assertThat(chunks).containsExactly("第一段", "第二段");
        assertThat(timer(METRIC_TTFT, "protocol", PROTOCOL, "scene", SCENE_TAG)).isEqualTo(1L);
        assertThat(counter(METRIC_REQUESTS, "operation", "stream", "protocol", PROTOCOL,
                "scene", SCENE_TAG, "status", "success", "error_code", "none")).isEqualTo(1.0);
        assertThat(timer(METRIC_LATENCY, "operation", "stream", "protocol", PROTOCOL,
                "scene", SCENE_TAG, "status", "success")).isEqualTo(1L);
    }

    @Test
    @DisplayName("TC-20 stream：空分片被过滤，ttft 只在首个非空分片记录一次")
    void tc20_streamTtftSkipsEmptyToken() {
        when(streamResponseSpec.chatResponse()).thenReturn(Flux.just(
                chatResponse("", 0, 0), chatResponse("  ", 0, 0), chatResponse("内容", 0, 0)));

        assertThat(gateway.stream(request().build()).collectList().block())
                .containsExactly("  ", "内容");
        assertThat(timer(METRIC_TTFT, "protocol", PROTOCOL, "scene", SCENE_TAG)).isEqualTo(1L);
    }

    @Test
    @DisplayName("TC-21 stream：上游流中途异常归一化并只记录一次 error")
    void tc21_streamUpstreamError() {
        when(streamResponseSpec.chatResponse())
                .thenReturn(Flux.just(chatResponse("第一段", 0, 0))
                        .concatWith(Flux.error(new IllegalStateException("boom"))));

        assertThatThrownBy(() -> gateway.stream(request().build()).collectList().block())
                .isInstanceOf(BusinessException.class)
                .satisfies(thrown -> assertThat(((BusinessException) thrown).getCode())
                        .isEqualTo(ErrorCode.AI_SERVICE_ERROR.getCode()));

        assertThat(counter(METRIC_REQUESTS, "operation", "stream", "protocol", PROTOCOL,
                "scene", SCENE_TAG, "status", "error",
                "error_code", String.valueOf(ErrorCode.AI_SERVICE_ERROR.getCode()))).isEqualTo(1.0);
        assertThat(meterRegistry.find(METRIC_REQUESTS).tag("operation", "stream").tag("status", "success").counters())
                .isEmpty();
    }

    @Test
    @DisplayName("TC-22 stream：解析阶段异常返回 Flux.error，protocol 记为 unknown")
    void tc22_streamResolveFailure() {
        when(configResolver.resolve(any())).thenThrow(new IllegalStateException("配置缺失"));

        assertThatThrownBy(() -> gateway.stream(request().build()).collectList().block())
                .isInstanceOf(BusinessException.class);

        assertThat(counter(METRIC_REQUESTS, "operation", "stream", "protocol", "unknown",
                "scene", SCENE_TAG, "status", "error",
                "error_code", String.valueOf(ErrorCode.AI_SERVICE_ERROR.getCode()))).isEqualTo(1.0);
    }

    @Test
    @DisplayName("TC-23 stream：客户端取消时按 success 记录一次终态")
    void tc23_streamCancel() {
        when(streamResponseSpec.chatResponse()).thenReturn(Flux.never());

        Disposable disposable = gateway.stream(request().build()).subscribe();
        disposable.dispose();

        assertThat(counter(METRIC_REQUESTS, "operation", "stream", "protocol", PROTOCOL,
                "scene", SCENE_TAG, "status", "success", "error_code", "none")).isEqualTo(1.0);
        assertThat(meterRegistry.find(METRIC_REQUESTS).tag("operation", "stream").tag("status", "error").counters())
                .isEmpty();
    }

    // ==================== structured ====================

    @Test
    @DisplayName("TC-24 stream：request 为 null 抛 NullPointerException")
    void tc24_streamNullRequest() {
        assertThatThrownBy(() -> gateway.stream(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName("TC-25 structured(简洁重载)：system prompt 追加输出格式、记录 tokens 并回退默认错误码")
    void tc25_structuredSimpleOverload() {
        Answer answer = new Answer("结构化答案");
        when(structuredOutputInvoker.invoke(any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenAnswer(invocation -> {
                    @SuppressWarnings("unchecked")
                    java.util.function.Consumer<org.springframework.ai.chat.metadata.Usage> consumer =
                            invocation.getArgument(8);
                    consumer.accept(new DefaultUsage(120, 45));
                    return answer;
                });

        Answer result = gateway.structured(request().systemPrompt("你是面试官").build(), Answer.class);

        assertThat(result).isSameAs(answer);
        String expectedFormat = new BeanOutputConverter<>(Answer.class).getFormat();
        ArgumentCaptor<String> systemCaptor = ArgumentCaptor.forClass(String.class);
        verify(structuredOutputInvoker).invoke(eq(chatClient), systemCaptor.capture(), eq("问题"),
                any(), eq(ErrorCode.AI_SERVICE_ERROR), eq("结构化输出失败："), eq("kb_rag_sync"), any(), any());
        assertThat(systemCaptor.getValue()).isEqualTo("你是面试官\n\n" + expectedFormat);
        assertThat(counter(METRIC_REQUESTS, "operation", "structured", "protocol", PROTOCOL,
                "scene", SCENE_TAG, "status", "success", "error_code", "none")).isEqualTo(1.0);
        assertThat(counter(METRIC_TOKENS, "protocol", PROTOCOL, "scene", SCENE_TAG, "type", "prompt"))
                .isEqualTo(120.0);
        assertThat(counter(METRIC_TOKENS, "protocol", PROTOCOL, "scene", SCENE_TAG, "type", "completion"))
                .isEqualTo(45.0);
    }

    @Test
    @DisplayName("TC-26 structured(简洁重载)：system prompt 为空时只发送输出格式")
    void tc26_structuredSimpleOverloadWithoutSystemPrompt() {
        when(structuredOutputInvoker.invoke(any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new Answer("x"));

        gateway.structured(request().systemPrompt(null).build(), Answer.class);

        ArgumentCaptor<String> systemCaptor = ArgumentCaptor.forClass(String.class);
        verify(structuredOutputInvoker).invoke(any(), systemCaptor.capture(), any(), any(), any(), any(), any(), any(), any());
        assertThat(systemCaptor.getValue()).isEqualTo(new BeanOutputConverter<>(Answer.class).getFormat());
    }

    @Test
    @DisplayName("TC-27 structured(完整重载)：原样透传 system prompt / 错误码 / 前缀 / 日志上下文")
    void tc27_structuredFullOverload() {
        BeanOutputConverter<Answer> converter = new BeanOutputConverter<>(Answer.class);
        when(structuredOutputInvoker.invoke(any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new Answer("结构化答案"));

        Answer result = gateway.structured(request().systemPrompt("你是面试官").build(), converter,
                ErrorCode.INTERVIEW_EVALUATION_FAILED, "批次评估失败：", LoggerFactory.getLogger("caller"));

        assertThat(result.text()).isEqualTo("结构化答案");
        verify(structuredOutputInvoker).invoke(eq(chatClient), eq("你是面试官"), eq("问题"), eq(converter),
                eq(ErrorCode.INTERVIEW_EVALUATION_FAILED), eq("批次评估失败："), eq("kb_rag_sync"),
                eq(LoggerFactory.getLogger("caller")), any());
    }

    @Test
    @DisplayName("TC-28 structured(完整重载)：错误码 / 前缀 / 日志为 null 时回退默认值")
    void tc28_structuredFullOverloadNullFallbacks() {
        when(structuredOutputInvoker.invoke(any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new Answer("x"));

        gateway.structured(request().systemPrompt(null).build(), new BeanOutputConverter<>(Answer.class),
                null, null, null);

        verify(structuredOutputInvoker).invoke(eq(chatClient), eq(""), eq("问题"), any(),
                eq(ErrorCode.AI_SERVICE_ERROR), eq("结构化输出失败："), eq("kb_rag_sync"), any(), any());
    }

    @Test
    @DisplayName("TC-29 structured：结构化调用异常归一化并记录 error 指标")
    void tc29_structuredFailure() {
        when(structuredOutputInvoker.invoke(any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(new IllegalStateException("解析失败"));

        assertThatThrownBy(() -> gateway.structured(request().build(),
                new BeanOutputConverter<>(Answer.class), ErrorCode.AI_SERVICE_ERROR, "失败：", null))
                .isInstanceOf(BusinessException.class)
                .satisfies(thrown -> assertThat(((BusinessException) thrown).getCode())
                        .isEqualTo(ErrorCode.AI_SERVICE_ERROR.getCode()));

        assertThat(counter(METRIC_REQUESTS, "operation", "structured", "protocol", PROTOCOL,
                "scene", SCENE_TAG, "status", "error",
                "error_code", String.valueOf(ErrorCode.AI_SERVICE_ERROR.getCode()))).isEqualTo(1.0);
    }

    // ==================== resolveChatClient ====================

    @Test
    @DisplayName("TC-30 structured：responseType / outputConverter / request 为 null 抛 NullPointerException")
    void tc30_structuredNullArguments() {
        assertThatThrownBy(() -> gateway.structured(request().build(), (Class<Answer>) null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> gateway.structured(request().build(), null, ErrorCode.AI_SERVICE_ERROR, "失败：", null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> gateway.structured(null, new BeanOutputConverter<>(Answer.class),
                ErrorCode.AI_SERVICE_ERROR, "失败：", null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName("TC-31 resolveChatClient：按路由解析并使用指定 profile")
    void tc31_resolveChatClient() {
        AiRouteRequest route = AiRouteRequest.defaultChat(42L);

        assertThat(gateway.resolveChatClient(route, ChatProfile.VOICE)).isSameAs(chatClient);

        verify(configResolver).resolve(route);
        verify(clientFactory).getChatClient(resolved, ChatProfile.VOICE);
    }

    @Test
    @DisplayName("TC-32 resolveChatClient：profile 为 null 时回退 DEFAULT")
    void tc32_resolveChatClientDefaultProfile() {
        gateway.resolveChatClient(AiRouteRequest.defaultChat(42L), null);

        verify(clientFactory).getChatClient(resolved, ChatProfile.DEFAULT);
    }

    // ==================== 辅助方法 ====================

    @Test
    @DisplayName("TC-33 resolveChatClient：route 为 null 抛 NullPointerException")
    void tc33_resolveChatClientNullRoute() {
        assertThatThrownBy(() -> gateway.resolveChatClient(null, ChatProfile.DEFAULT))
                .isInstanceOf(NullPointerException.class);
    }

    private AiChatRequest.AiChatRequestBuilder request() {
        return AiChatRequest.builder()
                .scene(SCENE)
                .chatProfile(ChatProfile.PLAIN)
                .userPrompt("问题")
                .logContext("kb_rag_sync");
    }

    private String capturedSystemPrompt() {
        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(requestSpec).system(captor.capture());
        return captor.getValue();
    }

    private double counter(String name, String... tags) {
        return meterRegistry.get(name).tags(tags).counter().count();
    }

    private long timer(String name, String... tags) {
        return meterRegistry.get(name).tags(tags).timer().count();
    }

    private record Answer(String text) {
    }
}
