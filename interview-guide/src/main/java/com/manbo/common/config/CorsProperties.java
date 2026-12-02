package com.manbo.common.config;

import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

import java.util.List;

@Setter
@Getter
@Component
@Validated
@ConfigurationProperties(prefix = "app.cors")
public class CorsProperties {

    private List<@NotBlank String> allowedOrigins = List.of("http://localhost:5173");

    /**
     * 消费方统一走这里，保证去空白、去空项
     */
    public List<String> getAllowedOriginList() {
        return allowedOrigins.stream()
                .filter(origin -> origin != null && !origin.isBlank())
                .map(String::trim)
                .toList();
    }
}
