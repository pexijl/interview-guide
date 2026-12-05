package com.manbo.modules.auth.controller;

import com.manbo.common.api.Result;
import com.manbo.modules.auth.service.AuthService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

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

    public record AuthRequest(
            @NotBlank(message = "用户名不能为空") String username,
            @NotBlank(message = "密码不能为空") String password
    ) {
    }
}
