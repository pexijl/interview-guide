package com.manbo.modules.auth.service;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.modules.auth.model.UserEntity;
import com.manbo.modules.auth.model.UserRole;
import com.manbo.modules.auth.repository.UserRepository;
import com.manbo.modules.auth.security.AuthenticatedUser;
import com.manbo.modules.auth.security.JwtTokenService;
import com.manbo.modules.auth.security.SecurityProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * {@link AuthService} 单元测试。
 *
 * <p>仓库、密码编码器、令牌服务全部用 Mockito 打桩；{@link SecurityProperties} 是纯 POJO，
 * 直接用真实实例。测试重点覆盖三类边界：入参校验的临界值、校验顺序、以及"失败时不得产生副作用"
 * （不落库、不签发令牌、不校验密码）。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("认证服务")
class AuthServiceTest {

    private static final String RAW_PASSWORD = "secret123";
    private static final String PASSWORD_HASH = "$2a$10$mockedBcryptHashValue";
    private static final String TOKEN = "header.payload.signature";
    private final SecurityProperties securityProperties = new SecurityProperties();
    @Mock
    private UserRepository userRepository;
    @Mock
    private PasswordEncoder passwordEncoder;
    @Mock
    private JwtTokenService jwtTokenService;
    private AuthService service;

    /**
     * 断言抛出携带指定错误码与提示语的 {@link BusinessException}。
     */
    private static void assertBusinessException(ThrowingCallable callable, ErrorCode errorCode, String message) {
        assertThatThrownBy(callable)
                .isInstanceOf(BusinessException.class)
                .hasMessage(message)
                .satisfies(thrown -> assertThat(((BusinessException) thrown).getCode())
                        .isEqualTo(errorCode.getCode()));
    }

    // ------------------------------------------------------------------ 初始化管理员

    @BeforeEach
    void setUp() {
        service = new AuthService(userRepository, passwordEncoder, jwtTokenService, securityProperties);
    }

    // ------------------------------------------------------------------ 注册

