package com.manbo.modules.aiprovider.model;

import com.manbo.infrastructure.ai.model.AiModelType;
import com.manbo.infrastructure.ai.model.AiScope;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.Generated;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * AI 模型目录实体，映射 {@code ai_models}。
 */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@ToString
@Entity
@Table(name = "ai_models")
public class AiModel {

    /**
     * 主键 ID。
     */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * 所属 AI 供应商配置 ID。
     */
    @Column(name = "provider_id", nullable = false)
    private Long providerId;

    /**
     * 模型作用域，默认为系统级。
     */
    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(name = "scope", nullable = false, length = 16)
    private AiScope scope = AiScope.SYSTEM;

    /**
     * 模型所属用户 ID；系统级模型时可为空。
     */
    @Column(name = "owner_user_id")
    private Long ownerUserId;

    /**
     * PostgreSQL 存储生成列：COALESCE(owner_user_id, 0)。
     */
    @Generated
    @Setter(AccessLevel.NONE)
    @Column(name = "owner_key", insertable = false, updatable = false)
    private Long ownerKey;

    /**
     * 模型名称，通常为供应商侧的实际模型标识。
     */
    @Column(name = "model_name", nullable = false, length = 128)
    private String modelName;

    /**
     * 模型展示名称。
     */
    @Column(name = "display_name", nullable = false, length = 128)
    private String displayName;

    /**
     * 模型类型。
     */
    @Enumerated(EnumType.STRING)
    @Column(name = "model_type", nullable = false, length = 32)
    private AiModelType modelType;

    /**
     * 具体端点协议覆盖；为 null 时运行时回退到所属供应商的 default_protocol。
     */
    @Column(name = "api_protocol", length = 64)
    private String apiProtocol;

    /**
     * 上下文窗口大小。
     */
    @Column(name = "context_window")
    private Integer contextWindow;

    /**
     * 最大输出 Token 数。
     */
    @Column(name = "max_output_tokens")
    private Integer maxOutputTokens;

    /**
     * 模型能力配置。
     */
    @Builder.Default
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "capabilities", nullable = false)
    private Map<String, Object> capabilities = new LinkedHashMap<>();

    /**
     * 模型默认请求参数。
     */
    @Builder.Default
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "default_params", nullable = false)
    private Map<String, Object> defaultParams = new LinkedHashMap<>();

    /**
     * 是否启用该模型。
     */
    @Builder.Default
    @Column(name = "enabled", nullable = false)
    private boolean enabled = true;

    /**
     * 是否为默认模型。
     */
    @Builder.Default
    @Column(name = "is_default", nullable = false)
    private boolean defaultModel = false;

    /**
     * 优先级，数值越小通常优先级越高。
     */
    @Builder.Default
    @Column(name = "priority", nullable = false)
    private Integer priority = 100;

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
        if (capabilities == null) {
            capabilities = new LinkedHashMap<>();
        }
        if (defaultParams == null) {
            defaultParams = new LinkedHashMap<>();
        }
        if (priority == null) {
            priority = 100;
        }
    }

    /**
     * 更新前回调：刷新更新时间。
     */
    @PreUpdate
    void preUpdate() {
        updatedAt = OffsetDateTime.now();
    }
}
