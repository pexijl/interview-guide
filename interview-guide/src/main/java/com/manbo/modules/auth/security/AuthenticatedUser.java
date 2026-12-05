package com.manbo.modules.auth.security;

import com.manbo.modules.auth.model.UserRole;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.List;

public record AuthenticatedUser(
        Long userId,
        String username,
        UserRole role
) {
    public static final String AUTHORITY_SYSTEM_MANAGE = "ai:provider:system:manage";

    public boolean isAdmin() {
        return role == UserRole.ADMIN;
    }

    public List<GrantedAuthority> toAuthorities() {
        if (isAdmin()) {
            return List.of(
                    new SimpleGrantedAuthority("ROLE_ADMIN"),
                    new SimpleGrantedAuthority(AUTHORITY_SYSTEM_MANAGE)
            );
        }
        return List.of(new SimpleGrantedAuthority("ROLE_USER"));
    }
}