    @Nested
    @DisplayName("初始化默认管理员")
    class BootstrapAdmin {

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"   ", "\t"})
        @DisplayName("用户名未配置时跳过初始化且无任何副作用")
        void shouldSkipWhenUsernameBlank(String username) {
            securityProperties.setBootstrapAdminUsername(username);
            securityProperties.setBootstrapAdminPassword(RAW_PASSWORD);

            service.bootstrapAdminIfConfigured();

            verifyNoInteractions(userRepository, passwordEncoder);
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"   "})
        @DisplayName("密码未配置时跳过初始化且无任何副作用")
        void shouldSkipWhenPasswordBlank(String password) {
            securityProperties.setBootstrapAdminUsername("admin");
            securityProperties.setBootstrapAdminPassword(password);

            service.bootstrapAdminIfConfigured();

            verifyNoInteractions(userRepository, passwordEncoder);
        }

        @Test
        @DisplayName("管理员账号已存在时跳过初始化，不重复落库")
        void shouldSkipWhenAdminAlreadyExists() {
            securityProperties.setBootstrapAdminUsername("admin");
            securityProperties.setBootstrapAdminPassword(RAW_PASSWORD);
            when(userRepository.existsByUsername("admin")).thenReturn(true);

            service.bootstrapAdminIfConfigured();

            verify(userRepository, never()).save(any());
            verifyNoInteractions(passwordEncoder);
        }

        @Test
        @DisplayName("管理员不存在时创建启用状态的 ADMIN 账号")
        void shouldCreateEnabledAdminWhenMissing() {
            securityProperties.setBootstrapAdminUsername("admin");
            securityProperties.setBootstrapAdminPassword(RAW_PASSWORD);
            when(userRepository.existsByUsername("admin")).thenReturn(false);
            when(passwordEncoder.encode(RAW_PASSWORD)).thenReturn(PASSWORD_HASH);

            service.bootstrapAdminIfConfigured();

            ArgumentCaptor<UserEntity> captor = ArgumentCaptor.forClass(UserEntity.class);
            verify(userRepository).save(captor.capture());
            UserEntity saved = captor.getValue();
            assertThat(saved.getUsername()).isEqualTo("admin");
            assertThat(saved.getPasswordHash()).isEqualTo(PASSWORD_HASH);
            assertThat(saved.getRole()).isEqualTo(UserRole.ADMIN);
            assertThat(saved.isEnabled()).isTrue();
        }

        @Test
        @DisplayName("管理员用户名首尾空白被 trim 后用于查重与落库")
        void shouldTrimBootstrapUsername() {
            securityProperties.setBootstrapAdminUsername("  admin  ");
            securityProperties.setBootstrapAdminPassword(RAW_PASSWORD);
            when(userRepository.existsByUsername("admin")).thenReturn(false);
            when(passwordEncoder.encode(RAW_PASSWORD)).thenReturn(PASSWORD_HASH);

            service.bootstrapAdminIfConfigured();

            verify(userRepository).existsByUsername("admin");
            ArgumentCaptor<UserEntity> captor = ArgumentCaptor.forClass(UserEntity.class);
            verify(userRepository).save(captor.capture());
            assertThat(captor.getValue().getUsername()).isEqualTo("admin");
        }

        @Test
        @DisplayName("管理员密码不做 trim，原样参与编码")
        void shouldNotTrimBootstrapPassword() {
            String padded = "  " + RAW_PASSWORD + "  ";
            securityProperties.setBootstrapAdminUsername("admin");
            securityProperties.setBootstrapAdminPassword(padded);
            when(userRepository.existsByUsername("admin")).thenReturn(false);
            when(passwordEncoder.encode(padded)).thenReturn(PASSWORD_HASH);

            service.bootstrapAdminIfConfigured();

            verify(passwordEncoder).encode(padded);
        }

        @Test
        @DisplayName("初始化管理员不签发令牌")
        void shouldNotIssueTokenOnBootstrap() {
            securityProperties.setBootstrapAdminUsername("admin");
            securityProperties.setBootstrapAdminPassword(RAW_PASSWORD);
            when(userRepository.existsByUsername("admin")).thenReturn(false);
            when(passwordEncoder.encode(RAW_PASSWORD)).thenReturn(PASSWORD_HASH);

            service.bootstrapAdminIfConfigured();

            verifyNoInteractions(jwtTokenService);
        }
    }

    // ------------------------------------------------------------------ 登录

    @Nested
    @DisplayName("注册")
    class Register {

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"   ", "ab", "  a  "})
        @DisplayName("用户名短于 3 位时拒绝注册且不访问仓库")
        void shouldRejectShortUsername(String username) {
            assertBusinessException(() -> service.register(username, RAW_PASSWORD),
                    ErrorCode.BAD_REQUEST, "用户名长度需在 3~64 位之间");

            verifyNoInteractions(userRepository);
        }

        @Test
        @DisplayName("用户名超过 64 位时拒绝注册且不访问仓库")
        void shouldRejectTooLongUsername() {
            String username = "a".repeat(65);

            assertBusinessException(() -> service.register(username, RAW_PASSWORD),
                    ErrorCode.BAD_REQUEST, "用户名长度需在 3~64 位之间");

            verifyNoInteractions(userRepository);
        }

        @Test
        @DisplayName("用户名恰好 3 位时允许注册")
        void shouldAcceptUsernameOfMinLength() {
            stubRegisterSuccess("abc", 1L);

            AuthService.AuthResponse response = service.register("abc", RAW_PASSWORD);

            assertThat(response.username()).isEqualTo("abc");
        }

        @Test
        @DisplayName("用户名恰好 64 位时允许注册")
        void shouldAcceptUsernameOfMaxLength() {
            String username = "a".repeat(64);
            stubRegisterSuccess(username, 1L);

            AuthService.AuthResponse response = service.register(username, RAW_PASSWORD);

            assertThat(response.username()).isEqualTo(username);
            verify(userRepository).existsByUsername(username);
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"12345", "abcde"})
        @DisplayName("密码短于 6 位时拒绝注册且不访问仓库")
        void shouldRejectShortPassword(String password) {
            assertBusinessException(() -> service.register("alice", password),
                    ErrorCode.BAD_REQUEST, "密码长度至少 6 位");

            verifyNoInteractions(userRepository);
        }

        @Test
        @DisplayName("密码恰好 6 位时允许注册")
        void shouldAcceptPasswordOfMinLength() {
            when(userRepository.existsByUsername("alice")).thenReturn(false);
            when(passwordEncoder.encode("123456")).thenReturn(PASSWORD_HASH);
            when(userRepository.save(any(UserEntity.class))).thenAnswer(invocation -> {
                UserEntity entity = invocation.getArgument(0);
                entity.setId(1L);
                return entity;
            });
            when(jwtTokenService.issueToken(any(AuthenticatedUser.class))).thenReturn(TOKEN);

            assertThat(service.register("alice", "123456").token()).isEqualTo(TOKEN);
        }

        @Test
        @DisplayName("用户名与密码同时非法时优先报用户名错误")
        void shouldValidateUsernameBeforePassword() {
            assertBusinessException(() -> service.register("ab", "123"),
                    ErrorCode.BAD_REQUEST, "用户名长度需在 3~64 位之间");

            verifyNoInteractions(userRepository);
        }

        @Test
        @DisplayName("用户名已存在时拒绝注册，不落库不签发令牌")
        void shouldRejectDuplicateUsername() {
            when(userRepository.existsByUsername("alice")).thenReturn(true);

            assertBusinessException(() -> service.register("alice", RAW_PASSWORD),
                    ErrorCode.BAD_REQUEST, "用户名已存在");

            verify(userRepository, never()).save(any());
            verifyNoInteractions(passwordEncoder, jwtTokenService);
        }

        @Test
        @DisplayName("注册成功后落库为启用的普通用户并签发令牌")
        void shouldRegisterEnabledUserAndIssueToken() {
            stubRegisterSuccess("alice", 7L);

            AuthService.AuthResponse response = service.register("alice", RAW_PASSWORD);

            assertThat(response.token()).isEqualTo(TOKEN);
            assertThat(response.userId()).isEqualTo(7L);
            assertThat(response.username()).isEqualTo("alice");
            assertThat(response.role()).isEqualTo(UserRole.USER);

            ArgumentCaptor<UserEntity> captor = ArgumentCaptor.forClass(UserEntity.class);
            verify(userRepository).save(captor.capture());
            UserEntity saved = captor.getValue();
            assertThat(saved.getUsername()).isEqualTo("alice");
            assertThat(saved.getPasswordHash()).isEqualTo(PASSWORD_HASH);
            assertThat(saved.getRole()).isEqualTo(UserRole.USER);
            assertThat(saved.isEnabled()).isTrue();

            verify(jwtTokenService).issueToken(new AuthenticatedUser(7L, "alice", UserRole.USER));
        }

        @Test
        @DisplayName("注册用户名首尾空白被 trim 后用于查重与落库")
        void shouldTrimUsername() {
            stubRegisterSuccess("alice", 7L);

            AuthService.AuthResponse response = service.register("  alice  ", RAW_PASSWORD);

            assertThat(response.username()).isEqualTo("alice");
            verify(userRepository).existsByUsername("alice");
        }

        @Test
        @DisplayName("注册密码不做 trim，且明文不落库")
        void shouldEncodeRawPasswordAndNeverStorePlainText() {
            String padded = "  " + RAW_PASSWORD + "  ";
            when(userRepository.existsByUsername("alice")).thenReturn(false);
            when(passwordEncoder.encode(padded)).thenReturn(PASSWORD_HASH);
            when(userRepository.save(any(UserEntity.class))).thenAnswer(invocation -> {
                UserEntity entity = invocation.getArgument(0);
                entity.setId(7L);
                return entity;
            });
            when(jwtTokenService.issueToken(any(AuthenticatedUser.class))).thenReturn(TOKEN);

            service.register("alice", padded);

            verify(passwordEncoder).encode(padded);
            ArgumentCaptor<UserEntity> captor = ArgumentCaptor.forClass(UserEntity.class);
            verify(userRepository).save(captor.capture());
            assertThat(captor.getValue().getPasswordHash())
                    .isEqualTo(PASSWORD_HASH)
                    .isNotEqualTo(padded);
        }

        @Test
        @DisplayName("注册令牌中的身份取自落库后的实体")
        void shouldBuildPrincipalFromSavedEntity() {
            stubRegisterSuccess("alice", 7L);

            service.register("alice", RAW_PASSWORD);

            ArgumentCaptor<AuthenticatedUser> captor = ArgumentCaptor.forClass(AuthenticatedUser.class);
            verify(jwtTokenService).issueToken(captor.capture());
            assertThat(captor.getValue().userId()).isEqualTo(7L);
            assertThat(captor.getValue().username()).isEqualTo("alice");
            assertThat(captor.getValue().role()).isEqualTo(UserRole.USER);
        }

        private void stubRegisterSuccess(String username, Long id) {
            when(userRepository.existsByUsername(username)).thenReturn(false);
            when(passwordEncoder.encode(RAW_PASSWORD)).thenReturn(PASSWORD_HASH);
            when(userRepository.save(any(UserEntity.class))).thenAnswer(invocation -> {
                UserEntity entity = invocation.getArgument(0);
                entity.setId(id);
                return entity;
            });
            when(jwtTokenService.issueToken(any(AuthenticatedUser.class))).thenReturn(TOKEN);
        }
    }

    // ------------------------------------------------------------------ 辅助方法

    @Nested
    @DisplayName("登录")
    class Login {

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"   "})
        @DisplayName("用户名为空时按空串查询并返回未授权")
        void shouldRejectBlankUsername(String username) {
            when(userRepository.findByUsername("")).thenReturn(Optional.empty());

            assertBusinessException(() -> service.login(username, RAW_PASSWORD),
                    ErrorCode.UNAUTHORIZED, "用户名或密码错误");

            verifyNoInteractions(passwordEncoder, jwtTokenService);
        }

        @Test
        @DisplayName("用户不存在时返回未授权且不校验密码")
        void shouldRejectUnknownUser() {
            when(userRepository.findByUsername("ghost")).thenReturn(Optional.empty());

            assertBusinessException(() -> service.login("ghost", RAW_PASSWORD),
                    ErrorCode.UNAUTHORIZED, "用户名或密码错误");

            verifyNoInteractions(passwordEncoder, jwtTokenService);
        }

        @Test
        @DisplayName("账号被禁用时返回禁止访问且不校验密码")
        void shouldRejectDisabledUser() {
            when(userRepository.findByUsername("alice")).thenReturn(Optional.of(user(false, UserRole.USER)));

            assertBusinessException(() -> service.login("alice", RAW_PASSWORD),
                    ErrorCode.FORBIDDEN, "账号已禁用");

            verifyNoInteractions(passwordEncoder, jwtTokenService);
        }

        @Test
        @DisplayName("禁用账号即使密码错误也优先返回禁止访问")
        void shouldCheckEnabledBeforePassword() {
            when(userRepository.findByUsername("alice")).thenReturn(Optional.of(user(false, UserRole.USER)));

            assertBusinessException(() -> service.login("alice", "wrong-password"),
                    ErrorCode.FORBIDDEN, "账号已禁用");

            verifyNoInteractions(passwordEncoder);
        }

        @Test
        @DisplayName("密码为 null 时返回未授权且不调用编码器")
        void shouldRejectNullPassword() {
            when(userRepository.findByUsername("alice")).thenReturn(Optional.of(user(true, UserRole.USER)));

            assertBusinessException(() -> service.login("alice", null),
                    ErrorCode.UNAUTHORIZED, "用户名或密码错误");

            verifyNoInteractions(passwordEncoder, jwtTokenService);
        }

        @Test
        @DisplayName("密码不匹配时返回未授权且不签发令牌")
        void shouldRejectWrongPassword() {
            when(userRepository.findByUsername("alice")).thenReturn(Optional.of(user(true, UserRole.USER)));
            when(passwordEncoder.matches("wrong-password", PASSWORD_HASH)).thenReturn(false);

            assertBusinessException(() -> service.login("alice", "wrong-password"),
                    ErrorCode.UNAUTHORIZED, "用户名或密码错误");

            verifyNoInteractions(jwtTokenService);
        }

        @Test
        @DisplayName("登录成功后返回令牌与用户信息")
        void shouldLoginAndIssueToken() {
            when(userRepository.findByUsername("alice")).thenReturn(Optional.of(user(true, UserRole.USER)));
            when(passwordEncoder.matches(RAW_PASSWORD, PASSWORD_HASH)).thenReturn(true);
            when(jwtTokenService.issueToken(any(AuthenticatedUser.class))).thenReturn(TOKEN);

            AuthService.AuthResponse response = service.login("alice", RAW_PASSWORD);

            assertThat(response.token()).isEqualTo(TOKEN);
            assertThat(response.userId()).isEqualTo(9L);
            assertThat(response.username()).isEqualTo("alice");
            assertThat(response.role()).isEqualTo(UserRole.USER);
            verify(jwtTokenService).issueToken(new AuthenticatedUser(9L, "alice", UserRole.USER));
        }

        @Test
        @DisplayName("管理员登录成功后角色为 ADMIN")
        void shouldLoginAdminWithAdminRole() {
            when(userRepository.findByUsername("root")).thenReturn(Optional.of(admin()));
            when(passwordEncoder.matches(RAW_PASSWORD, PASSWORD_HASH)).thenReturn(true);
            when(jwtTokenService.issueToken(any(AuthenticatedUser.class))).thenReturn(TOKEN);

            AuthService.AuthResponse response = service.login("root", RAW_PASSWORD);

            assertThat(response.role()).isEqualTo(UserRole.ADMIN);
            verify(jwtTokenService).issueToken(new AuthenticatedUser(1L, "root", UserRole.ADMIN));
        }

        @Test
        @DisplayName("登录用户名首尾空白被 trim 后查询")
        void shouldTrimUsernameOnLogin() {
            when(userRepository.findByUsername("alice")).thenReturn(Optional.of(user(true, UserRole.USER)));
            when(passwordEncoder.matches(RAW_PASSWORD, PASSWORD_HASH)).thenReturn(true);
            when(jwtTokenService.issueToken(any(AuthenticatedUser.class))).thenReturn(TOKEN);

            assertThat(service.login("  alice  ", RAW_PASSWORD).username()).isEqualTo("alice");
            verify(userRepository).findByUsername("alice");
        }

        @Test
        @DisplayName("登录密码不做 trim")
        void shouldNotTrimPasswordOnLogin() {
            String padded = "  " + RAW_PASSWORD + "  ";
            when(userRepository.findByUsername("alice")).thenReturn(Optional.of(user(true, UserRole.USER)));
            when(passwordEncoder.matches(padded, PASSWORD_HASH)).thenReturn(true);
            when(jwtTokenService.issueToken(any(AuthenticatedUser.class))).thenReturn(TOKEN);

            service.login("alice", padded);

            verify(passwordEncoder).matches(padded, PASSWORD_HASH);
        }

        @Test
        @DisplayName("登录成功也不写库")
        void shouldNeverWriteOnLogin() {
            when(userRepository.findByUsername("alice")).thenReturn(Optional.of(user(true, UserRole.USER)));
            when(passwordEncoder.matches(RAW_PASSWORD, PASSWORD_HASH)).thenReturn(true);
            when(jwtTokenService.issueToken(any(AuthenticatedUser.class))).thenReturn(TOKEN);

            service.login("alice", RAW_PASSWORD);

            verify(userRepository, never()).save(any());
            verify(userRepository, never()).existsByUsername(any());
        }

        private UserEntity user(boolean enabled, UserRole role) {
            return UserEntity.builder()
                    .id(9L)
                    .username("alice")
                    .passwordHash(PASSWORD_HASH)
                    .role(role)
                    .enabled(enabled)
                    .build();
        }

        private UserEntity admin() {
            return UserEntity.builder()
                    .id(1L)
                    .username("root")
                    .passwordHash(PASSWORD_HASH)
                    .role(UserRole.ADMIN)
                    .enabled(true)
                    .build();
        }
    }
}
