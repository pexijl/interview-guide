package com.manbo.infrastructure.config;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import java.net.URI;

/**
 * S3客户端配置（用于RustFS）
 */
@Configuration
@RequiredArgsConstructor
public class S3Config {

    private final StorageProperties storageConfig;

    @Bean
    public S3Client s3Client() {
        return S3Client.builder()
                .endpointOverride(URI.create(storageConfig.getEndpoint()))
                .region(Region.of(storageConfig.getRegion()))
                .credentialsProvider(credentials())
                .overrideConfiguration(ClientOverrideConfiguration.builder()
                        .apiCallTimeout(storageConfig.getApiCallTimeout())
                        .apiCallAttemptTimeout(storageConfig.getApiCallAttemptTimeout())
                        .build())
                // 路径风格访问：RustFS 不提供 bucket 级子域名，virtual-hosted 风格会解析失败
                .forcePathStyle(true)
                .build();
    }

    /**
     * 预签名器：为私有桶生成有时效的访问链接。
     * <p>与 S3Client 不同，presigner 的路径风格必须通过 {@link S3Configuration} 指定。
     */
    @Bean
    public S3Presigner s3Presigner() {
        return S3Presigner.builder()
                .endpointOverride(URI.create(storageConfig.getEndpoint()))
                .region(Region.of(storageConfig.getRegion()))
                .credentialsProvider(credentials())
                .serviceConfiguration(S3Configuration.builder()
                        .pathStyleAccessEnabled(true)
                        .build())
                .build();
    }

    private AwsCredentialsProvider credentials() {
        return StaticCredentialsProvider.create(
                AwsBasicCredentials.create(storageConfig.getAccessKey(), storageConfig.getSecretKey()));
    }
}
