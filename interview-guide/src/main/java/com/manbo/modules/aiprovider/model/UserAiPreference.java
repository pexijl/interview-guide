package com.manbo.modules.aiprovider.model;

import com.manbo.infrastructure.ai.model.AiModelType;
import jakarta.persistence.*;
import lombok.*;

import java.time.OffsetDateTime;

/**
 * 用户动态模型切换偏好实体，映射 {@code user_ai_preferences}。
 */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@ToString
@Entity
@Table(name = "user_ai_preferences")
public class UserAiPreference {

    /**
     * 默认场景标识。
     */
    public static final String DEFAULT_SCENE = "DEFAULT";

    /**
     * 主键 ID。
     */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * 偏好所属用户 ID。
     */
    @Column(name = "user_id", nullable = false)
    private Long userId;

    /**
     * 模型类型。
     */
    @Enumerated(EnumType.STRING)
    @Column(name = "model_type", nullable = false, length = 32)
    private AiModelType modelType;

    /**
     * 使用场景，默认为 {@link #DEFAULT_SCENE}。
     */
    @Builder.Default
    @Column(name = "scene", nullable = false, length = 64)
    private String scene = DEFAULT_SCENE;

    /**
     * 所选供应商 ID。
     */
    @Column(name = "provider_id", nullable = false)
    private Long providerId;

    /**
     * 所选模型 ID。
     */
    @Column(name = "model_id", nullable = false)
    private Long modelId;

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
     * 持久化前回调：初始化时间字段及默认场景值。
     */
    @PrePersist
    void prePersist() {
        OffsetDateTime now = OffsetDateTime.now();
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
        if (scene == null || scene.isBlank()) {
            scene = DEFAULT_SCENE;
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
