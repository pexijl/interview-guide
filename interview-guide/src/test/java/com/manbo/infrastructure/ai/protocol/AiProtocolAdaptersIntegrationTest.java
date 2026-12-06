package com.manbo.infrastructure.ai.protocol;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.infrastructure.ai.model.*;
import com.manbo.infrastructure.ai.port.AiProviderSnapshot;
import com.manbo.infrastructure.ai.runtime.AiClientFactory;
import com.manbo.infrastructure.ai.runtime.ChatProfile;
import com.manbo.infrastructure.ai.runtime.ResolvedAiConfig;
import com.manbo.modules.aiprovider.model.*;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.model.tool.DefaultToolCallingManager;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("4 个内置协议适配器（OpenAI/Ollama × Chat/Embed）HTTP 路径、参数与探活集成测试")
class AiProtocolAdaptersIntegrationTest {

    private record CapturedRequest(String path, Map<String, List<String>> headers, String body) {
        String firstHeader(String name) {
            for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
                if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(name) && !entry.getValue().isEmpty()) {
                    return entry.getValue().getFirst();
                }
            }
            return null;
        }
    }

    private HttpServer server;
    private int port;
    private final List<CapturedRequest> captured = new CopyOnWriteArrayList<>();
    private volatile int forcedStatus = 200;

    private AiProtocolRegistry registry;
    private AiClientFactory factory;

    @BeforeEach
    void setUp() throws IOException {
        captured.clear();
        forcedStatus = 200;

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            Map<String, List<String>> headers = Map.copyOf(exchange.getRequestHeaders());
            captured.add(new CapturedRequest(path, headers, body));

            int status = forcedStatus;
            String responseJson;
            if (status != 200) {
                responseJson = "{\"error\":{\"message\":\"unauthorized\"}}";
            } else if (path.endsWith("/chat/completions") || path.endsWith("/custom/chat")) {
                responseJson = """
                        {"id":"chatcmpl-1","object":"chat.completion","created":1733300000,"model":"gpt-4o-mini",
                         "choices":[{"index":0,"message":{"role":"assistant","content":"ok-from-openai"},"finish_reason":"stop"}],
                         "usage":{"prompt_tokens":2,"completion_tokens":3,"total_tokens":5}}
                        """;
            } else if (path.endsWith("/embeddings")) {
                responseJson = """
                        {"object":"list","data":[{"object":"embedding","index":0,"embedding":[0.1,0.2,0.3]}],
                         "model":"text-embedding-3-small","usage":{"prompt_tokens":1,"total_tokens":1}}
                        """;
            } else if (path.endsWith("/api/chat")) {
                responseJson = """
                        {"model":"qwen3:8b","created_at":"2026-12-04T15:00:00Z",
                         "message":{"role":"assistant","content":"ok-from-ollama"},
                         "done_reason":"stop","done":true,"prompt_eval_count":4,"eval_count":2}
                        """;
            } else if (path.endsWith("/api/embed")) {
                responseJson = """
                        {"model":"bge-m3","embeddings":[[0.4,0.5,0.6]],
                         "total_duration":1000,"load_duration":100,"prompt_eval_count":2}
                        """;
            } else if (path.endsWith("/responses")) {
                responseJson = """
                        {"id":"resp-1","object":"response","created_at":1733300000,"model":"gpt-4o-mini","status":"completed",
                         "error":null,"incomplete_details":null,"instructions":null,"max_output_tokens":null,
                         "parallel_tool_calls":true,"temperature":0.2,"tool_choice":"auto","tools":[],"top_p":1.0,
                         "output":[{"id":"msg-out-1","type":"message","role":"assistant","status":"completed",
                           "content":[{"type":"output_text","text":"ok-from-responses","annotations":[]}]}],
                         "usage":{"input_tokens":3,"input_tokens_details":{"cached_tokens":0},
                           "output_tokens":4,"output_tokens_details":{"reasoning_tokens":0},"total_tokens":7}}
                        """;
            } else if (path.endsWith("/messages")) {
                responseJson = """
                        {"id":"msg-1","type":"message","role":"assistant","model":"claude-sonnet-4",
                         "content":[{"type":"text","text":"ok-from-anthropic"}],
                         "stop_reason":"end_turn","stop_sequence":null,
                         "usage":{"input_tokens":2,"output_tokens":5}}
                        """;
            } else {
                status = 404;
                responseJson = "{\"error\":\"not found\"}";
            }

            byte[] bytes = responseJson.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            try (var os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        server.start();
        port = server.getAddress().getPort();

        registry = new AiProtocolRegistry(List.of(
                new OpenAiChatCompletionsAdapter(),
                new OpenAiEmbeddingsAdapter(),
                new OpenAiResponsesAdapter(),
                new AnthropicMessagesAdapter(),
                new OllamaChatAdapter(),
                new OllamaEmbedAdapter()
        ));
        factory = new AiClientFactory(
                registry,
                DefaultToolCallingManager.builder().build(),
                ObservationRegistry.NOOP,
                null
        );
    }

    @AfterEach
    void tearDown() {
        if (factory != null) {
            factory.destroy();
        }
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    @DisplayName("注册表：6 个内置协议元数据完整，能力校验精确，未知协议抛 AI_PROTOCOL_MISMATCH")
    void registryMetadataAndValidation() {
        assertThat(registry.listDescriptors())
                .extracting(ProtocolDescriptor::protocol)
                .containsExactly(
                        AiProtocol.OPENAI_CHAT_COMPLETIONS.name(),
                        AiProtocol.OPENAI_EMBEDDINGS.name(),
                        AiProtocol.OPENAI_RESPONSES.name(),
                        AiProtocol.ANTHROPIC_MESSAGES.name(),
                        AiProtocol.OLLAMA_CHAT.name(),
                        AiProtocol.OLLAMA_EMBED.name()
                );

        assertThat(registry.supports("OPENAI_CHAT_COMPLETIONS", AiModelType.CHAT)).isTrue();
        assertThat(registry.supports("OPENAI_CHAT_COMPLETIONS", AiModelType.EMBEDDING)).isFalse();
        assertThat(registry.supports("OPENAI_RESPONSES", AiModelType.CHAT)).isTrue();
        assertThat(registry.supports("ANTHROPIC_MESSAGES", AiModelType.CHAT)).isTrue();
        assertThat(registry.supports("OLLAMA_EMBED", AiModelType.EMBEDDING)).isTrue();

        assertThatThrownBy(() -> registry.getRequired("UNKNOWN_PROTOCOL"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                        .isEqualTo(ErrorCode.AI_PROTOCOL_MISMATCH.getCode()));
    }

    @Test
    @DisplayName("OPENAI_CHAT_COMPLETIONS：推理与探活命中 /v1/chat/completions，透传 Header/参数，失败收敛为 ProviderTestResult")
    void openAiChatCompletionsAdapterEndToEnd() {
        ResolvedAiConfig config = ResolvedAiConfig.builder()
                .modelId(1L)
                .providerId(1L)
                .scope(AiScope.SYSTEM)
                .vendorType(AiVendorType.OPENAI)
                .effectiveProtocol(AiProtocol.OPENAI_CHAT_COMPLETIONS.name())
                .baseUrl("http://127.0.0.1:" + port + "/v1")
                .endpointPath("/chat/completions")
                .modelName("gpt-4o-mini")
                .modelType(AiModelType.CHAT)
                .decryptedApiKey("sk-openai-test")
                .mergedHeaders(Map.of("X-Custom-Header", "hello-openai"))
                .mergedParams(Map.of("temperature", 0.6, "max_tokens", 128))
                .timeoutMs(5_000)
                .maxRetries(0)
                .configVersion("p0:m0")
                .build();

        // 1. 真实推理
        ChatClient client = factory.getChatClient(config, ChatProfile.PLAIN);
        String reply = client.prompt("你好").call().content();

        assertThat(reply).isEqualTo("ok-from-openai");
        assertThat(captured).hasSize(1);
        CapturedRequest chatReq = captured.getFirst();
        assertThat(chatReq.path()).isEqualTo("/v1/chat/completions");
        assertThat(chatReq.firstHeader("Authorization")).isEqualTo("Bearer sk-openai-test");
        assertThat(chatReq.firstHeader("X-Custom-Header")).isEqualTo("hello-openai");
        assertThat(chatReq.body()).contains("gpt-4o-mini").contains("0.6");

        // 2. 探活成功（含自定义 endpointPath 覆盖）
        captured.clear();
        ResolvedAiConfig customPathProbe = ResolvedAiConfig.builder()
                .modelId(1L).providerId(1L).scope(AiScope.SYSTEM).vendorType(AiVendorType.OPENAI)
                .effectiveProtocol(AiProtocol.OPENAI_CHAT_COMPLETIONS.name())
                .baseUrl("http://127.0.0.1:" + port + "/v1")
                .endpointPath("/custom/chat")
                .modelName("gpt-4o-mini").modelType(AiModelType.CHAT)
                .decryptedApiKey("sk-openai-test")
                .mergedHeaders(Map.of("X-Probe", "1"))
                .timeoutMs(5_000).maxRetries(0).configVersion("p0:m0")
                .build();

        ProviderTestResult okResult = registry.getRequired(AiProtocol.OPENAI_CHAT_COMPLETIONS.name())
                .testConnectivity(customPathProbe, factory);
        assertThat(okResult.success()).isTrue();
        assertThat(captured.getFirst().path()).isEqualTo("/v1/custom/chat");
        assertThat(captured.getFirst().firstHeader("X-Probe")).isEqualTo("1");

        // 3. 上游 401 时探活不抛异常，收敛为 success=false
        forcedStatus = 401;
        ProviderTestResult failResult = registry.getRequired(AiProtocol.OPENAI_CHAT_COMPLETIONS.name())
                .testConnectivity(config, factory);
        assertThat(failResult.success()).isFalse();
        assertThat(failResult.message()).contains("HTTP 401");
    }

    @Test
    @DisplayName("OPENAI_EMBEDDINGS：向量化与探活命中 /v1/embeddings，透传 dimensions 与自定义 Header")
    void openAiEmbeddingsAdapterEndToEnd() {
        ResolvedAiConfig config = ResolvedAiConfig.builder()
                .modelId(2L)
                .providerId(1L)
                .scope(AiScope.SYSTEM)
                .vendorType(AiVendorType.OPENAI)
                .effectiveProtocol(AiProtocol.OPENAI_EMBEDDINGS.name())
                .baseUrl("http://127.0.0.1:" + port + "/v1")
                .endpointPath("/embeddings")
                .modelName("text-embedding-3-small")
                .modelType(AiModelType.EMBEDDING)
                .decryptedApiKey("sk-embed-test")
                .mergedHeaders(Map.of("X-Embed-Tag", "v1"))
                .mergedParams(Map.of("dimensions", 3))
                .timeoutMs(5_000)
                .maxRetries(0)
                .configVersion("p0:m0")
                .build();

        EmbeddingModel embeddingModel = factory.getEmbeddingModel(config);
        float[] vector = embeddingModel.embed("Spring AI");

        assertThat(vector).containsExactly(0.1f, 0.2f, 0.3f);
        assertThat(captured).hasSize(1);
        CapturedRequest embedReq = captured.getFirst();
        assertThat(embedReq.path()).isEqualTo("/v1/embeddings");
        assertThat(embedReq.firstHeader("X-Embed-Tag")).isEqualTo("v1");
        assertThat(embedReq.body()).contains("text-embedding-3-small").contains("\"dimensions\":3");

        captured.clear();
        ProviderTestResult probeResult = registry.getRequired(AiProtocol.OPENAI_EMBEDDINGS.name())
                .testConnectivity(config, factory);
        assertThat(probeResult.success()).isTrue();
        assertThat(captured.getFirst().path()).isEqualTo("/v1/embeddings");
        assertThat(captured.getFirst().body()).contains("\"input\":\"ping\"").contains("\"dimensions\":3");
    }

    @Test
    @DisplayName("OLLAMA_CHAT：拒绝 /v1 校验，推理与探活命中 /api/chat 并透传 num_ctx / keep_alive")
    void ollamaChatAdapterEndToEnd() {
        AiProtocolAdapter adapter = registry.getRequired(AiProtocol.OLLAMA_CHAT.name());

        // 1. 专属校验拒绝 /v1 后缀
        AiProviderSnapshot badProvider = AiProviderSnapshot.builder()
                .baseUrl("http://127.0.0.1:11434/v1")
                .build();
        assertThatThrownBy(() -> adapter.validateProvider(badProvider))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                        .isEqualTo(ErrorCode.AI_INVALID_BASE_URL.getCode()));

        // 2. 真实推理（无需 API Key）
        ResolvedAiConfig config = ResolvedAiConfig.builder()
                .modelId(3L)
                .providerId(2L)
                .scope(AiScope.SYSTEM)
                .vendorType(AiVendorType.OLLAMA)
                .effectiveProtocol(AiProtocol.OLLAMA_CHAT.name())
                .baseUrl("http://127.0.0.1:" + port)
                .endpointPath("/api/chat")
                .modelName("qwen3:8b")
                .modelType(AiModelType.CHAT)
                .decryptedApiKey(null)
                .mergedHeaders(Map.of("X-Ollama-Client", "intguide"))
                .mergedParams(Map.of("temperature", 0.3, "num_ctx", 8192, "keep_alive", "5m"))
                .timeoutMs(5_000)
                .maxRetries(0)
                .configVersion("p0:m0")
                .build();

        ChatClient client = factory.getChatClient(config, ChatProfile.PLAIN);
        String reply = client.prompt("hello ollama").call().content();

        assertThat(reply).isEqualTo("ok-from-ollama");
        assertThat(captured).hasSize(1);
        CapturedRequest req = captured.getFirst();
        assertThat(req.path()).isEqualTo("/api/chat");
        assertThat(req.firstHeader("X-Ollama-Client")).isEqualTo("intguide");
        assertThat(req.firstHeader("Authorization")).isNull();
        assertThat(req.body()).contains("qwen3:8b").contains("8192").contains("5m");

        // 3. 探活
        captured.clear();
        ProviderTestResult probeResult = adapter.testConnectivity(config, factory);
        assertThat(probeResult.success()).isTrue();
        assertThat(captured.getFirst().path()).isEqualTo("/api/chat");
        assertThat(captured.getFirst().body()).contains("\"stream\":false").contains("\"num_predict\":1");
    }

    @Test
    @DisplayName("OLLAMA_EMBED：拒绝 /v1 校验，向量化与探活命中 /api/embed 并透传 dimensions / truncate / keep_alive")
    void ollamaEmbedAdapterEndToEnd() {
        AiProtocolAdapter adapter = registry.getRequired(AiProtocol.OLLAMA_EMBED.name());

        AiProviderSnapshot badProvider = AiProviderSnapshot.builder()
                .baseUrl("http://127.0.0.1:11434/v1/")
                .build();
        assertThatThrownBy(() -> adapter.validateProvider(badProvider))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                        .isEqualTo(ErrorCode.AI_INVALID_BASE_URL.getCode()));

        ResolvedAiConfig config = ResolvedAiConfig.builder()
                .modelId(4L)
                .providerId(2L)
                .scope(AiScope.SYSTEM)
                .vendorType(AiVendorType.OLLAMA)
                .effectiveProtocol(AiProtocol.OLLAMA_EMBED.name())
                .baseUrl("http://127.0.0.1:" + port)
                .endpointPath("/api/embed")
                .modelName("bge-m3")
                .modelType(AiModelType.EMBEDDING)
                .mergedHeaders(Map.of("X-Ollama-Embed", "yes"))
                .mergedParams(Map.of("dimensions", 3, "keep_alive", "5m", "truncate", true))
                .timeoutMs(5_000)
                .maxRetries(0)
                .configVersion("p0:m0")
                .build();

        EmbeddingModel embeddingModel = factory.getEmbeddingModel(config);
        float[] vector = embeddingModel.embed("向量化测试");

        assertThat(vector).containsExactly(0.4f, 0.5f, 0.6f);
        assertThat(captured).hasSize(1);
        CapturedRequest req = captured.getFirst();
        assertThat(req.path()).isEqualTo("/api/embed");
        assertThat(req.firstHeader("X-Ollama-Embed")).isEqualTo("yes");
        assertThat(req.body()).contains("bge-m3").contains("\"dimensions\":3").contains("5m");

        captured.clear();
        ProviderTestResult probeResult = adapter.testConnectivity(config, factory);
        assertThat(probeResult.success()).isTrue();
        assertThat(captured.getFirst().path()).isEqualTo("/api/embed");
        assertThat(captured.getFirst().body()).contains("\"input\":\"ping\"").contains("\"dimensions\":3");
    }

    @Test
    @DisplayName("OPENAI_RESPONSES：经 AiClientFactory 端到端 ChatClient 推理与探活均命中 /v1/responses")
    void openAiResponsesAdapterChatAndProbe() {
        ResolvedAiConfig config = ResolvedAiConfig.builder()
                .modelId(5L)
                .providerId(3L)
                .scope(AiScope.SYSTEM)
                .vendorType(AiVendorType.OPENAI)
                .effectiveProtocol(AiProtocol.OPENAI_RESPONSES.name())
                .baseUrl("http://127.0.0.1:" + port + "/v1")
                .modelName("gpt-4o-mini")
                .modelType(AiModelType.CHAT)
                .decryptedApiKey("sk-responses-test")
                .mergedHeaders(Map.of("X-Responses-Trace", "trace-r1"))
                .mergedParams(Map.of("max_output_tokens", 128))
                .timeoutMs(5_000)
                .maxRetries(0)
                .configVersion("p0:m0")
                .build();

        ChatClient chatClient = factory.getChatClient(config, ChatProfile.PLAIN);
        String reply = chatClient.prompt("hi responses").call().content();

        assertThat(reply).isEqualTo("ok-from-responses");
        assertThat(captured).hasSize(1);
        CapturedRequest chatReq = captured.getFirst();
        assertThat(chatReq.path()).isEqualTo("/v1/responses");
        assertThat(chatReq.firstHeader("Authorization")).isEqualTo("Bearer sk-responses-test");
        assertThat(chatReq.firstHeader("X-Responses-Trace")).isEqualTo("trace-r1");
        assertThat(chatReq.body()).contains("gpt-4o-mini").contains("hi responses");

        captured.clear();
        ProviderTestResult probeResult = registry.getRequired(AiProtocol.OPENAI_RESPONSES.name())
                .testConnectivity(config, factory);

        assertThat(probeResult.success()).isTrue();
        assertThat(captured).hasSize(1);
        CapturedRequest probeReq = captured.getFirst();
        assertThat(probeReq.path()).isEqualTo("/v1/responses");
        assertThat(probeReq.body()).contains("\"input\"").contains("\"max_output_tokens\":16");
    }

    @Test
    @DisplayName("ANTHROPIC_MESSAGES：经 AiClientFactory 端到端 ChatClient 推理与探活均走 SharedOkHttpAnthropicClient 与 x-api-key")
    void anthropicMessagesAdapterChatAndProbe() {
        ResolvedAiConfig config = ResolvedAiConfig.builder()
                .modelId(6L)
                .providerId(4L)
                .scope(AiScope.SYSTEM)
                .vendorType(AiVendorType.ANTHROPIC)
                .effectiveProtocol(AiProtocol.ANTHROPIC_MESSAGES.name())
                .baseUrl("http://127.0.0.1:" + port + "/v1")
                .modelName("claude-sonnet-4")
                .modelType(AiModelType.CHAT)
                .decryptedApiKey("sk-ant-test")
                .mergedHeaders(Map.of("X-Anthropic-Custom", "custom-a1"))
                .mergedParams(Map.of("max_tokens", 256))
                .timeoutMs(5_000)
                .maxRetries(0)
                .configVersion("p0:m0")
                .build();

        ChatClient chatClient = factory.getChatClient(config, ChatProfile.PLAIN);
        String reply = chatClient.prompt("hi claude").call().content();

        assertThat(reply).isEqualTo("ok-from-anthropic");
        assertThat(captured).hasSize(1);
        CapturedRequest chatReq = captured.getFirst();
        assertThat(chatReq.path()).isEqualTo("/v1/messages");
        // Anthropic Java SDK 3.8+ 统一使用 Authorization: Bearer 传递静态 API Key
        assertThat(chatReq.firstHeader("Authorization")).isEqualTo("Bearer sk-ant-test");
        assertThat(chatReq.firstHeader("anthropic-version")).isNotBlank();
        assertThat(chatReq.firstHeader("X-Anthropic-Custom")).isEqualTo("custom-a1");
        assertThat(chatReq.body()).contains("claude-sonnet-4").contains("hi claude").contains("256");

        captured.clear();
        ProviderTestResult probeResult = registry.getRequired(AiProtocol.ANTHROPIC_MESSAGES.name())
                .testConnectivity(config, factory);

        assertThat(probeResult.success()).isTrue();
        assertThat(captured).hasSize(1);
        CapturedRequest probeReq = captured.getFirst();
        // baseUrl 末尾的 /v1 被剥离后再拼 /v1/messages，不得出现 /v1/v1/messages
        assertThat(probeReq.path()).isEqualTo("/v1/messages");
        assertThat(probeReq.firstHeader("x-api-key")).isEqualTo("sk-ant-test");
        assertThat(probeReq.firstHeader("anthropic-version")).isEqualTo("2023-06-01");
        assertThat(probeReq.firstHeader("Authorization")).isNull();
    }
}