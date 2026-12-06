package com.manbo.infrastructure.ai.runtime;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.manbo.infrastructure.ai.AdvisorPolicy;
import com.manbo.infrastructure.ai.model.AiScope;
import com.manbo.infrastructure.ai.protocol.AiProtocolAdapter;
import com.manbo.infrastructure.ai.protocol.AiProtocolRegistry;
import com.manbo.infrastructure.ai.protocol.ModelBuildContext;
import io.micrometer.observation.ObservationRegistry;
import jakarta.annotation.Nullable;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import okhttp3.ConnectionPool;
import okhttp3.Dispatcher;
import okhttp3.Dns;
import okhttp3.OkHttpClient;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.api.Advisor;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.boot.http.client.HttpRedirects;
import org.springframework.boot.http.client.InetAddressFilter;
import org.springframework.boot.http.client.JdkHttpClientBuilder;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.client.reactive.JdkClientHttpConnector;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.reactive.function.client.WebClient;

import javax.net.SocketFactory;
import java.io.IOException;
import java.net.*;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * AI 动态客户端工厂与版本化有界缓存。
 *
 * <p>核心职责：
 * <ol>
 *   <li>进程级维护两套全局共享底层 HTTP 连接池（{@code SYSTEM} 允许内网/回环，{@code USER} 强制公网地址过滤且禁止 3xx 重定向），
 *       仅在应用 {@link PreDestroy} 时统一关闭；</li>
 *   <li>通过 Caffeine 按 {@code (modelId, profile, configVersion)} 缓存轻量无状态客户端包装对象，
 *       配置 {@code version} 递增或空闲淘汰时直接由 JVM GC 回收，零流式断流竞态与 OOM 风险；</li>
 *   <li>未命中缓存时经 {@link AiProtocolRegistry} O(1) 分发给对应协议适配器构建模型。</li>
 * </ol>
 */
@Slf4j
@Component
public class AiClientFactory implements ModelBuildContext {

    private static final int DEFAULT_CONNECT_TIMEOUT_MS = 10_000;
    private static final int DEFAULT_READ_TIMEOUT_MS = 30_000;
    private static final int CHAT_CLIENT_CACHE_MAX_SIZE = 256;
    private static final int CHAT_MODEL_CACHE_MAX_SIZE = 128;
    private static final int EMBEDDING_MODEL_CACHE_MAX_SIZE = 64;
    private static final Duration CACHE_EXPIRE_AFTER_ACCESS = Duration.ofMinutes(30);

    private static final InetAddressFilter EXTERNAL_ADDRESS_FILTER = InetAddressFilter.externalAddresses();

    private final AiProtocolRegistry protocolRegistry;
    private final ToolCallingManager toolCallingManager;
    private final ObservationRegistry observationRegistry;
    private final ToolCallback interviewSkillsToolCallback;

    // ===== 全局共享双 HTTP 连接池（按 scope 隔离，应用退出时统一释放） =====
    private final OkHttpClient systemOkHttpClient;
    private final OkHttpClient userExternalOkHttpClient;
    private final java.net.http.HttpClient systemJdkHttpClient;
    private final java.net.http.HttpClient userExternalJdkHttpClient;

    // ===== 版本化有界无状态缓存（淘汰仅丢弃引用，不关闭共享连接池） =====
    private final Cache<ModelCacheKey, ChatModel> chatModelCache;
    private final Cache<ChatClientCacheKey, ChatClient> chatClientCache;
    private final Cache<ModelCacheKey, EmbeddingModel> embeddingModelCache;

    @Autowired
    public AiClientFactory(
            AiProtocolRegistry protocolRegistry,
            ToolCallingManager toolCallingManager,
            @Nullable ObservationRegistry observationRegistry,
            @Nullable @Qualifier("interviewSkillsToolCallback") ToolCallback interviewSkillsToolCallback
    ) {
        this.protocolRegistry = Objects.requireNonNull(protocolRegistry, "protocolRegistry must not be null");
        this.toolCallingManager = toolCallingManager;
        this.observationRegistry = observationRegistry != null ? observationRegistry : ObservationRegistry.NOOP;
        this.interviewSkillsToolCallback = interviewSkillsToolCallback;

        this.systemOkHttpClient = buildSharedOkHttpClient(false);
        this.userExternalOkHttpClient = buildSharedOkHttpClient(true);
        this.systemJdkHttpClient = buildSharedJdkHttpClient(false);
        this.userExternalJdkHttpClient = buildSharedJdkHttpClient(true);

        this.chatModelCache = Caffeine.newBuilder()
                .maximumSize(CHAT_MODEL_CACHE_MAX_SIZE)
                .expireAfterAccess(CACHE_EXPIRE_AFTER_ACCESS)
                .build();
        this.chatClientCache = Caffeine.newBuilder()
                .maximumSize(CHAT_CLIENT_CACHE_MAX_SIZE)
                .expireAfterAccess(CACHE_EXPIRE_AFTER_ACCESS)
                .build();
        this.embeddingModelCache = Caffeine.newBuilder()
                .maximumSize(EMBEDDING_MODEL_CACHE_MAX_SIZE)
                .expireAfterAccess(CACHE_EXPIRE_AFTER_ACCESS)
                .build();
    }

