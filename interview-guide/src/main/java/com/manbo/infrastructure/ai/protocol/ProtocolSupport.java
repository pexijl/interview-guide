package com.manbo.infrastructure.ai.protocol;

import com.manbo.infrastructure.ai.runtime.ResolvedAiConfig;
import com.manbo.infrastructure.ai.model.ProviderTestResult;
import com.openai.client.OpenAIClient;
import com.openai.client.OpenAIClientImpl;
import com.openai.core.ClientOptions;
import com.openai.core.Timeout;
import com.openai.credential.BearerTokenCredential;
import io.micrometer.observation.ObservationRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.ollama.api.OllamaApi;
import org.springframework.http.MediaType;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.net.URI;
import java.time.Duration;
import java.util.Map;

/**
 * 协议适配器包内公共辅助方法：URL 规范化、共享连接池装配 OpenAIClient/OllamaApi、参数安全提取与通用探活。
 */
@Slf4j
final class ProtocolSupport {

    static final int MAX_PROBE_TIMEOUT_MS = 15_000;
    private static final int DEFAULT_CONNECT_TIMEOUT_MS = 10_000;

    private ProtocolSupport() {
    }

    static String normalizeBaseUrl(String baseUrl) {
        if (!StringUtils.hasText(baseUrl)) {
            throw new IllegalArgumentException("baseUrl 不能为空");
        }
        String result = baseUrl.trim();
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        if (result.isEmpty()) {
            throw new IllegalArgumentException("baseUrl 格式无效");
        }
        return result;
    }

    static String joinUrl(String baseUrl, String endpointPath, String defaultEndpointPath) {
        String normalizedBase = normalizeBaseUrl(baseUrl);
        String path = StringUtils.hasText(endpointPath) ? endpointPath.trim() : defaultEndpointPath;
        if (!path.startsWith("/")) {
            path = "/" + path;
        }
        return normalizedBase + path;
    }

    /**
     * 基于 {@link ModelBuildContext} 提供的共享连接池构建轻量 {@link OpenAIClient}。
     */
    static OpenAIClient buildOpenAiClient(ResolvedAiConfig config, ModelBuildContext ctx) {
        String baseUrl = normalizeBaseUrl(config.baseUrl());
        String apiKey = config.decryptedApiKey() == null ? "" : config.decryptedApiKey().trim();
        int readTimeoutMs = config.timeoutMs();
        int connectTimeoutMs = Math.min(DEFAULT_CONNECT_TIMEOUT_MS, readTimeoutMs);

        Timeout timeout = Timeout.builder()
                .connect(Duration.ofMillis(connectTimeoutMs))
                .read(Duration.ofMillis(readTimeoutMs))
                .build();

        ClientOptions.Builder optionsBuilder = ClientOptions.Companion.builder()
                .apiKey(apiKey)
                .credential(BearerTokenCredential.create(apiKey))
                .baseUrl(baseUrl)
                .timeout(timeout)
                .maxRetries(config.maxRetries())
                .httpClient(ctx.openAiHttpClient(config.scope(), readTimeoutMs));

        config.mergedHeaders().forEach((k, v) -> {
            if (StringUtils.hasText(k) && v != null) {
                optionsBuilder.putHeader(k.trim(), v);
            }
        });

        return new OpenAIClientImpl(optionsBuilder.build());
    }

    /**
     * 基于 {@link ModelBuildContext} 提供的共享连接池构建轻量 {@link OllamaApi}。
     */
    static OllamaApi buildOllamaApi(ResolvedAiConfig config, ModelBuildContext ctx) {
        String baseUrl = normalizeBaseUrl(config.baseUrl());
        RestClient.Builder restBuilder = ctx.restClientBuilder(config.scope(), config.timeoutMs());
        var webBuilder = ctx.webClientBuilder(config.scope(), config.timeoutMs());

        if (StringUtils.hasText(config.decryptedApiKey())) {
            String bearer = "Bearer " + config.decryptedApiKey().trim();
            restBuilder.defaultHeader("Authorization", bearer);
            webBuilder.defaultHeader("Authorization", bearer);
        }
        config.mergedHeaders().forEach((k, v) -> {
            if (StringUtils.hasText(k) && v != null) {
                restBuilder.defaultHeader(k.trim(), v);
                webBuilder.defaultHeader(k.trim(), v);
            }
        });

        return OllamaApi.builder()
                .baseUrl(baseUrl)
                .restClientBuilder(restBuilder)
                .webClientBuilder(webBuilder)
                .build();
    }

