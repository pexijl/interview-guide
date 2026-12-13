package com.manbo.infrastructure.ai.runtime;

import java.util.function.Supplier;

/**
 * 基于 Java 27 {@link ScopedValue} 的 Embedding 模型 ID 隐式透传作用域。
 *
 * <p>Spring AI {@code PgVectorStore} 的 {@code add()} / {@code similaritySearch()} 接口无法直接传递
 * {@code modelId}；调用方通过本工具类绑定知识库固化的 {@code embedding_model_id}，
 * 惰性 {@code EmbeddingModel} 代理在真正执行向量化时读取该值并走第 1 级显式路由。</p>
 */
public final class EmbeddingModelScope {

    public static final ScopedValue<Long> MODEL_ID = ScopedValue.newInstance();

    private EmbeddingModelScope() {
    }

    /**
     * 获取当前作用域绑定的 Embedding 模型 ID；未绑定时返回 {@code null}（交由解析链走 SYSTEM 默认）。
     */
    public static Long currentModelId() {
        return MODEL_ID.isBound() ? MODEL_ID.get() : null;
    }

    /**
     * 在指定 Embedding 模型 ID 作用域内执行无返回值操作；{@code modelId == null} 时直接执行。
     */
    public static void runWithModelId(Long modelId, Runnable action) {
        if (modelId == null) {
            action.run();
            return;
        }
        ScopedValue.where(MODEL_ID, modelId).run(action);
    }

    /**
     * 在指定 Embedding 模型 ID 作用域内执行有返回值操作；{@code modelId == null} 时直接执行。
     */
    public static <T> T callWithModelId(Long modelId, Supplier<T> action) {
        if (modelId == null) {
            return action.get();
        }
        return ScopedValue.where(MODEL_ID, modelId).call(action::get);
    }
}
