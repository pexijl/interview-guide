package com.manbo.modules.aiprovider.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.Generated;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * AI 供应商配置实体，映射 {@code ai_provider_configs}。
 */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@ToString(exclude = "apiKeyEncrypted")
@Entity
@Table(name = "ai_provider_configs")
public class AiProviderConfig {

    /**
     * 主键 ID。
     */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * 配置作用域，默认为系统级。
     */
    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(name = "scope", nullable = false, length = 16)
    private AiScope scope = AiScope.SYSTEM;

    /**
     * 配置所属用户 ID；系统级配置时可为空。
     */
    @Column(name = "owner_user_id")
    private Long ownerUserId;

    /**
     * PostgreSQL 存储生成列：COALESCE(owner_user_id, 0)。
     * 严禁参与 INSERT/UPDATE，插入和更新后由 Hibernate 自动回读。
     */
    @Generated
    @Setter(AccessLevel.NONE)
    @Column(name = "owner_key", insertable = false, updatable = false)
    private Long ownerKey;

    /**
     * 供应商编码，用于唯一标识供应商类型或实现。
     */
    @Column(name = "provider_code", nullable = false, length = 64)
    private String providerCode;

    /**
     * 供应商展示名称。
     */
    @Column(name = "display_name", nullable = false, length = 100)
    private String displayName;

    /**
     * 供应厂商类型。
     */
    @Enumerated(EnumType.STRING)
    @Column(name = "vendor_type", nullable = false, length = 32)
    private AiVendorType vendorType;

    /**
     * 供应商基础访问地址。
     */
    @Column(name = "base_url", nullable = false, length = 512)
    private String baseUrl;

    /**
     * 加密后的 API Key。
     */
    @Column(name = "api_key_encrypted", columnDefinition = "text")
    private String apiKeyEncrypted;

    /**
     * API Key 脱敏展示值。
     */
    @Column(name = "api_key_mask", length = 32)
    private String apiKeyMask;

    /**
     * 默认端点协议（使用 String 便于扩展新协议插件，标准值见 {@link AiProtocol}）。
     */
    @Column(name = "default_protocol", nullable = false, length = 64)
    private String defaultProtocol;

    /**
     * 支持的协议列表。
     */
    @Builder.Default
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "supported_protocols", nullable = false)
    private List<String> supportedProtocols = new ArrayList<>();

    /**
     * 各协议对应的端点覆盖配置与专属请求头配置。
     */
    @Builder.Default
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "protocol_configs", nullable = false)
    private Map<String, ProtocolEndpointConfig> protocolConfigs = new LinkedHashMap<>();

    /**
     * 额外请求头配置。
     */
    @Builder.Default
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "extra_headers", nullable = false)
    private Map<String, String> extraHeaders = new LinkedHashMap<>();

    /**
     * 额外扩展配置。
     */
    @Builder.Default
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "extra_config", nullable = false)
    private Map<String, Object> extraConfig = new LinkedHashMap<>();

    /**
     * 请求超时时间，单位毫秒。
     */
    @Builder.Default
    @Column(name = "timeout_ms", nullable = false)
    private Integer timeoutMs = 30000;

    /**
     * 最大重试次数。
     */
    @Builder.Default
    @Column(name = "max_retries", nullable = false)
    private Short maxRetries = 2;

    /**
     * 是否启用该供应商配置。
     */
    @Builder.Default
    @Column(name = "enabled", nullable = false)
    private boolean enabled = true;

    /**
     * 是否为默认供应商配置。
     */
    @Builder.Default
    @Column(name = "is_default", nullable = false)
    private boolean defaultProvider = false;

    /**
     * 优先级，数值越小通常优先级越高。
     */
    @Builder.Default
    @Column(name = "priority", nullable = false)
    private Integer priority = 100;

    /**
     * 最近一次测试时间。
     */
    @Column(name = "last_tested_at")
    private OffsetDateTime lastTestedAt;

    /**
     * 最近一次测试状态。
     */
    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(name = "last_test_status", nullable = false, length = 16)
    private ProviderTestStatus lastTestStatus = ProviderTestStatus.UNTESTED;

    /**
     * 乐观锁版本号。
     */
    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    /**
     * 创建时间。
     */
    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    /**
     * 更新时间。
     */
    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    /**
     * 持久化前回调：初始化默认值、时间字段及空集合字段。
     */
    @PrePersist
    void prePersist() {
        OffsetDateTime now = OffsetDateTime.now();
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
        if (scope == null) {
            scope = AiScope.SYSTEM;
        }
        if (supportedProtocols == null) {
            supportedProtocols = new ArrayList<>();
        }
        if (protocolConfigs == null) {
            protocolConfigs = new LinkedHashMap<>();
        }
        if (extraHeaders == null) {
            extraHeaders = new LinkedHashMap<>();
        }
        if (extraConfig == null) {
            extraConfig = new LinkedHashMap<>();
        }
        if (timeoutMs == null) {
            timeoutMs = 30000;
        }
        if (maxRetries == null) {
            maxRetries = 2;
        }
        if (priority == null) {
            priority = 100;
        }
        if (lastTestStatus == null) {
            lastTestStatus = ProviderTestStatus.UNTESTED;
        }
    }

    /**
     * 更新前回调：刷新更新时间。
     */
    @PreUpdate
    void preUpdate() {
        updatedAt = OffsetDateTime.now();
    }

    /**
     * 协议级端点覆盖与专属请求头配置，对应 {@code protocol_configs} JSONB 中的值对象。
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ProtocolEndpointConfig {

        /**
         * 协议端点路径。
         */
        @JsonProperty("endpoint_path")
        private String endpointPath;

        /**
         * 协议专属请求头。
         */
        @Builder.Default
        private Map<String, String> headers = new LinkedHashMap<>();
    }
}
