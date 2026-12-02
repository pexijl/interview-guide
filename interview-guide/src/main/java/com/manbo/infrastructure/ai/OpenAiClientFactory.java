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
 */
public final class OpenAiClientFactory {

    /**
     * 建连超时：provider 不可达时要尽快失败，而不是挂住调用线程。
     */
    private static final int DEFAULT_CONNECT_TIMEOUT_MS = 10_000;

    /**
     * 读超时：覆盖长 prompt 与流式响应。
     */
    private static final int DEFAULT_READ_TIMEOUT_MS = 300_000;

    private OpenAiClientFactory() {
    }

    public static OpenAIClient create(String baseUrl, String apiKey) {
        return create(baseUrl, apiKey, DEFAULT_CONNECT_TIMEOUT_MS, DEFAULT_READ_TIMEOUT_MS);
    }

    public static OpenAIClient create(String baseUrl, String apiKey,
                                      int connectTimeoutMs, int readTimeoutMs) {
        String normalizedBaseUrl = normalizeBaseUrl(baseUrl);
        String normalizedApiKey = apiKey == null ? "" : apiKey.trim();
        if (connectTimeoutMs <= 0 || readTimeoutMs <= 0) {
            throw new IllegalArgumentException("OpenAI 客户端超时时间必须大于 0");
        }

        Timeout timeout = Timeout.builder()
                .connect(Duration.ofMillis(connectTimeoutMs))
                .read(Duration.ofMillis(readTimeoutMs))
                .build();

        ClientOptions options = ClientOptions.Companion.builder()
                .apiKey(normalizedApiKey)
                .credential(BearerTokenCredential.create(normalizedApiKey))
                .baseUrl(normalizedBaseUrl)
                .timeout(timeout)
                .httpClient(SpringAiOpenAiHttpClient.builder().timeout(timeout).build())
                .build();

        return new OpenAIClientImpl(options);
    }

    private static String normalizeBaseUrl(String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalArgumentException("LLM Provider 未配置 base-url，无法构建 OpenAI 客户端");
        }
        String result = baseUrl.trim();
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        if (result.isEmpty()) {
            throw new IllegalArgumentException("LLM Provider base-url 格式无效");
        }
        return result;
    }
}