    /**
     * 执行 JSON POST 连通性探活，复用按 scope 隔离的共享连接池并将错误收敛为 {@link ProviderTestResult}。
     */
    static ProviderTestResult postJsonProbe(
            ResolvedAiConfig config,
            ModelBuildContext ctx,
            String defaultEndpointPath,
            Map<String, Object> requestBody,
            boolean sendBearerAuth
    ) {
        String targetUrl = joinUrl(config.baseUrl(), config.endpointPath(), defaultEndpointPath);
        int probeTimeoutMs = Math.min(config.timeoutMs(), MAX_PROBE_TIMEOUT_MS);
        try {
            RestClient.Builder builder = ctx.restClientBuilder(config.scope(), probeTimeoutMs);
            if (sendBearerAuth && StringUtils.hasText(config.decryptedApiKey())) {
                builder.defaultHeader("Authorization", "Bearer " + config.decryptedApiKey().trim());
            }
            config.mergedHeaders().forEach((k, v) -> {
                if (StringUtils.hasText(k) && v != null) {
                    builder.defaultHeader(k.trim(), v);
                }
            });

            builder.build()
                    .post()
                    .uri(URI.create(targetUrl))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(requestBody)
                    .retrieve()
                    .toEntity(String.class);

            log.info("AI 协议探活成功: protocol={}, targetUrl={}, model={}",
                    config.effectiveProtocol(), targetUrl, config.modelName());
            return ProviderTestResult.builder()
                    .success(true)
                    .message("连接成功")
                    .model(config.modelName())
                    .build();
        } catch (RestClientResponseException e) {
            String body = abbreviate(e.getResponseBodyAsString());
            log.warn("AI 协议探活响应失败: protocol={}, targetUrl={}, model={}, status={}, body={}",
                    config.effectiveProtocol(), targetUrl, config.modelName(), e.getStatusCode().value(), body);
            return ProviderTestResult.builder()
                    .success(false)
                    .message(String.format("连接失败: HTTP %d on %s, body=%s",
                            e.getStatusCode().value(), targetUrl, body))
                    .model(config.modelName())
                    .build();
        } catch (Exception e) {
            log.warn("AI 协议探活网络失败: protocol={}, targetUrl={}, model={}, error={}",
                    config.effectiveProtocol(), targetUrl, config.modelName(), e.getMessage());
            return ProviderTestResult.builder()
                    .success(false)
                    .message(String.format("连接失败: %s on %s: %s",
                            e.getClass().getSimpleName(), targetUrl, e.getMessage()))
                    .model(config.modelName())
                    .build();
        }
    }

    static ObservationRegistry safeObservationRegistry(ModelBuildContext ctx) {
        ObservationRegistry registry = ctx.observationRegistry();
        return registry != null ? registry : ObservationRegistry.NOOP;
    }

    static Double getDoubleParam(Map<String, Object> params, String key) {
        Object val = params.get(key);
        if (val instanceof Number n) {
            return n.doubleValue();
        }
        if (val instanceof String s && StringUtils.hasText(s)) {
            try {
                return Double.parseDouble(s.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    static Integer getIntParam(Map<String, Object> params, String key) {
        Object val = params.get(key);
        if (val instanceof Number n) {
            return n.intValue();
        }
        if (val instanceof String s && StringUtils.hasText(s)) {
            try {
                return Integer.parseInt(s.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    static Boolean getBooleanParam(Map<String, Object> params, String key) {
        Object val = params.get(key);
        if (val instanceof Boolean b) {
            return b;
        }
        if (val instanceof String s && StringUtils.hasText(s)) {
            return Boolean.parseBoolean(s.trim());
        }
        return null;
    }

    static String getStringParam(Map<String, Object> params, String key) {
        Object val = params.get(key);
        if (val == null) {
            return null;
        }
        String s = val.toString().trim();
        return s.isEmpty() ? null : s;
    }

    private static String abbreviate(String text) {
        if (!StringUtils.hasText(text)) {
            return "[no body]";
        }
        String normalized = text.replaceAll("\\s+", " ").trim();
        return normalized.length() <= 200 ? normalized : normalized.substring(0, 200) + "...";
    }
}
