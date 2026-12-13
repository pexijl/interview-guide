package com.manbo.infrastructure.config;

import io.micrometer.observation.ObservationRegistry;
import org.springframework.ai.model.tool.DefaultToolCallingManager;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.execution.DefaultToolExecutionExceptionProcessor;
import org.springframework.ai.tool.execution.ToolExecutionExceptionProcessor;
import org.springframework.ai.tool.resolution.DelegatingToolCallbackResolver;
import org.springframework.ai.tool.resolution.StaticToolCallbackResolver;
import org.springframework.ai.tool.resolution.ToolCallbackResolver;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

/**
 * AI 运行时基础设施 Bean 装配。
 *
 * <p>移除模型 Starter 自动配置后，在此显式声明工具调用相关基础 Bean，
 * 避免依赖厂商模型 Starter 的隐式自动装配。</p>
 */
@Configuration(proxyBeanMethods = false)
public class AiRuntimeConfig {

    @Bean
    @ConditionalOnMissingBean
    public ToolCallbackResolver toolCallbackResolver(ObjectProvider<ToolCallback> toolCallbacks) {
        StaticToolCallbackResolver staticResolver = new StaticToolCallbackResolver(
                toolCallbacks.orderedStream().toList()
        );
        return new DelegatingToolCallbackResolver(List.of(staticResolver));
    }

    @Bean
    @ConditionalOnMissingBean
    public ToolExecutionExceptionProcessor toolExecutionExceptionProcessor() {
        return DefaultToolExecutionExceptionProcessor.builder().build();
    }

    @Bean
    @ConditionalOnMissingBean
    public ToolCallingManager toolCallingManager(
            ObjectProvider<ObservationRegistry> observationRegistryProvider,
            ToolCallbackResolver toolCallbackResolver,
            ToolExecutionExceptionProcessor toolExecutionExceptionProcessor
    ) {
        return DefaultToolCallingManager.builder()
                .observationRegistry(observationRegistryProvider.getIfUnique(() -> ObservationRegistry.NOOP))
                .toolCallbackResolver(toolCallbackResolver)
                .toolExecutionExceptionProcessor(toolExecutionExceptionProcessor)
                .build();
    }
}
