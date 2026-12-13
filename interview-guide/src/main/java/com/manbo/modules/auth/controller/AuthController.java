package com.manbo.modules.auth.controller;

import com.manbo.common.api.Result;
import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.modules.auth.model.UserRole;
import com.manbo.modules.auth.security.AuthenticatedUser;
import com.manbo.modules.auth.service.AuthService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    @PostMapping("/register")
    public Result<AuthService.AuthResponse> register(@RequestBody @Valid AuthRequest request) {
        return Result.success(authService.register(request.username(), request.password()));
    }

    @PostMapping("/login")
    public Result<AuthService.AuthResponse> login(@RequestBody @Valid AuthRequest request) {
        return Result.success(authService.login(request.username(), request.password()));
    }

    @GetMapping("/me")
    public Result<CurrentUserResponse> me(@AuthenticationPrincipal AuthenticatedUser user) {
        if (user == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "未登录或令牌已失效");
        }
        return Result.success(new CurrentUserResponse(
                user.userId(),
                user.username(),
                user.role(),
                user.isAdmin()
        ));
    }

    public record AuthRequest(
            @NotBlank(message = "用户名不能为空") String username,
            @NotBlank(message = "密码不能为空") String password
    ) {
    }

    public record CurrentUserResponse(
            Long userId,
            String username,
            UserRole role,
            boolean admin
    ) {
    }
}
