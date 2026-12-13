package com.manbo.modules.aiprovider.repository;

import com.manbo.infrastructure.ai.model.AiModelType;
import com.manbo.infrastructure.ai.model.AiScope;
import com.manbo.modules.aiprovider.model.AiModel;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * AI 模型目录仓储，对应 {@code ai_models}。
 */
public interface AiModelRepository extends JpaRepository<AiModel, Long> {

    long countByProviderId(Long providerId);

    boolean existsByProviderId(Long providerId);

    List<AiModel> findByProviderIdOrderByPriorityAscIdAsc(Long providerId);

    List<AiModel> findByProviderIdAndEnabledTrueOrderByPriorityAscIdAsc(Long providerId);

    Optional<AiModel> findByScopeAndOwnerKeyAndModelTypeAndDefaultModelTrue(
            AiScope scope, Long ownerKey, AiModelType modelType);

    List<AiModel> findByScopeAndOwnerKeyAndModelTypeOrderByPriorityAscIdAsc(
            AiScope scope, Long ownerKey, AiModelType modelType);

    /**
     * 校验同一供应商下 (provider_id, model_name, api_protocol) 唯一性（含 api_protocol 为 NULL 的场景）。
     */
    @Query("""
            SELECT COUNT(m) > 0 FROM AiModel m
            WHERE m.providerId = :providerId
              AND m.modelName = :modelName
              AND ((:apiProtocol IS NULL AND m.apiProtocol IS NULL)
                   OR m.apiProtocol = :apiProtocol)
              AND (:excludeId IS NULL OR m.id <> :excludeId)
            """)
    boolean existsDuplicateModel(
            @Param("providerId") Long providerId,
            @Param("modelName") String modelName,
            @Param("apiProtocol") String apiProtocol,
            @Param("excludeId") Long excludeId);

    @Query("""
            SELECT m FROM AiModel m
            JOIN AiProviderConfig p ON m.providerId = p.id
            WHERE m.modelType = :modelType
            AND m.enabled = true
            AND p.enabled = true
            AND ((m.scope = :sysScope AND m.ownerKey = 0)
            OR (m.scope = :userScope AND m.ownerKey = :userId))
            ORDER BY m.scope ASC, p.priority ASC, m.priority ASC, m.id ASC
            """)
    List<AiModel> findAvailableModelsForUserWithScopes(
            @Param("userId") Long userId,
            @Param("modelType") AiModelType modelType,
            @Param("sysScope") AiScope sysScope,
            @Param("userScope") AiScope userScope);

    default List<AiModel> findAvailableModelsForUser(@Param("userId") Long userId, @Param("modelType") AiModelType modelType) {
        return findAvailableModelsForUserWithScopes(userId, modelType, AiScope.SYSTEM, AiScope.USER);
    }

    /**
     * 仅查询当前用户自己 USER 作用域下已启用的模型（普通用户不可见 SYSTEM 模型）。
     */
    @Query("""
            SELECT m FROM AiModel m
            JOIN AiProviderConfig p ON m.providerId = p.id
            WHERE m.modelType = :modelType
              AND m.enabled = true
              AND p.enabled = true
              AND m.scope = :userScope
              AND m.ownerKey = :userId
            ORDER BY p.priority ASC, m.priority ASC, m.id ASC
            """)
    List<AiModel> findAvailableUserModelsWithScope(
            @Param("userId") Long userId,
            @Param("modelType") AiModelType modelType,
            @Param("userScope") AiScope userScope);

    default List<AiModel> findAvailableUserModels(Long userId, AiModelType modelType) {
        return findAvailableUserModelsWithScope(userId, modelType, AiScope.USER);
    }

    @Query("""
            SELECT m FROM AiModel m
            JOIN AiProviderConfig p ON m.providerId = p.id
            WHERE m.scope = :sysScope
            AND m.ownerKey = 0
            AND m.modelType = :modelType
            AND m.defaultModel = true
            AND m.enabled = true
            AND p.enabled = true
            """)
    Optional<AiModel> findActiveSystemDefaultModelWithScope(
            @Param("modelType") AiModelType modelType,
            @Param("sysScope") AiScope sysScope);

    default Optional<AiModel> findActiveSystemDefaultModel(AiModelType modelType) {
        return findActiveSystemDefaultModelWithScope(modelType, AiScope.SYSTEM);
    }

    /**
     * 批量取消指定 (scope, ownerKey, modelType) 下的默认模型标记（显式递增 version 并刷新 updated_at）。
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE AiModel m
            SET m.defaultModel = false,
                m.version = m.version + 1,
                m.updatedAt = :now
            WHERE m.scope = :scope
              AND m.ownerKey = :ownerKey
              AND m.modelType = :modelType
              AND m.defaultModel = true
            """)
    int clearDefaultByScopeAndOwnerKeyAndModelType(
            @Param("scope") AiScope scope,
            @Param("ownerKey") Long ownerKey,
            @Param("modelType") AiModelType modelType,
            @Param("now") OffsetDateTime now);

    /**
     * 批量更新启用状态（显式递增 version 并刷新 updated_at）。
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE AiModel m
            SET m.enabled = :enabled,
                m.version = m.version + 1,
                m.updatedAt = :now
            WHERE m.id = :id
            """)
    int updateEnabledById(
            @Param("id") Long id,
            @Param("enabled") boolean enabled,
            @Param("now") OffsetDateTime now);
}
