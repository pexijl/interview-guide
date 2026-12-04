package com.manbo.infrastructure.ai;

import com.openai.client.OpenAIClient;
import com.openai.client.OpenAIClientImpl;
import com.openai.core.ClientOptions;
import com.openai.core.Timeout;
import com.openai.credential.BearerTokenCredential;
import org.springframework.ai.openai.http.okhttp.SpringAiOpenAiHttpClient;

import java.time.Duration;

/**
 * 组装 OpenAI 兼容客户端。
 *
 * <p>供应商的 base-url 与 API Key 存在数据库里、运行时可变，所以不走 Spring AI 的自动配置，
 * 而是由本工厂按需逐个构建：{@link AiProviderRegistry} 按 providerId 缓存 {@link OpenAIClient}，
 * 并在 reload 与应用关闭时调用 {@code close()} 回收连接池。
 *
 * <p>无状态工具类，只提供静态方法。
 */
@Deprecated
public final class OpenAiClientFactory {

    /**
     * 建连超时：provider 不可达时要尽快失败，而不是挂住调用线程。
     */
    private static final int DEFAULT_CONNECT_TIMEOUT_MS = 10_000;

    /**
     * 读超时：覆盖长 prompt 与流式响应。
     */
    private static final int DEFAULT_READ_TIMEOUT_MS = 300_000;

    /**
     * 工具类，禁止实例化。
     */
    private OpenAiClientFactory() {
    }

    /**
     * 使用默认超时（10 秒建连 / 300 秒读）创建客户端。
     *
     * @param baseUrl 供应商根地址，允许带尾部斜杠（会被规范化）
     * @param apiKey  明文 API Key；null 视为空串
     * @return 新的 OpenAIClient 实例，由调用方负责缓存与 close()
     * @throws IllegalArgumentException base-url 为空或格式无效
     */
    public static OpenAIClient create(String baseUrl, String apiKey) {
        return create(baseUrl, apiKey, DEFAULT_CONNECT_TIMEOUT_MS, DEFAULT_READ_TIMEOUT_MS);
    }

    /**
     * 使用指定超时创建客户端。
     *
     * <p>同一个 {@link Timeout} 同时交给 SDK 的 ClientOptions（作为每次请求的默认超时）与底层 OkHttp 传输，
     * 避免两层超时不一致；单次请求若显式指定超时，会覆盖这里的默认值。
     *
     * @param baseUrl          供应商根地址，允许带尾部斜杠（会被规范化）
     * @param apiKey           明文 API Key；null 视为空串，此处不校验是否为空
     * @param connectTimeoutMs 建连超时（毫秒），必须大于 0
     * @param readTimeoutMs    读超时（毫秒），必须大于 0
     * @return 新的 OpenAIClient 实例，由调用方负责缓存与 close()
     * @throws IllegalArgumentException 超时非正，或 base-url 为空 / 规范化后为空
     */
    public static OpenAIClient create(String baseUrl, String apiKey,
                                      int connectTimeoutMs, int readTimeoutMs) {
        // base-url 去尾部斜杠；API Key 只做 trim，null 视为空串（未配置密钥时鉴权失败要到实际调用才暴露）
        String normalizedBaseUrl = normalizeBaseUrl(baseUrl);
        String normalizedApiKey = apiKey == null ? "" : apiKey.trim();
        // SDK 的 Timeout 里 0 表示「永不超时」，会让调用线程一直挂着，因此直接拒绝非正值
        if (connectTimeoutMs <= 0 || readTimeoutMs <= 0) {
            throw new IllegalArgumentException("OpenAI 客户端超时时间必须大于 0");
        }

        // 只显式设置 connect / read；write 与「单次请求总超时」沿用 SDK 默认（10 分钟）
        Timeout timeout = Timeout.builder()
                .connect(Duration.ofMillis(connectTimeoutMs))
                .read(Duration.ofMillis(readTimeoutMs))
                .build();

        ClientOptions options = ClientOptions.Companion.builder()
                // apiKey(...) 本身就是 BearerTokenCredential 的包装；随后的 credential(...) 会把 apiKey 字段置空并写入同值凭据，两者等价
                .apiKey(normalizedApiKey)
                .credential(BearerTokenCredential.create(normalizedApiKey))
                .baseUrl(normalizedBaseUrl)
                .timeout(timeout)
                // 复用 Spring AI 的 OkHttp 传输（连接失败自动重试 + 1 分钟 ping 保活）；未传 ObservationRegistry，观测拦截器为 NOOP
                .httpClient(SpringAiOpenAiHttpClient.builder().timeout(timeout).build())
                .build();

        // 直接构造实现类：HTTP 客户端已显式传入，无需 SDK 再创建默认传输层
        return new OpenAIClientImpl(options);
    }

    /**
     * 规范化供应商根地址：去首尾空白与尾部斜杠。
     *
     * <p>客户端构建与连通性测试拼 URL（如 {@code baseUrl + "/chat/completions"}）共用，
     * 避免出现 {@code //chat/completions} 这类双斜杠路径。
     *
     * @param baseUrl 原始根地址
     * @return 不带尾部斜杠的根地址
     * @throws IllegalArgumentException baseUrl 为 null / 空白，或去掉斜杠后为空
     */
    public static String normalizeBaseUrl(String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalArgumentException("AI Provider 未配置 base-url，无法构建 OpenAI 客户端");
        }
        String result = baseUrl.trim();
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        if (result.isEmpty()) {
            throw new IllegalArgumentException("AI Provider base-url 格式无效");
        }
        return result;
    }
}
