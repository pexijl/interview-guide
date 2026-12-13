package com.manbo.modules.aiprovider.repository;

import com.manbo.infrastructure.ai.model.AiScope;
import com.manbo.infrastructure.ai.model.ProviderTestStatus;
import com.manbo.modules.aiprovider.model.AiProviderConfig;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * AI 供应商配置仓储，对应 {@code ai_provider_configs}。
 *
 * <p><b>version 更新纪律</b>：
 * <ul>
 *   <li>探活回写走 {@link #updateTestStatus}，不递增 {@code version}、不刷新 {@code updated_at}，避免误伤客户端缓存；</li>
 *   <li>批量修改 {@code is_default} / {@code enabled} 必须显式 {@code version = version + 1} 与刷新 {@code updated_at}。</li>
 * </ul>
 */
public interface AiProviderConfigRepository extends JpaRepository<AiProviderConfig, Long> {

    Optional<AiProviderConfig> findByScopeAndOwnerKeyAndProviderCode(
            AiScope scope, Long ownerKey, String providerCode);

    boolean existsByScopeAndOwnerKeyAndProviderCode(
            AiScope scope, Long ownerKey, String providerCode);

    long countByScopeAndOwnerKey(AiScope scope, Long ownerKey);

    Optional<AiProviderConfig> findByScopeAndOwnerKeyAndDefaultProviderTrue(
            AiScope scope, Long ownerKey);

    List<AiProviderConfig> findByScopeAndOwnerKeyOrderByPriorityAscIdAsc(
            AiScope scope, Long ownerKey);

    List<AiProviderConfig> findByScopeAndOwnerKeyAndEnabledTrueOrderByPriorityAscIdAsc(
            AiScope scope, Long ownerKey);

    @Query("""
            SELECT p FROM AiProviderConfig p
            WHERE p.enabled = true
            AND ((p.scope = :sysScope AND p.ownerKey = 0)
            OR (p.scope = :userScope AND p.ownerKey = :userId))
            ORDER BY p.scope ASC, p.priority ASC, p.id ASC
            """)
    List<AiProviderConfig> findEnabledVisibleForUserWithScopes(
            @Param("userId") Long userId,
            @Param("sysScope") AiScope sysScope,
            @Param("userScope") AiScope userScope);

    default List<AiProviderConfig> findEnabledVisibleForUser(Long userId) {
        return findEnabledVisibleForUserWithScopes(userId, AiScope.SYSTEM, AiScope.USER);
    }

    @Query("""
            SELECT p FROM AiProviderConfig p
            WHERE (p.scope = :sysScope AND p.ownerKey = 0)
            OR (p.scope = :userScope AND p.ownerKey = :userId)
            ORDER BY p.scope ASC, p.priority ASC, p.id ASC
            """)
    List<AiProviderConfig> findAllVisibleForUserWithScopes(
            @Param("userId") Long userId,
            @Param("sysScope") AiScope sysScope,
            @Param("userScope") AiScope userScope);

    default List<AiProviderConfig> findAllVisibleForUser(Long userId) {
        return findAllVisibleForUserWithScopes(userId, AiScope.SYSTEM, AiScope.USER);
    }

    /**
     * 连通性探测结果回写：严禁递增 version 与修改 updated_at，防止触发缓存失效或并发编辑 OptimisticLockException。
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE AiProviderConfig p
            SET p.lastTestedAt = :testedAt,
                p.lastTestStatus = :status
            WHERE p.id = :id
            """)
    int updateTestStatus(
            @Param("id") Long id,
            @Param("testedAt") OffsetDateTime testedAt,
            @Param("status") ProviderTestStatus status);

    /**
     * 批量取消指定作用域与归属人下的默认供应商标记（显式递增 version 并刷新 updated_at）。
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE AiProviderConfig p
            SET p.defaultProvider = false,
                p.version = p.version + 1,
                p.updatedAt = :now
            WHERE p.scope = :scope
              AND p.ownerKey = :ownerKey
              AND p.defaultProvider = true
            """)
    int clearDefaultByScopeAndOwnerKey(
            @Param("scope") AiScope scope,
            @Param("ownerKey") Long ownerKey,
            @Param("now") OffsetDateTime now);

    /**
     * 批量更新启用状态（显式递增 version 并刷新 updated_at）。
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE AiProviderConfig p
            SET p.enabled = :enabled,
                p.version = p.version + 1,
                p.updatedAt = :now
            WHERE p.id = :id
            """)
    int updateEnabledById(
            @Param("id") Long id,
            @Param("enabled") boolean enabled,
            @Param("now") OffsetDateTime now);
}
