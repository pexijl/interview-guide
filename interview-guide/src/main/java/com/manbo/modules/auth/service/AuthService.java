package com.manbo.modules.auth.service;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.modules.auth.model.UserEntity;
import com.manbo.modules.auth.model.UserRole;
import com.manbo.modules.auth.repository.UserRepository;
import com.manbo.modules.auth.security.AuthenticatedUser;
import com.manbo.modules.auth.security.JwtTokenService;
import com.manbo.modules.auth.security.SecurityProperties;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenService jwtTokenService;
    private final SecurityProperties securityProperties;

    @PostConstruct
    @Transactional
    public void bootstrapAdminIfConfigured() {
        String adminUser = securityProperties.getBootstrapAdminUsername();
        String adminPass = securityProperties.getBootstrapAdminPassword();
        if (!StringUtils.hasText(adminUser) || !StringUtils.hasText(adminPass)) {
            return;
        }
        if (userRepository.existsByUsername(adminUser.trim())) {
            return;
        }
        userRepository.save(UserEntity.builder()
                .username(adminUser.trim())
                .passwordHash(passwordEncoder.encode(adminPass))
                .role(UserRole.ADMIN)
                .enabled(true)
                .build());
        log.info("已初始化默认管理员账号: username={}", adminUser.trim());
    }

    @Transactional
    public AuthResponse register(String username, String password) {
        String normalized = username == null ? "" : username.trim();
        if (normalized.length() < 3 || normalized.length() > 64) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "用户名长度需在 3~64 位之间");
        }
        if (password == null || password.length() < 6) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "密码长度至少 6 位");
        }
        if (userRepository.existsByUsername(normalized)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "用户名已存在");
        }
        UserEntity saved = userRepository.save(UserEntity.builder()
                .username(normalized)
                .passwordHash(passwordEncoder.encode(password))
                .role(UserRole.USER)
                .enabled(true)
                .build());
        AuthenticatedUser principal = new AuthenticatedUser(saved.getId(), saved.getUsername(), saved.getRole());
        return new AuthResponse(jwtTokenService.issueToken(principal), saved.getId(), saved.getUsername(), saved.getRole());
    }

    @Transactional(readOnly = true)
    public AuthResponse login(String username, String password) {
        String normalized = username == null ? "" : username.trim();
        UserEntity user = userRepository.findByUsername(normalized)
                .orElseThrow(() -> new BusinessException(ErrorCode.UNAUTHORIZED, "用户名或密码错误"));
        if (!user.isEnabled()) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "账号已禁用");
        }
        if (password == null || !passwordEncoder.matches(password, user.getPasswordHash())) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "用户名或密码错误");
        }
        AuthenticatedUser principal = new AuthenticatedUser(user.getId(), user.getUsername(), user.getRole());
        return new AuthResponse(jwtTokenService.issueToken(principal), user.getId(), user.getUsername(), user.getRole());
    }

    public record AuthResponse(String token, Long userId, String username, UserRole role) {
    }
}
