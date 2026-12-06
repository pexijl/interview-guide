package com.manbo.infrastructure.ai.speech;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * {@link AiSpeechGateway} 统一 Micrometer 指标采集器（低基数 Tag 设计）。
 */
@Component
public class AiSpeechMetrics {

    private static final String METRIC_REQUESTS = "app.ai.speech.requests";
    private static final String METRIC_LATENCY = "app.ai.speech.latency";

    private final MeterRegistry meterRegistry;

    public AiSpeechMetrics(@Autowired(required = false) MeterRegistry meterRegistry) {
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

    private String normalizeTag(String raw) {
        if (!StringUtils.hasText(raw)) {
            return "unknown";
        }
        return raw.trim().toLowerCase(Locale.ROOT);
    }
}
