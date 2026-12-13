package com.manbo.modules.auth.security;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.modules.aiprovider.service.CurrentUserContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Objects;

/**
 * 业务资源多租户归属校验守卫。
 * <p>约定：列表/统计接口统一按 {@link #currentUserId()} 过滤；
 * 单条/批量读写接口通过 {@link #assertOwnerOrAdmin(Long, String)} 校验，本人或管理员放行。</p>
 */
@Component
@RequiredArgsConstructor
public class ResourceOwnershipGuard {

    private final CurrentUserContext currentUserContext;

    public Long currentUserId() {
        return currentUserContext.currentUserId();
    }

    public boolean isOwnerOrAdmin(Long ownerUserId) {
        Long currentUserId = currentUserContext.currentUserId();
        return (ownerUserId != null && Objects.equals(ownerUserId, currentUserId))
                || currentUserContext.isAdmin();
    }

    public void assertOwnerOrAdmin(Long ownerUserId, String resourceName) {
        if (!isOwnerOrAdmin(ownerUserId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权访问该" + resourceName);
        }
    }

    /**
     * 兼容 voice_interview_sessions.user_id 为 String 的旧列。
     */
    public void assertOwnerOrAdmin(String rawOwnerUserId, String resourceName) {
        Long parsed = null;
        if (rawOwnerUserId != null && !rawOwnerUserId.isBlank()) {
            try {
                parsed = Long.parseLong(rawOwnerUserId.trim());
            } catch (NumberFormatException ignored) {
                parsed = null;
            }
        }
        assertOwnerOrAdmin(parsed, resourceName);
    }
}
