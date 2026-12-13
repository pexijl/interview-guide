package com.manbo.infrastructure.config;

import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

/**
 * RustFS（S3 兼容）对象存储配置，绑定 {@code app.storage.*}。
 */
@Getter
@Setter
@ToString(exclude = {"accessKey", "secretKey"})
@Component
@Validated
@ConfigurationProperties(prefix = "app.storage")
public class StorageProperties {

    /**
     * 服务端点，如 http://localhost:9000。
     */
    @NotBlank(message = "app.storage.endpoint 不能为空")
    private String endpoint;

    /**
     * 访问密钥 ID。
     */
    @NotBlank(message = "app.storage.access-key 不能为空")
    private String accessKey;

    /**
     * 访问密钥 Secret，禁止输出到日志。
     */
    @NotBlank(message = "app.storage.secret-key 不能为空")
    private String secretKey;

    /**
     * 存储桶名称。
     */
    @NotBlank(message = "app.storage.bucket 不能为空")
    private String bucket;

    /**
     * 区域标识；RustFS 不校验此值，占位即可。
     */
    private String region = "us-east-1";

    /**
     * 单次 API 调用总超时。
     */
    private Duration apiCallTimeout = Duration.ofSeconds(60);

    /**
     * 单次 API 调用重试的超时。
     */
    private Duration apiCallAttemptTimeout = Duration.ofSeconds(20);

    /**
     * 启动时自动创建存储桶；生产环境建议关闭，交由运维预建。
     */
    private boolean autoCreateBucket = true;
}