    // ==================== 对外获取客户端入口 ====================

    private static OkHttpClient buildSharedOkHttpClient(boolean externalOnly) {
        Dispatcher dispatcher = new Dispatcher();
        dispatcher.setMaxRequests(128);
        dispatcher.setMaxRequestsPerHost(32);

        OkHttpClient.Builder builder = new OkHttpClient.Builder()
                .dispatcher(dispatcher)
                .connectionPool(new ConnectionPool(32, 5, TimeUnit.MINUTES))
                .connectTimeout(Duration.ofMillis(DEFAULT_CONNECT_TIMEOUT_MS))
                .readTimeout(Duration.ofMillis(DEFAULT_READ_TIMEOUT_MS))
                .pingInterval(Duration.ofMinutes(1));

        if (externalOnly) {
            builder.dns(externalOnlyDns())
                    .socketFactory(externalOnlySocketFactory())
                    .followRedirects(false)
                    .followSslRedirects(false);
        }
        return builder.build();
    }

    /**
     * Socket/DNS 层 SSRF 硬拦截：域名解析出的任意 IP 非公网外部地址时直接拒绝建连（防 DNS Rebinding）。
     */
    private static Dns externalOnlyDns() {
        return hostname -> {
            List<InetAddress> addresses = Dns.SYSTEM.lookup(hostname);
            if (addresses.isEmpty()) {
                throw new UnknownHostException("无法解析主机名: " + hostname);
            }
            for (InetAddress address : addresses) {
                if (!EXTERNAL_ADDRESS_FILTER.matches(address)) {
                    throw new UnknownHostException(
                            "SSRF 防护拦截：USER 作用域禁止访问内网或回环地址 (" + hostname + " -> " + address.getHostAddress() + ")");
                }
            }
            return addresses;
        };
    }

