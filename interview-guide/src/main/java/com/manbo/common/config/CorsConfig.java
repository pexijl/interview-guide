package com.manbo.common.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;

import java.util.List;

/**
 * CORS跨域配置
 */
@Configuration(proxyBeanMethods = false)
public class CorsConfig {

    private final CorsProperties corsProperties;

    public CorsConfig(CorsProperties corsProperties) {
        this.corsProperties = corsProperties;
    }

    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE)   // 必须早于任何可能拒绝预检的过滤器
    public CorsFilter corsFilter() {
        CorsConfiguration config = new CorsConfiguration();

        corsProperties.getAllowedOriginList().forEach(config::addAllowedOriginPattern);

        config.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "PATCH", "OPTIONS"));
        config.setAllowedHeaders(List.of("*"));
        config.setAllowCredentials(false);   // 无 Cookie / 无会话，不需要
        config.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);   // 覆盖全部路径，避免错误响应缺头
        return new CorsFilter(source);
    }
}
