package com.manbo.modules.auth.controller;

import com.manbo.common.api.Result;
import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.modules.auth.model.UserRole;
import com.manbo.modules.auth.security.AuthenticatedUser;
import com.manbo.modules.auth.service.AuthService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ExtendWith(MockitoExtension.class)
@DisplayName("认证控制器 /api/auth/me 测试")
class AuthControllerTest {

    @Mock
    private AuthService authService;

    @InjectMocks
    private AuthController authController;

    @Test
    @DisplayName("普通用户访问 /me 应返回当前用户信息且 admin=false")
    void shouldReturnCurrentUserForRegularUser() {
        AuthenticatedUser principal = new AuthenticatedUser(10L, "alice", UserRole.USER);

        Result<AuthController.CurrentUserResponse> result = authController.me(principal);

        assertThat(result.isSuccess()).isTrue();
        assertThat(result.getData()).isNotNull();
        assertThat(result.getData().userId()).isEqualTo(10L);
        assertThat(result.getData().username()).isEqualTo("alice");
        assertThat(result.getData().role()).isEqualTo(UserRole.USER);
        assertThat(result.getData().admin()).isFalse();
    }

    @Test
    @DisplayName("管理员访问 /me 应返回 admin=true")
    void shouldReturnAdminFlagForAdminUser() {
        AuthenticatedUser principal = new AuthenticatedUser(1L, "admin", UserRole.ADMIN);

        Result<AuthController.CurrentUserResponse> result = authController.me(principal);

        assertThat(result.isSuccess()).isTrue();
        assertThat(result.getData()).isNotNull();
        assertThat(result.getData().role()).isEqualTo(UserRole.ADMIN);
        assertThat(result.getData().admin()).isTrue();
    }

    @Test
    @DisplayName("未认证访问 /me 应抛出 UNAUTHORIZED 业务异常")
    void shouldThrowUnauthorizedWhenPrincipalIsNull() {
        assertThatThrownBy(() -> authController.me(null))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                        .isEqualTo(ErrorCode.UNAUTHORIZED.getCode()));
    }
}
