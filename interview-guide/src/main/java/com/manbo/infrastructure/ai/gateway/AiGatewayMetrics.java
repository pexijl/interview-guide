package com.manbo.infrastructure.ai.gateway;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * {@link AiGatewayService} 统一 Micrometer 指标采集器（低基数 Tag 设计）。
 */
@Component
public class AiGatewayMetrics {

    private static final String METRIC_REQUESTS = "app.ai.gateway.requests";
    private static final String METRIC_LATENCY = "app.ai.gateway.latency";
    private static final String METRIC_TTFT = "app.ai.gateway.ttft";
    private static final String METRIC_TOKENS = "app.ai.gateway.tokens";

    private final MeterRegistry meterRegistry;

    public AiGatewayMetrics(@Autowired(required = false) MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
    }

    public void recordSuccess(String operation, String protocol, String scene, long startNanos) {
        if (meterRegistry == null) {
            return;
        }
        String p = normalizeTag(protocol);
        String s = normalizeTag(scene);
        meterRegistry.counter(METRIC_REQUESTS, Tags.of(
                "operation", operation,
                "protocol", p,
                "scene", s,
                "status", "success",
                "error_code", "none"
        )).increment();
        meterRegistry.timer(METRIC_LATENCY, Tags.of(
                "operation", operation,
                "protocol", p,
                "scene", s,
                "status", "success"
        )).record(System.nanoTime() - startNanos, TimeUnit.NANOSECONDS);
    }

    public void recordFailure(String operation, String protocol, String scene, int errorCode, long startNanos) {
        if (meterRegistry == null) {
            return;
        }
        String p = normalizeTag(protocol);
        String s = normalizeTag(scene);
        meterRegistry.counter(METRIC_REQUESTS, Tags.of(
                "operation", operation,
                "protocol", p,
                "scene", s,
                "status", "error",
                "error_code", String.valueOf(errorCode)
        )).increment();
        meterRegistry.timer(METRIC_LATENCY, Tags.of(
                "operation", operation,
                "protocol", p,
                "scene", s,
                "status", "error"
        )).record(System.nanoTime() - startNanos, TimeUnit.NANOSECONDS);
    }

    public void recordTtft(String protocol, String scene, long startNanos) {
        if (meterRegistry == null) {
            return;
        }
        meterRegistry.timer(METRIC_TTFT, Tags.of(
                "protocol", normalizeTag(protocol),
                "scene", normalizeTag(scene)
        )).record(System.nanoTime() - startNanos, TimeUnit.NANOSECONDS);
    }

    public void recordUsage(String protocol, String scene, Usage usage) {
        if (meterRegistry == null || usage == null) {
            return;
        }
        String p = normalizeTag(protocol);
        String s = normalizeTag(scene);
        Integer promptTokens = usage.getPromptTokens();
        if (promptTokens != null && promptTokens > 0) {
            meterRegistry.counter(METRIC_TOKENS, Tags.of(
                    "protocol", p, "scene", s, "type", "prompt"
            )).increment(promptTokens);
        }
        Integer completionTokens = usage.getCompletionTokens();
        if (completionTokens != null && completionTokens > 0) {
            meterRegistry.counter(METRIC_TOKENS, Tags.of(
                    "protocol", p, "scene", s, "type", "completion"
            )).increment(completionTokens);
        }
    }

    private String normalizeTag(String raw) {
        if (!StringUtils.hasText(raw)) {
            return "unknown";
        }
        return raw.trim().toLowerCase(Locale.ROOT);
    }
}
