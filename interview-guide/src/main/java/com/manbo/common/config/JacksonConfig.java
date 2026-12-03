package com.manbo.common.config;

import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;

@Configuration
public class JacksonConfig {

    @Bean
    @Order(1)
    public JsonMapperBuilderCustomizer customJsonMapper() {
        return builder -> builder
                .build();
    }
}
