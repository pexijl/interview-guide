package com.manbo.modules.aiprovider.service;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.infrastructure.ai.port.AiUserContext;
import com.manbo.infrastructure.ai.runtime.AiUserScope;
import com.manbo.modules.auth.security.AuthenticatedUser;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.util.Optional;

@Component
public class CurrentUserContext implements AiUserContext {

    public static final long SYSTEM_OWNER_KEY = AiUserContext.SYSTEM_OWNER_KEY;

    @Override
    public Long currentUserId() {
        // 1. 异步线程 / WebSocket 后台线程池优先读取 ScopedValue
        Long scopedUserId = AiUserScope.currentUserId();
        if (scopedUserId != null) {
            return scopedUserId;
        }
        // 2. 正常 HTTP 请求线程从 SecurityContext 读取
        return findPrincipal()
                .map(AuthenticatedUser::userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.UNAUTHORIZED, "未登录或用户上下文缺失"));
    }

    /**
     * 安全读取当前用户 ID（供定时恢复调度器等无登录态场景入队时使用，无上下文返回 SYSTEM_OWNER_KEY=0L）。
     */
    public Long currentUserIdOrSystem() {
        Long scopedUserId = AiUserScope.currentUserId();
        if (scopedUserId != null) {
            return scopedUserId;
        }
        return findPrincipal()
                .map(AuthenticatedUser::userId)
                .orElse(SYSTEM_OWNER_KEY);
    }

    @Override
    public boolean isAdmin() {
        return findPrincipal()
                .map(AuthenticatedUser::isAdmin)
                .orElseThrow(() -> new BusinessException(ErrorCode.UNAUTHORIZED, "未登录或用户上下文缺失"));
    }

    private Optional<AuthenticatedUser> findPrincipal() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated() && auth.getPrincipal() instanceof AuthenticatedUser user) {
            return Optional.of(user);
        }
        return Optional.empty();
    }
}
