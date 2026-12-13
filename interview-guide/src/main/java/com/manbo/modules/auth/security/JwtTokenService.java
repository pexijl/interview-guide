package com.manbo.modules.auth.security;

import com.manbo.modules.auth.model.UserRole;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

@Service
public class JwtTokenService {

    private static final String HMAC_ALG = "HmacSHA256";
    private static final String HEADER_B64 = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));

    private final byte[] secretBytes;
    private final long expirationSeconds;
    private final JsonMapper jsonMapper;

    public JwtTokenService(SecurityProperties properties, JsonMapper jsonMapper) {
        String secret = properties.getJwtSecret();
        if (!StringUtils.hasText(secret) || secret.trim().length() < 32) {
            throw new IllegalStateException("app.security.jwt-secret 未配置或长度不足 32 字符");
        }
        this.secretBytes = secret.trim().getBytes(StandardCharsets.UTF_8);
        this.expirationSeconds = Math.max(300, properties.getJwtExpirationSeconds());
        this.jsonMapper = jsonMapper;
    }

    public String issueToken(AuthenticatedUser user) {
        long now = Instant.now().getEpochSecond();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("sub", String.valueOf(user.userId()));
        payload.put("username", user.username());
        payload.put("role", user.role().name());
        payload.put("iat", now);
        payload.put("exp", now + expirationSeconds);

        String payloadB64 = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(jsonMapper.writeValueAsBytes(payload));
        String signingInput = HEADER_B64 + "." + payloadB64;
        String sigB64 = sign(signingInput);
        return signingInput + "." + sigB64;
    }

    public Optional<AuthenticatedUser> parseToken(String token) {
        if (!StringUtils.hasText(token)) {
            return Optional.empty();
        }
        String[] parts = token.split("\\.");
        if (parts.length != 3) {
            return Optional.empty();
        }
        try {
            if (!HEADER_B64.equals(parts[0])) {
                return Optional.empty();
            }
            String signingInput = parts[0] + "." + parts[1];
            byte[] expectedSig = Base64.getUrlDecoder().decode(sign(signingInput));
            byte[] actualSig = Base64.getUrlDecoder().decode(parts[2]);
            if (!MessageDigest.isEqual(expectedSig, actualSig)) {
                return Optional.empty();
            }

            byte[] payloadBytes = Base64.getUrlDecoder().decode(parts[1]);
            JsonNode claims = jsonMapper.readTree(payloadBytes);
            long exp = claims.path("exp").asLong(0);
            if (exp <= Instant.now().getEpochSecond()) {
                return Optional.empty();
            }

            long userId = Long.parseLong(claims.path("sub").asString("0"));
            if (userId <= 0) {
                return Optional.empty();
            }
            String username = claims.path("username").asString("");
            UserRole role = UserRole.valueOf(claims.path("role").asString("USER"));
            return Optional.of(new AuthenticatedUser(userId, username, role));
        } catch (Exception ignored) {
            return Optional.empty();
        }
    }

    private String sign(String data) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALG);
            mac.init(new SecretKeySpec(secretBytes, HMAC_ALG));
            byte[] sig = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(sig);
        } catch (Exception e) {
            throw new IllegalStateException("JWT HMAC 签名失败", e);
        }
    }
}
