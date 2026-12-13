package com.manbo.modules.knowledgebase.config;

import jakarta.validation.constraints.Min;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

/**
 * 知识库同步上传链路的单实例并发配置，修改后需重启应用。
 */
@Getter
@Setter
@Component
@Validated
@ConfigurationProperties(prefix = "app.knowledge-base")
public class KnowledgeBaseProperties {

    /**
     * 最大并发上传数
     */
    @Min(1)
    private int maxConcurrentUploads = 4;
}
