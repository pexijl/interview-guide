package com.manbo.infrastructure.ai.speech;

import lombok.Builder;

import java.util.function.Consumer;

/**
 * 实时语音识别（ASR）事件回调契约。
 *
 * @param onFinal   完整句子/分段转写完成回调（可选）
 * @param onPartial 实时增量字幕回调（可选）
 * @param onReady   会话握手并完成配置就绪回调（可选）
 * @param onError   连接或识别异常回调（可选）
 * @param onClosed  底层连接关闭回调（可选，门面层会包装用于清理会话表）
 */
@Builder
public record AsrCallbacks(
        Consumer<String> onFinal,
        Consumer<String> onPartial,
        Runnable onReady,
        Consumer<Throwable> onError,
        Runnable onClosed
) {

    public void emitFinal(String text) {
        if (onFinal != null && text != null) {
            onFinal.accept(text);
        }
    }

    public void emitPartial(String text) {
        if (onPartial != null && text != null) {
            onPartial.accept(text);
        }
    }

    public void emitReady() {
        if (onReady != null) {
            onReady.run();
        }
    }

    public void emitError(Throwable error) {
        if (onError != null && error != null) {
            onError.accept(error);
        }
    }

    public void emitClosed() {
        if (onClosed != null) {
            onClosed.run();
        }
    }

    /**
     * 叠加关闭钩子：先执行门面清理，再触发业务侧原有的 {@code onClosed}。
     */
    public AsrCallbacks withOnClosed(Runnable gatewayCleanup) {
        Runnable existing = this.onClosed;
        Runnable composed = () -> {
            try {
                if (gatewayCleanup != null) {
                    gatewayCleanup.run();
                }
            } finally {
                if (existing != null) {
                    existing.run();
                }
            }
        };
        return AsrCallbacks.builder()
                .onFinal(onFinal)
                .onPartial(onPartial)
                .onReady(onReady)
                .onError(onError)
                .onClosed(composed)
                .build();
    }
}