    /**
     * Socket 层 SSRF 终极硬拦截：OkHttp 对纯 IP 字面量（如 127.0.0.1、169.254.169.254）会跳过 Dns.lookup，
     * 必须在底层 Socket.connect 建连前再次校验目标 InetAddress，确保 HTTP/HTTPS 与域名/纯 IP 全覆盖。
     */
    private static SocketFactory externalOnlySocketFactory() {
        return new SocketFactory() {
            @Override
            public Socket createSocket() {
                return new ExternalOnlySocket();
            }

            @Override
            public Socket createSocket(String host, int port) throws IOException {
                Socket socket = new ExternalOnlySocket();
                socket.connect(new InetSocketAddress(host, port));
                return socket;
            }

            @Override
            public Socket createSocket(String host, int port, InetAddress localHost, int localPort) throws IOException {
                Socket socket = new ExternalOnlySocket();
                socket.bind(new InetSocketAddress(localHost, localPort));
                socket.connect(new InetSocketAddress(host, port));
                return socket;
            }

            @Override
            public Socket createSocket(InetAddress host, int port) throws IOException {
                validateExternalAddress(host);
                Socket socket = new ExternalOnlySocket();
                socket.connect(new InetSocketAddress(host, port));
                return socket;
            }

            @Override
            public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort) throws IOException {
                validateExternalAddress(address);
                Socket socket = new ExternalOnlySocket();
                socket.bind(new InetSocketAddress(localAddress, localPort));
                socket.connect(new InetSocketAddress(address, port));
                return socket;
            }
        };
    }

    private static void validateExternalAddress(InetAddress address) throws IOException {
        if (address == null || !EXTERNAL_ADDRESS_FILTER.matches(address)) {
            String ip = address != null ? address.getHostAddress() : "unresolved";
            throw new IOException("SSRF 防护拦截：USER 作用域禁止访问内网或回环地址 (" + ip + ")");
        }
    }

    private static java.net.http.HttpClient buildSharedJdkHttpClient(boolean externalOnly) {
        HttpClientSettings settings = HttpClientSettings.defaults()
                .withConnectTimeout(Duration.ofMillis(DEFAULT_CONNECT_TIMEOUT_MS));
        if (externalOnly) {
            settings = settings
                    .withRedirects(HttpRedirects.DONT_FOLLOW)
                    .withInetAddressFilter(EXTERNAL_ADDRESS_FILTER);
        }
        return new JdkHttpClientBuilder().build(settings);
    }

    /**
     * 安全默认（Fail-Closed）：仅显式为 SYSTEM 时放行内网池，null 或 USER 一律走外部公网防 SSRF 池。
     */
    private static boolean isSystemScope(AiScope scope) {
        return scope == AiScope.SYSTEM;
    }

    private static int normalizeTimeoutMs(int timeoutMs) {
        return timeoutMs > 0 ? timeoutMs : DEFAULT_READ_TIMEOUT_MS;
    }

    private static String safeVersion(String configVersion) {
        return configVersion != null ? configVersion : "v0";
    }

    private static void shutdownOkHttp(String name, OkHttpClient client) {
        try {
            client.dispatcher().executorService().shutdown();
            client.connectionPool().evictAll();
        } catch (Exception e) {
            log.warn("[AiClientFactory] 关闭 {} 失败", name, e);
        }
    }

    private static void shutdownJdkHttpClient(String name, java.net.http.HttpClient client) {
        try {
            client.close();
        } catch (Exception e) {
            log.warn("[AiClientFactory] 关闭 {} 失败", name, e);
        }
    }

    // ==================== ModelBuildContext 实现（按 scope 隔离双共享池） ====================

    /**
     * 按配置快照与对话配方获取（或构建并缓存）{@link ChatClient}。
     */
    public ChatClient getChatClient(ResolvedAiConfig config, ChatProfile profile) {
        Objects.requireNonNull(config, "config must not be null");
        ChatProfile effectiveProfile = profile != null ? profile : ChatProfile.DEFAULT;
        if (config.modelId() == null) {
            return buildChatClient(config, effectiveProfile);
        }
        ChatClientCacheKey key = new ChatClientCacheKey(
                config.modelId(), effectiveProfile, safeVersion(config.configVersion()));
        return chatClientCache.get(key, k -> buildChatClient(config, effectiveProfile));
    }

    /**
     * 按配置快照获取（或构建并缓存）底层 {@link ChatModel}。
     * 同一模型的不同 {@link ChatProfile} 共享同一个 {@link ChatModel} 实例。
     */
    public ChatModel getChatModel(ResolvedAiConfig config) {
        Objects.requireNonNull(config, "config must not be null");
        if (config.modelId() == null) {
            return createChatModelViaAdapter(config);
        }
        ModelCacheKey key = new ModelCacheKey(config.modelId(), safeVersion(config.configVersion()));
        return chatModelCache.get(key, k -> createChatModelViaAdapter(config));
    }

    /**
     * 按配置快照获取（或构建并缓存）{@link EmbeddingModel}。
     */
    public EmbeddingModel getEmbeddingModel(ResolvedAiConfig config) {
        Objects.requireNonNull(config, "config must not be null");
        if (config.modelId() == null) {
            return createEmbeddingModelViaAdapter(config);
        }
        ModelCacheKey key = new ModelCacheKey(config.modelId(), safeVersion(config.configVersion()));
        return embeddingModelCache.get(key, k -> createEmbeddingModelViaAdapter(config));
    }

    /**
     * 手动清空全部轻量包装缓存（不关闭底层共享连接池，正在进行的流式响应不受影响）。
     */
    public void invalidateAll() {
        chatClientCache.invalidateAll();
        chatModelCache.invalidateAll();
        embeddingModelCache.invalidateAll();
        log.info("[AiClientFactory] 已清空版本化客户端缓存（共享 HTTP 连接池保持活跃）");
    }

    // ==================== 生命周期销毁 ====================

    public long cachedChatClientCount() {
        return chatClientCache.estimatedSize();
    }

    // ==================== 内部构建与辅助方法 ====================

    public long cachedChatModelCount() {
        return chatModelCache.estimatedSize();
    }

    public long cachedEmbeddingModelCount() {
        return embeddingModelCache.estimatedSize();
    }

    @Override
    public com.openai.core.http.HttpClient openAiHttpClient(AiScope scope, int timeoutMs) {
        OkHttpClient shared = isSystemScope(scope) ? systemOkHttpClient : userExternalOkHttpClient;
        return new SharedOkHttpOpenAiClient(shared, normalizeTimeoutMs(timeoutMs));
    }

    @Override
    public com.anthropic.core.http.HttpClient anthropicHttpClient(AiScope scope, int timeoutMs) {
        OkHttpClient shared = (scope == AiScope.USER) ? userExternalOkHttpClient : systemOkHttpClient;
        return new SharedOkHttpAnthropicClient(shared, timeoutMs);
    }

    @Override
    public RestClient.Builder restClientBuilder(AiScope scope, int timeoutMs) {
        java.net.http.HttpClient shared = isSystemScope(scope) ? systemJdkHttpClient : userExternalJdkHttpClient;
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(shared);
        requestFactory.setReadTimeout(Duration.ofMillis(normalizeTimeoutMs(timeoutMs)));
        return RestClient.builder().requestFactory(requestFactory);
    }

    @Override
    public WebClient.Builder webClientBuilder(AiScope scope, int timeoutMs) {
        java.net.http.HttpClient shared = isSystemScope(scope) ? systemJdkHttpClient : userExternalJdkHttpClient;
        JdkClientHttpConnector connector = new JdkClientHttpConnector(shared);
        connector.setReadTimeout(Duration.ofMillis(normalizeTimeoutMs(timeoutMs)));
        return WebClient.builder().clientConnector(connector);
    }

    @Override
    public ObservationRegistry observationRegistry() {
        return observationRegistry;
    }

    @PreDestroy
    public void destroy() {
        shutdownOkHttp("systemOkHttpClient", systemOkHttpClient);
        shutdownOkHttp("userExternalOkHttpClient", userExternalOkHttpClient);
        shutdownJdkHttpClient("systemJdkHttpClient", systemJdkHttpClient);
        shutdownJdkHttpClient("userExternalJdkHttpClient", userExternalJdkHttpClient);
        log.info("[AiClientFactory] 全局共享 HTTP 连接池已全部关闭");
    }

    private ChatClient buildChatClient(ResolvedAiConfig config, ChatProfile profile) {
        ChatModel chatModel = getChatModel(config);
        ChatClient.Builder builder = ChatClient.builder(chatModel);

        List<Advisor> advisors = switch (profile) {
            case DEFAULT -> {
                if (interviewSkillsToolCallback != null) {
                    builder.defaultTools(interviewSkillsToolCallback);
                }
                yield AdvisorPolicy.forDefaultClient(toolCallingManager);
            }
            case PLAIN -> AdvisorPolicy.forPlainClient();
            case VOICE -> {
                if (interviewSkillsToolCallback != null) {
                    builder.defaultTools(interviewSkillsToolCallback);
                }
                yield AdvisorPolicy.forVoiceClient(toolCallingManager);
            }
        };

        builder.defaultAdvisors(advisors);
        log.debug("[AiClientFactory] 创建轻量 ChatClient: modelId={}, protocol={}, profile={}, version={}",
                config.modelId(), config.effectiveProtocol(), profile, config.configVersion());
        return builder.build();
    }

    private ChatModel createChatModelViaAdapter(ResolvedAiConfig config) {
        AiProtocolAdapter adapter = protocolRegistry.getRequired(config.effectiveProtocol());
        log.info("[AiClientFactory] 构建 ChatModel: modelId={}, providerId={}, protocol={}, model={}, version={}",
                config.modelId(), config.providerId(), config.effectiveProtocol(),
                config.modelName(), config.configVersion());
        return adapter.createChatModel(config, this);
    }

    private EmbeddingModel createEmbeddingModelViaAdapter(ResolvedAiConfig config) {
        AiProtocolAdapter adapter = protocolRegistry.getRequired(config.effectiveProtocol());
        log.info("[AiClientFactory] 构建 EmbeddingModel: modelId={}, providerId={}, protocol={}, model={}, version={}",
                config.modelId(), config.providerId(), config.effectiveProtocol(),
                config.modelName(), config.configVersion());
        return adapter.createEmbeddingModel(config, this);
    }

    private static final class ExternalOnlySocket extends Socket {
        @Override
        public void connect(SocketAddress endpoint) throws IOException {
            validateEndpoint(endpoint);
            super.connect(endpoint);
        }

        @Override
        public void connect(SocketAddress endpoint, int timeout) throws IOException {
            validateEndpoint(endpoint);
            super.connect(endpoint, timeout);
        }

        private void validateEndpoint(SocketAddress endpoint) throws IOException {
            if (!(endpoint instanceof InetSocketAddress inet)) {
                throw new IOException("SSRF 防护拦截：不支持的 SocketAddress 类型 " + endpoint);
            }
            validateExternalAddress(inet.getAddress());
        }
    }

    private record ModelCacheKey(Long modelId, String configVersion) {
    }

    private record ChatClientCacheKey(Long modelId, ChatProfile profile, String configVersion) {
    }
}
