package com.manbo.modules.aiprovider.repository;

import com.manbo.modules.aiprovider.model.AiModelType;
import com.manbo.modules.aiprovider.model.UserAiPreference;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/**
 * 用户动态模型切换偏好仓储，对应 {@code user_ai_preferences}。
 */
public interface UserAiPreferenceRepository extends JpaRepository<UserAiPreference, Long> {

    Optional<UserAiPreference> findByUserIdAndModelTypeAndScene(
            Long userId, AiModelType modelType, String scene);

    List<UserAiPreference> findByUserIdAndModelType(Long userId, AiModelType modelType);

    List<UserAiPreference> findByUserId(Long userId);

    long deleteByUserIdAndModelTypeAndScene(Long userId, AiModelType modelType, String scene);
}
