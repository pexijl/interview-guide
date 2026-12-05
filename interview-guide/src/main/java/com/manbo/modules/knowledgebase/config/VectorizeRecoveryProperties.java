package com.manbo.modules.knowledgebase.config;

import com.manbo.infrastructure.config.AsyncTaskRecoveryProperties;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

/**
 * 知识库向量化卡住任务恢复配置。
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Component
@Validated
@ConfigurationProperties(prefix = "app.async.recovery.vectorize")
public class VectorizeRecoveryProperties extends AsyncTaskRecoveryProperties {
}
