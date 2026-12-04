package com.manbo.infrastructure.ai.runtime;

import com.manbo.infrastructure.ai.protocol.*;
import com.manbo.modules.aiprovider.dto.ProviderTestResult;
import com.manbo.modules.aiprovider.model.AiModelType;
import com.manbo.modules.aiprovider.model.AiProtocol;
import com.manbo.modules.aiprovider.model.AiScope;
import com.manbo.modules.aiprovider.model.AiVendorType;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.observation.ObservationRegistry;
import okhttp3.OkHttpClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.model.tool.DefaultToolCallingManager;

import java.io.IOException;
import java.lang.reflect.Field;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

@DisplayName("AiClientFactory 版本化缓存与双共享连接池 SSRF 隔离测试")
class AiClientFactoryTest {

    private HttpServer server;
    private int port;
    private final AtomicInteger serverHitCount = new AtomicInteger();

    private AiClientFactory realFactory;
    private AiClientFactory stubFactory;

    @BeforeEach
    void setUp() throws IOException {
        serverHitCount.set(0);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            serverHitCount.incrementAndGet();
            String path = exchange.getRequestURI().getPath();
            String body = path.endsWith("/api/chat")
                    ? """
                    {"model":"qwen3:8b","created_at":"2026-12-04T15:00:00Z",
                     "message":{"role":"assistant","content":"ok-ollama"},
                     "done_reason":"stop","done":true}
                    """
                    : """
                    {"id":"chatcmpl-test","object":"chat.completion","created":1733300000,"model":"gpt-4o-mini",
                     "choices":[{"index":0,"message":{"role":"assistant","content":"ok-openai"},"finish_reason":"stop"}],
                     "usage":{"prompt_tokens":1,"completion_tokens":1,"total_tokens":2}}
                    """;
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (var os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        server.start();
        port = server.getAddress().getPort();

        AiProtocolRegistry realRegistry = new AiProtocolRegistry(List.of(
                new OpenAiChatCompletionsAdapter(),
                new OpenAiEmbeddingsAdapter(),
                new OllamaChatAdapter(),
                new OllamaEmbedAdapter()
        ));
        realFactory = new AiClientFactory(
                realRegistry,
                DefaultToolCallingManager.builder().build(),
                ObservationRegistry.NOOP,
                null
        );
    }

    @AfterEach
    void tearDown() {
        if (realFactory != null) {
            realFactory.destroy();
        }
        if (stubFactory != null) {
            stubFactory.destroy();
        }
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    @DisplayName("用例 1：同版本命中缓存，不同 ChatProfile 共享同一 ChatModel，version 变更自动重建")
    void versionedCacheHitsAndRebuildsOnVersionBump() {
        AtomicInteger chatModelBuildCount = new AtomicInteger();
        AtomicInteger embedModelBuildCount = new AtomicInteger();

        AiProtocolAdapter stubAdapter = new AiProtocolAdapter() {
            @Override
            public String protocol() {
                return "STUB_PROTOCOL";
            }

            @Override
            public ProtocolDescriptor descriptor() {
                return ProtocolDescriptor.builder()
                        .protocol("STUB_PROTOCOL")
                        .displayName("Stub")
                        .apiKeyRequired(false)
                        .defaultBaseUrl("http://localhost")
                        .defaultEndpointPath("/chat")
                        .supportedModelTypes(Set.of(AiModelType.CHAT, AiModelType.EMBEDDING))
                        .build();
            }

            @Override
            public ChatModel createChatModel(ResolvedAiConfig config, ModelBuildContext ctx) {
                chatModelBuildCount.incrementAndGet();
                return mock(ChatModel.class);
            }

            @Override
            public EmbeddingModel createEmbeddingModel(ResolvedAiConfig config, ModelBuildContext ctx) {
                embedModelBuildCount.incrementAndGet();
                return mock(EmbeddingModel.class);
            }

            @Override
            public ProviderTestResult testConnectivity(ResolvedAiConfig config, ModelBuildContext ctx) {
                return ProviderTestResult.builder().success(true).message("ok").model(config.modelName()).build();
            }
        };

        stubFactory = new AiClientFactory(
                new AiProtocolRegistry(List.of(stubAdapter)),
                DefaultToolCallingManager.builder().build(),
                ObservationRegistry.NOOP,
                null
        );

        ResolvedAiConfig v1 = stubConfig(10L, "p1:m1");
        ResolvedAiConfig v2 = stubConfig(10L, "p1:m2");

        // 1. 同版本同配方命中缓存
        ChatClient defaultClient1 = stubFactory.getChatClient(v1, ChatProfile.DEFAULT);
        ChatClient defaultClient2 = stubFactory.getChatClient(v1, ChatProfile.DEFAULT);
        assertThat(defaultClient1).isSameAs(defaultClient2);

        // 2. 同版本不同配方返回独立 ChatClient，但底层共享同一个 ChatModel（只构建 1 次）
        ChatClient plainClient = stubFactory.getChatClient(v1, ChatProfile.PLAIN);
        ChatClient voiceClient = stubFactory.getChatClient(v1, ChatProfile.VOICE);
        assertThat(plainClient).isNotSameAs(defaultClient1);
        assertThat(voiceClient).isNotSameAs(defaultClient1);
        assertThat(chatModelBuildCount.get()).isEqualTo(1);

        // 3. 配置版本变更 -> 自动构建新版本包装对象与新 ChatModel
        ChatClient v2Client = stubFactory.getChatClient(v2, ChatProfile.DEFAULT);
        assertThat(v2Client).isNotSameAs(defaultClient1);
        assertThat(chatModelBuildCount.get()).isEqualTo(2);

        // 4. EmbeddingModel 同样按 (modelId, configVersion) 缓存与版本升级
        EmbeddingModel embedV1a = stubFactory.getEmbeddingModel(v1);
        EmbeddingModel embedV1b = stubFactory.getEmbeddingModel(v1);
        EmbeddingModel embedV2 = stubFactory.getEmbeddingModel(v2);
        assertThat(embedV1a).isSameAs(embedV1b);
        assertThat(embedV2).isNotSameAs(embedV1a);
        assertThat(embedModelBuildCount.get()).isEqualTo(2);
    }

    @Test
    @DisplayName("用例 2：invalidateAll 仅清空轻量缓存而不关闭全局共享连接池，旧客户端仍可正常完成请求")
    void invalidateAllDoesNotCloseSharedHttpPools() {
        ResolvedAiConfig config = openAiConfig(AiScope.SYSTEM, 1L, "p0:m0");

        ChatClient oldClient = realFactory.getChatClient(config, ChatProfile.PLAIN);
        assertThat(oldClient.prompt("hi").call().content()).isEqualTo("ok-openai");

        // 模拟配置变更或手动清缓存
        realFactory.invalidateAll();
        assertThat(realFactory.cachedChatClientCount()).isZero();

        // 已持有旧客户端引用的进行中请求仍复用活跃共享连接池，不会被掐断
        assertThat(oldClient.prompt("still-in-flight").call().content()).isEqualTo("ok-openai");

        // 新请求重建轻量包装对象，同样正常工作
        ChatClient newClient = realFactory.getChatClient(config, ChatProfile.PLAIN);
        assertThat(newClient).isNotSameAs(oldClient);
        assertThat(newClient.prompt("new-req").call().content()).isEqualTo("ok-openai");
        assertThat(serverHitCount.get()).isEqualTo(3);
    }

    @Test
    @DisplayName("用例 3：双共享连接池 SSRF 隔离——SYSTEM 放行回环，USER 与 null 作用域在 Socket/DNS 层硬拦截")
    void dualHttpPoolsIsolateSystemAndUserSsrf() {
        // 1. SYSTEM 作用域：OpenAI(OkHttp) 与 Ollama(JDK HttpClient) 均允许访问 127.0.0.1
        ChatClient sysOpenAi = realFactory.getChatClient(openAiConfig(AiScope.SYSTEM, 11L, "p0:m0"), ChatProfile.PLAIN);
        assertThat(sysOpenAi.prompt("hi").call().content()).isEqualTo("ok-openai");

        ChatClient sysOllama = realFactory.getChatClient(ollamaConfig(AiScope.SYSTEM, 12L, "p0:m0"), ChatProfile.PLAIN);
        assertThat(sysOllama.prompt("hi").call().content()).isEqualTo("ok-ollama");
        assertThat(serverHitCount.get()).isEqualTo(2);

        serverHitCount.set(0);

        // 2. USER 作用域（OpenAI / OkHttp 路径）：DNS 层拦截 127.0.0.1，目标服务 0 命中
        ChatClient userOpenAi = realFactory.getChatClient(openAiConfig(AiScope.USER, 21L, "p0:m0"), ChatProfile.PLAIN);
        assertThatThrownBy(() -> userOpenAi.prompt("hi").call().content())
                .isInstanceOf(Exception.class);
        assertThat(serverHitCount.get()).isZero();

        // 3. USER 作用域（Ollama / JDK HttpClient 路径）：InetAddressFilter 拦截 127.0.0.1，目标服务 0 命中
        ChatClient userOllama = realFactory.getChatClient(ollamaConfig(AiScope.USER, 22L, "p0:m0"), ChatProfile.PLAIN);
        assertThatThrownBy(() -> userOllama.prompt("hi").call().content())
                .isInstanceOf(Exception.class);
        assertThat(serverHitCount.get()).isZero();

        // 4. Fail-Closed：scope 为 null 时默认按 USER 外部池处理，同样拦截 127.0.0.1
        ChatClient nullScopeOpenAi = realFactory.getChatClient(openAiConfig(null, 23L, "p0:m0"), ChatProfile.PLAIN);
        assertThatThrownBy(() -> nullScopeOpenAi.prompt("hi").call().content())
                .isInstanceOf(Exception.class);
        assertThat(serverHitCount.get()).isZero();
    }

    @Test
    @DisplayName("用例 4：USER 外部连接池强制禁用 3xx 自动重定向（防经公网 302 跳板回打内网）")
    void userExternalPoolsDisableRedirects() throws Exception {
        OkHttpClient userOkHttp = getPrivateField(realFactory, "userExternalOkHttpClient", OkHttpClient.class);
        HttpClient userJdkHttp = getPrivateField(realFactory, "userExternalJdkHttpClient", HttpClient.class);

        assertThat(userOkHttp.followRedirects()).isFalse();
        assertThat(userOkHttp.followSslRedirects()).isFalse();
        assertThat(userJdkHttp.followRedirects()).isEqualTo(HttpClient.Redirect.NEVER);
    }

    private ResolvedAiConfig stubConfig(Long modelId, String version) {
        return ResolvedAiConfig.builder()
                .modelId(modelId)
                .providerId(1L)
                .scope(AiScope.SYSTEM)
                .vendorType(AiVendorType.CUSTOM)
                .effectiveProtocol("STUB_PROTOCOL")
                .baseUrl("http://127.0.0.1:" + port)
                .endpointPath("/chat")
                .modelName("stub-model")
                .modelType(AiModelType.CHAT)
                .timeoutMs(5_000)
                .maxRetries(0)
                .configVersion(version)
                .build();
    }

    private ResolvedAiConfig openAiConfig(AiScope scope, Long modelId, String version) {
        return ResolvedAiConfig.builder()
                .modelId(modelId)
                .providerId(1L)
                .scope(scope)
                .vendorType(AiVendorType.OPENAI)
                .effectiveProtocol(AiProtocol.OPENAI_CHAT_COMPLETIONS.name())
                .baseUrl("http://127.0.0.1:" + port + "/v1")
                .endpointPath("/chat/completions")
                .modelName("gpt-4o-mini")
                .modelType(AiModelType.CHAT)
                .decryptedApiKey("sk-test")
                .mergedHeaders(Map.of())
                .mergedParams(Map.of())
                .timeoutMs(5_000)
                .maxRetries(0)
                .configVersion(version)
                .build();
    }

    private ResolvedAiConfig ollamaConfig(AiScope scope, Long modelId, String version) {
        return ResolvedAiConfig.builder()
                .modelId(modelId)
                .providerId(2L)
                .scope(scope)
                .vendorType(AiVendorType.OLLAMA)
                .effectiveProtocol(AiProtocol.OLLAMA_CHAT.name())
                .baseUrl("http://127.0.0.1:" + port)
                .endpointPath("/api/chat")
                .modelName("qwen3:8b")
                .modelType(AiModelType.CHAT)
                .mergedHeaders(Map.of())
                .mergedParams(Map.of())
                .timeoutMs(5_000)
                .maxRetries(0)
                .configVersion(version)
                .build();
    }

    private <T> T getPrivateField(Object target, String fieldName, Class<T> type) throws Exception {
        Field field = target.getClass().getDeclaredField(fieldName);
        field.setAccessible(true);
        return type.cast(field.get(target));
    }
}