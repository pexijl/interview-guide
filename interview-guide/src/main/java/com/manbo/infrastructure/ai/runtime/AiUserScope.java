package com.manbo.infrastructure.ai.runtime;

import java.util.function.Supplier;

/**
 * 基于 Java 27 {@link ScopedValue} 的异步线程用户 ID 透传作用域。
 *
 * <p>用于 Redis Stream 消费者、WebSocket 后台线程池等无 HTTP SecurityContext 的执行链路，
 * 由统一入口绑定发起任务的 {@code userId}，供 {@code CurrentUserContext} 读取。</p>
 */
public final class AiUserScope {

    public static final ScopedValue<Long> USER_ID = ScopedValue.newInstance();

    private AiUserScope() {
    }

    public static Long currentUserId() {
        return USER_ID.isBound() ? USER_ID.get() : null;
    }

    public static void runWithUserId(Long userId, Runnable action) {
        if (userId == null) {
            action.run();
            return;
        }
        ScopedValue.where(USER_ID, userId).run(action);
    }

    public static <T> T callWithUserId(Long userId, Supplier<T> action) {
        if (userId == null) {
            return action.get();
        }
        return ScopedValue.where(USER_ID, userId).call(action::get);
    }

    public static long parseUserIdOrSystem(String rawUserId) {
        if (rawUserId == null || rawUserId.isBlank()) {
            return com.manbo.infrastructure.ai.port.AiUserContext.SYSTEM_OWNER_KEY;
        }
        try {
            long id = Long.parseLong(rawUserId.trim());
            return id > 0 ? id : com.manbo.infrastructure.ai.port.AiUserContext.SYSTEM_OWNER_KEY;
        } catch (NumberFormatException e) {
            return com.manbo.infrastructure.ai.port.AiUserContext.SYSTEM_OWNER_KEY;
        }
    }
}
