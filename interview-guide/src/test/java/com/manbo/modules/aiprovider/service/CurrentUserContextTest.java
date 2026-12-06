package com.manbo.modules.aiprovider.service;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.infrastructure.ai.port.AiUserContext;
import com.manbo.infrastructure.ai.runtime.AiUserScope;
import com.manbo.modules.auth.model.UserRole;
import com.manbo.modules.auth.security.AuthenticatedUser;
import org.junit.jupiter.api.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.ThrowableAssert.ThrowingCallable;

/**
 * {@link CurrentUserContext} 单元测试。
 *
 * <p>该类无构造器依赖，直接 new 即可。两条上下文来源都用真实机制驱动，不打桩：
 * <ul>
 *   <li>异步链路：通过 {@link AiUserScope#callWithUserId} / {@link AiUserScope#runWithUserId}
 *       真正绑定 {@link ScopedValue}；</li>
 *   <li>HTTP 链路：往 {@link SecurityContextHolder} 写入真实
 *       {@link UsernamePasswordAuthenticationToken}。</li>
 * </ul>
 *
 * <p>关键契约：{@code currentUserId} / {@code currentUserIdOrSystem} 中 ScopedValue 优先于
 * SecurityContext；而 {@code isAdmin} 完全不读 ScopedValue，只认 SecurityContext。
 */
@DisplayName("当前用户上下文")
class CurrentUserContextTest {

    private static final long SCOPED_USER_ID = 999L;

    private static final AuthenticatedUser ADMIN = new AuthenticatedUser(1L, "root", UserRole.ADMIN);
    private static final AuthenticatedUser USER = new AuthenticatedUser(2L, "alice", UserRole.USER);

    private final CurrentUserContext context = new CurrentUserContext();

    /**
     * 写入一个已认证、principal 为 {@link AuthenticatedUser} 的 SecurityContext。
     */
    private static void authenticate(AuthenticatedUser user) {
        setAuthentication(new UsernamePasswordAuthenticationToken(user, null, user.toAuthorities()));
    }

    // ------------------------------------------------------------------ currentUserId

