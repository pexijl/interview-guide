package com.manbo.infrastructure.ai.port;

/**
 * 当前请求用户上下文只读端口（消除 infrastructure/ai 对 modules/aiprovider 的反向依赖）。
 */
public interface AiUserContext {

    long SYSTEM_OWNER_KEY = 0L;
    long DEFAULT_LOCAL_USER_ID = 0L;
    String DEFAULT_SCENE = "DEFAULT";

    Long currentUserId();

    boolean isAdmin();
}
