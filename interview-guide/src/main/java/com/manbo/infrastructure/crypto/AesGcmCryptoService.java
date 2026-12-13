package com.manbo.infrastructure.crypto;

import com.manbo.common.exception.CryptoException;
import com.manbo.infrastructure.config.CryptoProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

/**
 * AES-GCM 加解密服务
 *
 * <p>基于 {@link CryptoProperties} 中配置的 Base64 编码 256 位 AES 密钥，
 * 提供对称加密与解密能力。每次加密生成随机 12 字节 IV，
 * 输出格式为 Base64(IV || Ciphertext || AuthTag)。</p>
 */
@Service
@EnableConfigurationProperties(CryptoProperties.class)
public class AesGcmCryptoService {

    private static final String ALGORITHM = "AES/GCM/NoPadding";
    private static final int KEY_LENGTH_BYTES = 32;   // 256 bits
    private static final int IV_LENGTH_BYTES = 12;    // GCM 推荐 96 bits (12 字节)
    private static final int TAG_LENGTH_BITS = 128;   // 认证标签 128 bits (16 字节)

    private final SecretKey secretKey;
    private final SecureRandom secureRandom = new SecureRandom();

    public AesGcmCryptoService(CryptoProperties properties) {
        String rawKey = properties.getAesKey();
        if (!StringUtils.hasText(rawKey)) {
            throw new IllegalStateException("app.crypto.aes-key 未配置或为空白");
        }
        String base64Key = rawKey.strip();

        byte[] keyBytes;
        try {
            keyBytes = Base64.getDecoder().decode(base64Key);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("app.crypto.aes-key 不是合法的 Base64 字符串", e);
        }

        if (keyBytes.length != KEY_LENGTH_BYTES) {
            throw new IllegalStateException("AES-256 密钥解码后必须为 " + KEY_LENGTH_BYTES + " 字节，当前长度: " + keyBytes.length);
        }

        try {
            this.secretKey = new SecretKeySpec(keyBytes, "AES");
        } finally {
            Arrays.fill(keyBytes, (byte) 0);
        }
    }

    /**
     * 加密：返回 Base64(12字节IV + 密文 + 16字节AuthTag)
     */
    public String encrypt(String plaintext) {
        if (plaintext == null) {
            return null;
        }
        try {
            byte[] iv = new byte[IV_LENGTH_BYTES];
            secureRandom.nextBytes(iv);

            // Cipher 非线程安全，必须在方法内局部创建
            Cipher cipher = Cipher.getInstance(ALGORITHM);
            GCMParameterSpec parameterSpec = new GCMParameterSpec(TAG_LENGTH_BITS, iv);
            cipher.init(Cipher.ENCRYPT_MODE, secretKey, parameterSpec);

            // Java 的 AES/GCM/NoPadding 会自动把 16 字节 AuthTag 追加到密文末尾
            byte[] ciphertextWithTag = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));

            ByteBuffer buffer = ByteBuffer.allocate(IV_LENGTH_BYTES + ciphertextWithTag.length);
            buffer.put(iv);
            buffer.put(ciphertextWithTag);

            return Base64.getEncoder().encodeToString(buffer.array());
        } catch (GeneralSecurityException e) {
            throw new CryptoException("AES-GCM 加密失败", e);
        }
    }

    /**
     * 解密：解析 Base64(12字节IV + 密文 + 16字节AuthTag)
     */
    public String decrypt(String encryptedBase64) {
        if (encryptedBase64 == null) {
            return null;
        }
        try {
            byte[] decoded = Base64.getDecoder().decode(encryptedBase64);
            // 最小合法长度 = 12 字节 IV + 16 字节 AuthTag（空字符串明文的情况）
            int minLength = IV_LENGTH_BYTES + (TAG_LENGTH_BITS / 8);
            if (decoded.length < minLength) {
                throw new CryptoException("密文格式非法：长度不足");
            }

            Cipher cipher = Cipher.getInstance(ALGORITHM);
            // 直接从 decoded[0..12) 读取 IV，避免多余数组拷贝
            GCMParameterSpec parameterSpec = new GCMParameterSpec(TAG_LENGTH_BITS, decoded, 0, IV_LENGTH_BYTES);
            cipher.init(Cipher.DECRYPT_MODE, secretKey, parameterSpec);

            // 从第 12 字节开始解密剩余部分（密文 + AuthTag）
            byte[] plaintextBytes = cipher.doFinal(decoded, IV_LENGTH_BYTES, decoded.length - IV_LENGTH_BYTES);
            return new String(plaintextBytes, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            // 密文被篡改或密钥不匹配时，底层会抛出 AEADBadTagException（属于 GeneralSecurityException）
            throw new CryptoException("AES-GCM 解密失败", e);
        }
    }
}