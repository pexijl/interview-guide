package com.manbo.infrastructure.config;

import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 加密配置属性，绑定 {@code application.yaml} 中的 {@code app.crypto.*} 前缀。
 */
@Getter
@Setter
@Validated
@ToString(exclude = "aesKey")
@ConfigurationProperties(prefix = "app.crypto")
public class CryptoProperties {

    /**
     * Base64 编码的 256 位（32 字节）AES 密钥
     */
    @NotBlank(message = "app.crypto.aes-key 不能为空")
    private String aesKey;
}
