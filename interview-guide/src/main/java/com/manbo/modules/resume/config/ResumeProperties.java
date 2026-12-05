package com.manbo.modules.resume.config;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

import java.util.List;

/**
 * 应用配置属性
 */
@Getter
@Setter
@Component
@Validated
@ConfigurationProperties(prefix = "app.resume")
public class ResumeProperties {

    /**
     * 简历文件存储目录
     */
    @NotBlank
    private String uploadDir;

    /**
     * 允许的 MIME 类型白名单
     */
    @NotEmpty
    private List<String> allowedTypes;
}
