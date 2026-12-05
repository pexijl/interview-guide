package com.manbo.modules.aiprovider.service;

import com.manbo.infrastructure.ai.port.AiUserContext;
import org.springframework.stereotype.Component;

/**
 * 当前请求用户上下文（RBAC 落地前的单用户过渡实现）。
 *
 * <p>过渡期统一返回本地哨兵用户 ID {@code 0L} 且具备管理员权限；
 * P4 接入认证授权后，仅需在此类中从 SecurityContext 读取真实用户 ID 与角色即可。
 */
@Component
public class CurrentUserContext implements AiUserContext {

    public static final long SYSTEM_OWNER_KEY = 0L;
    public static final long DEFAULT_LOCAL_USER_ID = 0L;

    public Long currentUserId() {
        return DEFAULT_LOCAL_USER_ID;
    }

    public boolean isAdmin() {
        return true;
    }
}