    private static void setAuthentication(Authentication authentication) {
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    // ------------------------------------------------------------------ currentUserIdOrSystem

    /**
     * 断言抛出携带 UNAUTHORIZED 错误码的"未登录或用户上下文缺失"异常。
     */
    private static void assertUnauthorized(ThrowingCallable callable) {
        assertThatThrownBy(callable)
                .isInstanceOf(BusinessException.class)
                .hasMessage("未登录或用户上下文缺失")
                .satisfies(thrown -> assertThat(((BusinessException) thrown).getCode())
                        .isEqualTo(ErrorCode.UNAUTHORIZED.getCode()));
    }

    // ------------------------------------------------------------------ isAdmin

    @BeforeEach
    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    // ------------------------------------------------------------------ 常量与契约

    @Nested
    @DisplayName("currentUserId")
    class CurrentUserId {

        @Test
        @DisplayName("已登录时返回 SecurityContext 中的用户 ID")
        void shouldReturnUserIdFromSecurityContext() {
            authenticate(USER);

            assertThat(context.currentUserId()).isEqualTo(2L);
        }

        @Test
        @DisplayName("ScopedValue 已绑定时优先于 SecurityContext")
        void shouldPreferScopedValueOverSecurityContext() {
            authenticate(USER);

            Long result = AiUserScope.callWithUserId(SCOPED_USER_ID, () -> context.currentUserId());

            assertThat(result).isEqualTo(SCOPED_USER_ID);
        }

        @Test
        @DisplayName("仅绑定 ScopedValue、无 SecurityContext 时也能返回用户 ID")
        void shouldReturnScopedUserIdWithoutSecurityContext() {
            Long result = AiUserScope.callWithUserId(SCOPED_USER_ID, () -> context.currentUserId());

            assertThat(result).isEqualTo(SCOPED_USER_ID);
        }

        @Test
        @DisplayName("作用域结束后回退到 SecurityContext")
        void shouldFallBackToSecurityContextAfterScopeEnds() {
            authenticate(USER);

            AiUserScope.runWithUserId(SCOPED_USER_ID,
                    () -> assertThat(context.currentUserId()).isEqualTo(SCOPED_USER_ID));

            assertThat(context.currentUserId()).isEqualTo(2L);
        }

        @Test
        @DisplayName("绑定 null 时不建立作用域，直接回退到 SecurityContext")
        void shouldFallBackWhenScopedUserIdIsNull() {
            authenticate(USER);

            Long result = AiUserScope.callWithUserId(null, () -> context.currentUserId());

            assertThat(result).isEqualTo(2L);
        }

        @Test
        @DisplayName("无任何上下文时抛出未授权异常")
        void shouldThrowWhenNoContextAtAll() {
            assertUnauthorized(() -> context.currentUserId());
        }

        @Test
        @DisplayName("Authentication 为 null 时抛出未授权异常")
        void shouldThrowWhenAuthenticationIsNull() {
            setAuthentication(null);

            assertUnauthorized(() -> context.currentUserId());
        }

        @Test
        @DisplayName("Authentication 未认证时抛出未授权异常")
        void shouldThrowWhenNotAuthenticated() {
            setAuthentication(new UsernamePasswordAuthenticationToken(USER, null));

            assertUnauthorized(() -> context.currentUserId());
        }

        @Test
        @DisplayName("principal 不是 AuthenticatedUser 时抛出未授权异常")
        void shouldThrowWhenPrincipalIsNotAuthenticatedUser() {
            setAuthentication(new UsernamePasswordAuthenticationToken("anonymousUser", null,
                    List.of(new SimpleGrantedAuthority("ROLE_ANONYMOUS"))));

            assertUnauthorized(() -> context.currentUserId());
        }

        @Test
        @DisplayName("principal 的 userId 为 null 时抛出未授权异常")
        void shouldThrowWhenPrincipalUserIdIsNull() {
            authenticate(new AuthenticatedUser(null, "ghost", UserRole.USER));

            assertUnauthorized(() -> context.currentUserId());
        }
    }

    // ------------------------------------------------------------------ 辅助方法

    @Nested
    @DisplayName("currentUserIdOrSystem")
    class CurrentUserIdOrSystem {

        @Test
        @DisplayName("已登录时返回真实用户 ID")
        void shouldReturnUserIdWhenAuthenticated() {
            authenticate(USER);

            assertThat(context.currentUserIdOrSystem()).isEqualTo(2L);
        }

        @Test
        @DisplayName("ScopedValue 已绑定时优先于 SecurityContext")
        void shouldPreferScopedValueOverSecurityContext() {
            authenticate(USER);

            Long result = AiUserScope.callWithUserId(SCOPED_USER_ID, () -> context.currentUserIdOrSystem());

            assertThat(result).isEqualTo(SCOPED_USER_ID);
        }

        @Test
        @DisplayName("仅绑定 ScopedValue 时返回作用域中的用户 ID")
        void shouldReturnScopedUserIdWithoutSecurityContext() {
            Long result = AiUserScope.callWithUserId(SCOPED_USER_ID, () -> context.currentUserIdOrSystem());

            assertThat(result).isEqualTo(SCOPED_USER_ID);
        }

        @Test
        @DisplayName("无任何上下文时返回 SYSTEM_OWNER_KEY 而非抛异常")
        void shouldReturnSystemKeyWhenNoContextAtAll() {
            assertThat(context.currentUserIdOrSystem()).isEqualTo(CurrentUserContext.SYSTEM_OWNER_KEY);
        }

        @Test
        @DisplayName("Authentication 为 null 时返回 SYSTEM_OWNER_KEY")
        void shouldReturnSystemKeyWhenAuthenticationIsNull() {
            setAuthentication(null);

            assertThat(context.currentUserIdOrSystem()).isEqualTo(CurrentUserContext.SYSTEM_OWNER_KEY);
        }

        @Test
        @DisplayName("Authentication 未认证时返回 SYSTEM_OWNER_KEY")
        void shouldReturnSystemKeyWhenNotAuthenticated() {
            setAuthentication(new UsernamePasswordAuthenticationToken(USER, null));

            assertThat(context.currentUserIdOrSystem()).isEqualTo(CurrentUserContext.SYSTEM_OWNER_KEY);
        }

        @Test
        @DisplayName("principal 不是 AuthenticatedUser 时返回 SYSTEM_OWNER_KEY")
        void shouldReturnSystemKeyWhenPrincipalIsNotAuthenticatedUser() {
            setAuthentication(new UsernamePasswordAuthenticationToken("anonymousUser", null,
                    List.of(new SimpleGrantedAuthority("ROLE_ANONYMOUS"))));

            assertThat(context.currentUserIdOrSystem()).isEqualTo(CurrentUserContext.SYSTEM_OWNER_KEY);
        }

        @Test
        @DisplayName("principal 的 userId 为 null 时返回 SYSTEM_OWNER_KEY")
        void shouldReturnSystemKeyWhenPrincipalUserIdIsNull() {
            authenticate(new AuthenticatedUser(null, "ghost", UserRole.USER));

            assertThat(context.currentUserIdOrSystem()).isEqualTo(CurrentUserContext.SYSTEM_OWNER_KEY);
        }

        @Test
        @DisplayName("任何情况下都不返回 null")
        void shouldNeverReturnNull() {
            assertThat(context.currentUserIdOrSystem()).isNotNull();

            setAuthentication(null);

            assertThat(context.currentUserIdOrSystem()).isNotNull();
        }
    }

    @Nested
    @DisplayName("isAdmin")
    class IsAdmin {

        @Test
        @DisplayName("ADMIN 角色返回 true")
        void shouldReturnTrueForAdmin() {
            authenticate(ADMIN);

            assertThat(context.isAdmin()).isTrue();
        }

        @Test
        @DisplayName("USER 角色返回 false")
        void shouldReturnFalseForUser() {
            authenticate(USER);

            assertThat(context.isAdmin()).isFalse();
        }

        @Test
        @DisplayName("无任何上下文时抛出未授权异常")
        void shouldThrowWhenNoContextAtAll() {
            assertUnauthorized(() -> context.isAdmin());
        }

        @Test
        @DisplayName("Authentication 为 null 时抛出未授权异常")
        void shouldThrowWhenAuthenticationIsNull() {
            setAuthentication(null);

            assertUnauthorized(() -> context.isAdmin());
        }

        @Test
        @DisplayName("Authentication 未认证时抛出未授权异常")
        void shouldThrowWhenNotAuthenticated() {
            setAuthentication(new UsernamePasswordAuthenticationToken(ADMIN, null));

            assertUnauthorized(() -> context.isAdmin());
        }

        @Test
        @DisplayName("principal 不是 AuthenticatedUser 时抛出未授权异常")
        void shouldThrowWhenPrincipalIsNotAuthenticatedUser() {
            setAuthentication(new UsernamePasswordAuthenticationToken("anonymousUser", null,
                    List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));

            assertUnauthorized(() -> context.isAdmin());
        }

        @Test
        @DisplayName("仅绑定 ScopedValue 时仍抛未授权异常（isAdmin 不读作用域）")
        void shouldNotConsultScopedValue() {
            AiUserScope.runWithUserId(SCOPED_USER_ID, () -> assertUnauthorized(() -> context.isAdmin()));
        }

        @Test
        @DisplayName("绑定 ScopedValue 不影响 SecurityContext 中的管理员判定")
        void shouldStillUseSecurityContextWhenScopeBound() {
            authenticate(ADMIN);

            Boolean result = AiUserScope.callWithUserId(SCOPED_USER_ID, () -> context.isAdmin());

            assertThat(result).isTrue();
        }

        @Test
        @DisplayName("绑定 ScopedValue 时普通用户仍判定为非管理员")
        void shouldReturnFalseForUserWhenScopeBound() {
            authenticate(USER);

            Boolean result = AiUserScope.callWithUserId(SCOPED_USER_ID, () -> context.isAdmin());

            assertThat(result).isFalse();
        }
    }

    @Nested
    @DisplayName("常量与端口契约")
    class Constants {

        @Test
        @DisplayName("SYSTEM_OWNER_KEY 与端口常量一致且为 0")
        void shouldExposeSystemOwnerKey() {
            assertThat(CurrentUserContext.SYSTEM_OWNER_KEY)
                    .isEqualTo(AiUserContext.SYSTEM_OWNER_KEY)
                    .isZero();
        }

        @Test
        @DisplayName("实现 AiUserContext 端口")
        void shouldImplementPort() {
            assertThat(context).isInstanceOf(AiUserContext.class);
        }
    }
}
