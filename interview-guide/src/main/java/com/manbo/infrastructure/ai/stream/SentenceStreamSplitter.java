package com.manbo.infrastructure.ai.stream;

import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * 面向语音播报的流式断句与纯文本归一化组件（零业务依赖）。
 */
@Component
public class SentenceStreamSplitter {

    private static final String TERMINAL_PUNCTUATION = "。！？；!?;.";
    private static final int MIN_EMIT_INTERVAL_MS = 80;
    private static final int MIN_CHARS_DELTA = 4;
    private static final int MIN_MAX_CHARS = 80;

    /**
     * 消费流式文本增量：按句子终止标点触发 {@code onSentence}，按节流节奏触发 {@code onToken}，
     * 流结束后补发尾句并返回适合朗读的归一化完整文本。
     */
    public String consumeStream(
            Flux<String> tokenFlux,
            int configuredEmitIntervalMs,
            int configuredMinCharsDelta,
            int configuredMaxChars,
            Consumer<String> onToken,
            Consumer<String> onSentence
    ) {
        StringBuilder raw = new StringBuilder();
        AtomicLong lastEmitNanos = new AtomicLong(System.nanoTime());
        AtomicInteger lastEmitLength = new AtomicInteger(0);
        AtomicInteger lastSentenceEnd = new AtomicInteger(0);

        int emitIntervalMs = Math.max(MIN_EMIT_INTERVAL_MS, configuredEmitIntervalMs);
        int minCharsDelta = Math.max(MIN_CHARS_DELTA, configuredMinCharsDelta);

        tokenFlux.doOnNext(token -> {
            if (token == null || token.isEmpty()) {
                return;
            }
            raw.append(token);

            if (onSentence != null && hasTerminalSince(token)) {
                String normalized = normalizeRealtimeText(raw.toString());
                int currentEnd = normalized.length();
                if (currentEnd > lastSentenceEnd.get()) {
                    String sentence = normalized.substring(lastSentenceEnd.get()).trim();
                    if (!sentence.isEmpty()) {
                        onSentence.accept(sentence);
                    }
                    lastSentenceEnd.set(currentEnd);
                }
            }

            if (onToken == null) {
                return;
            }
            long now = System.nanoTime();
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(now - lastEmitNanos.get());
            int currentLength = raw.length();
            if (elapsedMs < emitIntervalMs || currentLength - lastEmitLength.get() < minCharsDelta) {
                return;
            }
            String normalized = normalizeRealtimeText(raw.toString());
            if (normalized.isBlank()) {
                return;
            }
            onToken.accept(normalized);
            lastEmitNanos.set(now);
            lastEmitLength.set(normalized.length());
        }).blockLast();

        if (onSentence != null) {
            String normalized = normalizeRealtimeText(raw.toString());
            if (normalized.length() > lastSentenceEnd.get()) {
                String remaining = normalized.substring(lastSentenceEnd.get()).trim();
                if (!remaining.isEmpty()) {
                    onSentence.accept(remaining);
                }
            }
        }

        String optimized = optimizeForVoice(raw.toString(), configuredMaxChars);
        if (onToken != null && !optimized.isBlank()) {
            onToken.accept(optimized);
        }
        return optimized;
    }

    public String optimizeForVoice(String content, int configuredMaxChars) {
        String normalized = normalizeRealtimeText(content);
        if (normalized.isBlank()) {
            return "请继续。";
        }
        int maxChars = Math.max(MIN_MAX_CHARS, configuredMaxChars);
        if (normalized.length() <= maxChars) {
            return normalized;
        }
        String truncated = normalized.substring(0, maxChars);
        int lastTerminal = -1;
        for (int i = truncated.length() - 1; i >= 0; i--) {
            if (TERMINAL_PUNCTUATION.indexOf(truncated.charAt(i)) >= 0) {
                lastTerminal = i;
                break;
            }
        }
        if (lastTerminal >= maxChars / 2) {
            return truncated.substring(0, lastTerminal + 1);
        }
        return truncated + "…";
    }

    public String normalizeRealtimeText(String content) {
        if (content == null || content.isBlank()) {
            return "";
        }
        return content
                .replace("**", "")
                .replace("```", "")
                .replace("`", "")
                .replaceAll("(?m)^\\s*[-*+]\\s*", "")
                .replaceAll("\\s+", " ")
                .trim();
    }

    public boolean hasTerminalSince(String token) {
        for (int i = 0; i < token.length(); i++) {
            if (TERMINAL_PUNCTUATION.indexOf(token.charAt(i)) >= 0) {
                return true;
            }
        }
        return false;
    }
}
