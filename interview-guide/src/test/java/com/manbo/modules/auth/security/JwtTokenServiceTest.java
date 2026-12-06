package com.manbo.modules.auth.security;

import com.manbo.modules.auth.model.UserRole;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link JwtTokenService} 单元测试。
 *
 * <p>该服务不依赖 Spring 容器，直接 new 即可。测试中通过 {@link #craftToken} 手工构造
 * 签名合法的 token，以便覆盖"签名正确但业务字段非法/已过期"这类无法用公开 API 触发的分支。
 */
@DisplayName("JWT 令牌服务")
class JwtTokenServiceTest {

    /**
     * 恰好 32 字符的合法密钥。
     */
    private static final String SECRET = "0123456789abcdef0123456789abcdef";
    /**
     * 另一个合法密钥，用于跨密钥伪造场景。
     */
    private static final String OTHER_SECRET = "fedcba9876543210fedcba9876543210";

    private static final String HEADER_B64 = base64Url("{\"alg\":\"HS256\",\"typ\":\"JWT\"}");
    /**
     * 最短生效过期时间（秒），见构造器中的 Math.max(300, ...)。
     */
    private static final long MIN_EXPIRATION_SECONDS = 300L;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    // ------------------------------------------------------------------ 构造器

    private static JwtTokenService service(String secret, long expirationSeconds) {
        SecurityProperties properties = new SecurityProperties();
        properties.setJwtSecret(secret);
        properties.setJwtExpirationSeconds(expirationSeconds);
        return new JwtTokenService(properties, JSON);
    }

    // ------------------------------------------------------------------ 签发

    private static String payload(long userId, String username, String role, long exp) {
        return payload(String.valueOf(userId), username, role, exp);
    }

    // ------------------------------------------------------------------ 解析：正常路径

    private static String payload(String sub, String username, String role, long exp) {
        return "{\"sub\":\"%s\",\"username\":\"%s\",\"role\":\"%s\",\"iat\":%d,\"exp\":%d}"
                .formatted(sub, username, role, exp - 3600, exp);
    }

    // ------------------------------------------------------------------ 解析：格式问题

    /**
     * 按服务相同算法手工签发令牌：header 固定，payload 任意，签名合法。
     */
    private static String craftToken(String secret, String payloadJson) {
        String signingInput = HEADER_B64 + "." + base64Url(payloadJson);
        return signingInput + "." + hmacBase64Url(secret, signingInput);
    }

    // ------------------------------------------------------------------ 解析：签名问题

    private static String hmacBase64Url(String secret, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.trim().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("测试签名失败", e);
        }
    }

    // ------------------------------------------------------------------ 解析：业务字段问题

    private static String base64Url(String raw) {
        return base64Url(raw.getBytes(StandardCharsets.UTF_8));
    }

    // ------------------------------------------------------------------ 辅助方法

    private static String base64Url(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static JsonNode payloadOf(String token) {
        return JSON.readTree(Base64.getUrlDecoder().decode(token.split("\\.")[1]));
    }

    /**
     * 翻转签名首字节，保证仍是合法 Base64URL 但内容必然不同。
     */
    private static String corruptSignature(String signature) {
        byte[] bytes = Base64.getUrlDecoder().decode(signature);
        bytes[0] ^= 0x01;
        return base64Url(bytes);
    }

    @Nested
    @DisplayName("密钥校验")
    class SecretValidation {

        @ParameterizedTest
        @NullSource
        @ValueSource(strings = {"", "   ", "\t\n"})
        @DisplayName("密钥未配置或为空白时构造失败")
        void shouldRejectMissingSecret(String secret) {
            assertThatThrownBy(() -> service(secret, 3600L))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("app.security.jwt-secret");
        }

        @ParameterizedTest
        @ValueSource(ints = {1, 16, 31})
        @DisplayName("密钥短于 32 字符时构造失败")
        void shouldRejectShortSecret(int length) {
            String secret = "x".repeat(length);

            assertThatThrownBy(() -> service(secret, 3600L))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("长度不足 32 字符");
        }

        @Test
        @DisplayName("密钥恰好 32 字符时构造成功并可正常签发")
        void shouldAcceptSecretOfExactly32Chars() {
            assertThat(SECRET).hasSize(32);

            JwtTokenService service = service(SECRET, 3600L);
            String token = service.issueToken(new AuthenticatedUser(1L, "alice", UserRole.USER));

            assertThat(service.parseToken(token)).isPresent();
        }

        @Test
        @DisplayName("长度按 trim 之后计算：首尾空白不影响校验")
        void shouldValidateLengthAfterTrim() {
            JwtTokenService service = service("  " + SECRET + "  ", 3600L);
            String token = service.issueToken(new AuthenticatedUser(1L, "alice", UserRole.USER));

            // 首尾空白被 trim，签名密钥与 SECRET 完全一致，因此可用 SECRET 签发的服务互认
            assertThat(service.parseToken(token)).isPresent();
            assertThat(service(SECRET, 3600L).parseToken(token)).isPresent();
        }

        @Test
        @DisplayName("trim 后不足 32 字符即使原始长度够也构造失败")
        void shouldRejectSecretShortAfterTrim() {
            String padded = "  " + "y".repeat(31) + "  ";

            assertThat(padded.length()).isGreaterThanOrEqualTo(32);
            assertThatThrownBy(() -> service(padded, 3600L))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("长度不足 32 字符");
        }
    }

    @Nested
    @DisplayName("签发令牌")
    class IssueToken {

        @Test
        @DisplayName("令牌为三段式且 header 固定为 HS256")
        void shouldProduceThreePartTokenWithFixedHeader() {
            String token = service(SECRET, 3600L)
                    .issueToken(new AuthenticatedUser(1L, "alice", UserRole.USER));

            String[] parts = token.split("\\.");
            assertThat(parts).hasSize(3);
            assertThat(parts[0]).isEqualTo(HEADER_B64);
            assertThat(new String(Base64.getUrlDecoder().decode(parts[0]), StandardCharsets.UTF_8))
                    .isEqualTo("{\"alg\":\"HS256\",\"typ\":\"JWT\"}");
        }

        @Test
        @DisplayName("payload 写入 sub / username / role / iat / exp")
        void shouldWriteExpectedClaims() {
            long before = Instant.now().getEpochSecond();

            JsonNode claims = payloadOf(service(SECRET, 3600L)
                    .issueToken(new AuthenticatedUser(42L, "bob", UserRole.ADMIN)));

            long after = Instant.now().getEpochSecond();
            assertThat(claims.path("sub").asString()).isEqualTo("42");
            assertThat(claims.path("username").asString()).isEqualTo("bob");
            assertThat(claims.path("role").asString()).isEqualTo("ADMIN");
            assertThat(claims.path("iat").asLong()).isBetween(before, after);
            assertThat(claims.path("exp").asLong() - claims.path("iat").asLong()).isEqualTo(3600L);
        }

        @Test
        @DisplayName("配置的过期时间生效")
        void shouldHonorConfiguredExpiration() {
            JsonNode claims = payloadOf(service(SECRET, 86400L)
                    .issueToken(new AuthenticatedUser(1L, "alice", UserRole.USER)));

            assertThat(claims.path("exp").asLong() - claims.path("iat").asLong()).isEqualTo(86400L);
        }

        @ParameterizedTest
        @ValueSource(longs = {0L, 60L, 299L, -1L, Long.MIN_VALUE})
        @DisplayName("过期时间低于 300 秒时按 300 秒兜底")
        void shouldClampExpirationToMinimum(long configured) {
            JsonNode claims = payloadOf(service(SECRET, configured)
                    .issueToken(new AuthenticatedUser(1L, "alice", UserRole.USER)));

            assertThat(claims.path("exp").asLong() - claims.path("iat").asLong())
                    .isEqualTo(MIN_EXPIRATION_SECONDS);
        }

        @Test
        @DisplayName("令牌为 URL 安全编码，不含 + / = 字符")
        void shouldEncodeUrlSafeWithoutPadding() {
            String token = service(SECRET, 3600L)
                    .issueToken(new AuthenticatedUser(7L, "张三", UserRole.USER));

            assertThat(token).doesNotContain("+", "/", "=");
        }

        @Test
        @DisplayName("签名覆盖整个 payload：仅改动 exp 也会导致校验失败")
        void shouldSignWholePayload() {
            JwtTokenService service = service(SECRET, 3600L);
            String[] parts = service.issueToken(new AuthenticatedUser(1L, "alice", UserRole.USER))
                    .split("\\.");

            String extended = HEADER_B64 + "." + base64Url(payload(1L, "alice", "USER",
                    Instant.now().getEpochSecond() + 86400)) + "." + parts[2];

            assertThat(service.parseToken(extended)).isEmpty();
        }
    }

    @Nested
    @DisplayName("解析合法令牌")
    class ParseValidToken {

        @Test
        @DisplayName("签发后解析可还原普通用户身份")
        void shouldRoundTripUserToken() {
            JwtTokenService service = service(SECRET, 3600L);
            AuthenticatedUser user = new AuthenticatedUser(101L, "alice", UserRole.USER);

            assertThat(service.parseToken(service.issueToken(user))).contains(user);
        }

        @Test
        @DisplayName("签发后解析可还原管理员身份")
        void shouldRoundTripAdminToken() {
            JwtTokenService service = service(SECRET, 3600L);
            AuthenticatedUser admin = new AuthenticatedUser(1L, "root", UserRole.ADMIN);

            assertThat(service.parseToken(service.issueToken(admin))).contains(admin);
        }

        @Test
        @DisplayName("用户名为中文时解析保持原值")
        void shouldKeepUnicodeUsername() {
            JwtTokenService service = service(SECRET, 3600L);
            AuthenticatedUser user = new AuthenticatedUser(9L, "张三", UserRole.USER);

            assertThat(service.parseToken(service.issueToken(user))).contains(user);
        }

        @Test
        @DisplayName("exp 仍在未来时解析成功")
        void shouldAcceptTokenNotYetExpired() {
            long exp = Instant.now().getEpochSecond() + 60;
            String token = craftToken(SECRET, payload(1L, "alice", "USER", exp));

            assertThat(service(SECRET, 3600L).parseToken(token))
                    .contains(new AuthenticatedUser(1L, "alice", UserRole.USER));
        }
    }

    @Nested
    @DisplayName("拒绝格式非法的令牌")
    class RejectMalformedToken {

        @ParameterizedTest
        @NullSource
        @ValueSource(strings = {"", "   ", "not-a-token", "a.b", "a.b.c.d", "a.b.", ".b.c"})
        @DisplayName("空白、段数不为 3 的令牌解析为空")
        void shouldRejectBlankOrWrongSegmentCount(String token) {
            assertThat(service(SECRET, 3600L).parseToken(token)).isEmpty();
        }

        @Test
        @DisplayName("header 不是固定 HS256 时解析为空")
        void shouldRejectForeignHeader() {
            String payload = payload(1L, "alice", "USER", Instant.now().getEpochSecond() + 600);
            String header = base64Url("{\"alg\":\"none\",\"typ\":\"JWT\"}");
            String signingInput = header + "." + base64Url(payload);
            String token = signingInput + "." + hmacBase64Url(SECRET, signingInput);

            assertThat(service(SECRET, 3600L).parseToken(token)).isEmpty();
        }

        @Test
        @DisplayName("payload 不是合法 Base64URL 时解析为空")
        void shouldRejectPayloadNotBase64Url() {
            String signingInput = HEADER_B64 + ".!!!not-base64!!!";
            String token = signingInput + "." + hmacBase64Url(SECRET, signingInput);

            assertThat(service(SECRET, 3600L).parseToken(token)).isEmpty();
        }

        @Test
        @DisplayName("签名段不是合法 Base64URL 时解析为空")
        void shouldRejectSignatureNotBase64Url() {
            String token = HEADER_B64 + "." + base64Url(payload(1L, "alice", "USER",
                    Instant.now().getEpochSecond() + 600)) + ".!!!not-base64!!!";

            assertThat(service(SECRET, 3600L).parseToken(token)).isEmpty();
        }

        @Test
        @DisplayName("payload 签名合法但不是 JSON 时解析为空")
        void shouldRejectNonJsonPayload() {
            String token = craftToken(SECRET, "this-is-not-json");

            assertThat(service(SECRET, 3600L).parseToken(token)).isEmpty();
        }
    }

    @Nested
    @DisplayName("拒绝签名无效的令牌")
    class RejectInvalidSignature {

        @Test
        @DisplayName("篡改 payload（提权为 ADMIN）但沿用原签名时解析为空")
        void shouldRejectTamperedPayload() {
            JwtTokenService service = service(SECRET, 3600L);
            String original = service.issueToken(new AuthenticatedUser(1L, "alice", UserRole.USER));
            String[] parts = original.split("\\.");

            String escalated = HEADER_B64 + "." + base64Url(payload(1L, "alice", "ADMIN",
                    Instant.now().getEpochSecond() + 3600)) + "." + parts[2];

            assertThat(service.parseToken(escalated)).isEmpty();
        }

        @Test
        @DisplayName("篡改签名段时解析为空")
        void shouldRejectTamperedSignature() {
            JwtTokenService service = service(SECRET, 3600L);
            String[] parts = service.issueToken(new AuthenticatedUser(1L, "alice", UserRole.USER))
                    .split("\\.");

            String tampered = parts[0] + "." + parts[1] + "." + corruptSignature(parts[2]);

            assertThat(service.parseToken(tampered)).isEmpty();
        }

        @Test
        @DisplayName("签名被截断时解析为空")
        void shouldRejectTruncatedSignature() {
            JwtTokenService service = service(SECRET, 3600L);
            String[] parts = service.issueToken(new AuthenticatedUser(1L, "alice", UserRole.USER))
                    .split("\\.");

            String truncated = parts[0] + "." + parts[1] + "." + parts[2].substring(0, 8);

            assertThat(service.parseToken(truncated)).isEmpty();
        }

        @Test
        @DisplayName("签名段长度非法时解析为空")
        void shouldRejectSignatureWithInvalidLength() {
            JwtTokenService service = service(SECRET, 3600L);
            String[] parts = service.issueToken(new AuthenticatedUser(1L, "alice", UserRole.USER))
                    .split("\\.");

            // 单字符 Base64URL 无法解码，命中 catch 分支
            String token = parts[0] + "." + parts[1] + ".x";

            assertThat(service.parseToken(token)).isEmpty();
        }

        @Test
        @DisplayName("使用其他密钥签发的令牌解析为空")
        void shouldRejectTokenSignedWithAnotherSecret() {
            String token = craftToken(OTHER_SECRET,
                    payload(1L, "alice", "USER", Instant.now().getEpochSecond() + 600));

            assertThat(service(SECRET, 3600L).parseToken(token)).isEmpty();
        }

        @Test
        @DisplayName("不同密钥的两个服务实例互不认可对方令牌")
        void shouldNotAcceptTokenAcrossDifferentSecrets() {
            JwtTokenService first = service(SECRET, 3600L);
            JwtTokenService second = service(OTHER_SECRET, 3600L);
            AuthenticatedUser user = new AuthenticatedUser(1L, "alice", UserRole.USER);

            assertThat(second.parseToken(first.issueToken(user))).isEmpty();
            assertThat(first.parseToken(second.issueToken(user))).isEmpty();
        }
    }

    @Nested
    @DisplayName("拒绝声明非法的令牌")
    class RejectInvalidClaims {

        @Test
        @DisplayName("已过期的令牌解析为空")
        void shouldRejectExpiredToken() {
            long exp = Instant.now().getEpochSecond() - 1;
            String token = craftToken(SECRET, payload(1L, "alice", "USER", exp));

            assertThat(service(SECRET, 3600L).parseToken(token)).isEmpty();
        }

        @Test
        @DisplayName("exp 恰好等于当前秒时解析为空（边界为 exp <= now）")
        void shouldRejectTokenExpiringAtCurrentSecond() {
            long exp = Instant.now().getEpochSecond();
            String token = craftToken(SECRET, payload(1L, "alice", "USER", exp));

            assertThat(service(SECRET, 3600L).parseToken(token)).isEmpty();
        }

        @Test
        @DisplayName("缺失 exp 时按 0 处理，解析为空")
        void shouldRejectTokenWithoutExp() {
            String token = craftToken(SECRET,
                    "{\"sub\":\"1\",\"username\":\"alice\",\"role\":\"USER\"}");

            assertThat(service(SECRET, 3600L).parseToken(token)).isEmpty();
        }

        @ParameterizedTest
        @ValueSource(strings = {"0", "-1", "-999"})
        @DisplayName("sub 非正数时解析为空")
        void shouldRejectNonPositiveSubject(String sub) {
            String token = craftToken(SECRET, payload(sub, "alice", "USER",
                    Instant.now().getEpochSecond() + 600));

            assertThat(service(SECRET, 3600L).parseToken(token)).isEmpty();
        }

        @ParameterizedTest
        @ValueSource(strings = {"abc", "", "1.5", "9999999999999999999999"})
        @DisplayName("sub 不是合法长整型时解析为空")
        void shouldRejectNonNumericSubject(String sub) {
            String token = craftToken(SECRET, payload(sub, "alice", "USER",
                    Instant.now().getEpochSecond() + 600));

            assertThat(service(SECRET, 3600L).parseToken(token)).isEmpty();
        }

        @Test
        @DisplayName("缺失 sub 时解析为空")
        void shouldRejectTokenWithoutSubject() {
            String token = craftToken(SECRET,
                    "{\"username\":\"alice\",\"role\":\"USER\",\"exp\":%d}"
                            .formatted(Instant.now().getEpochSecond() + 600));

            assertThat(service(SECRET, 3600L).parseToken(token)).isEmpty();
        }

        @ParameterizedTest
        @ValueSource(strings = {"ROOT", "admin", "user", "", "SUPER_ADMIN"})
        @DisplayName("role 不是合法枚举值时解析为空")
        void shouldRejectUnknownRole(String role) {
            String token = craftToken(SECRET, payload(1L, "alice", role,
                    Instant.now().getEpochSecond() + 600));

            assertThat(service(SECRET, 3600L).parseToken(token)).isEmpty();
        }

        @Test
        @DisplayName("缺失 role 时回退为 USER")
        void shouldFallbackToUserRoleWhenMissing() {
            String token = craftToken(SECRET,
                    "{\"sub\":\"1\",\"username\":\"alice\",\"exp\":%d}"
                            .formatted(Instant.now().getEpochSecond() + 600));

            assertThat(service(SECRET, 3600L).parseToken(token))
                    .contains(new AuthenticatedUser(1L, "alice", UserRole.USER));
        }

        @Test
        @DisplayName("缺失 username 时回退为空字符串")
        void shouldFallbackToEmptyUsernameWhenMissing() {
            String token = craftToken(SECRET,
                    "{\"sub\":\"1\",\"role\":\"USER\",\"exp\":%d}"
                            .formatted(Instant.now().getEpochSecond() + 600));

            assertThat(service(SECRET, 3600L).parseToken(token))
                    .contains(new AuthenticatedUser(1L, "", UserRole.USER));
        }
    }
}
