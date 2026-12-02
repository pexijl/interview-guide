package com.manbo.common.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.core.task.VirtualThreadTaskExecutor;
import org.springframework.web.servlet.config.annotation.AsyncSupportConfigurer;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * MVC 异步与流式响应配置。
 *
 * <p>Flux/SSE 返回值由 {@code ReactiveTypeHandler} 在异步线程上订阅，这里用独立的虚拟线程执行器，
 * 避免长连接占用 Tomcat 请求线程；不设超时时会落到容器默认（Tomcat 30s），因此超时统一由
 * {@code spring.mvc.async.request-timeout} 控制。
 *
 * <p>注意：该 bean 类型属于 {@code Executor}，会让 Boot 跳过 {@code applicationTaskExecutor}
 * 的自动创建（{@code @ConditionalOnMissingBean(Executor.class)}）。当前项目未使用 {@code @Async}，
 * 如需启用请显式指定执行器。
 */
@Configuration(proxyBeanMethods = false)
public class WebMvcAsyncConfiguration implements WebMvcConfigurer {


    private final AsyncTaskExecutor mvcAsyncTaskExecutor = new VirtualThreadTaskExecutor("mvc-async-");

    @Bean("mvcAsyncTaskExecutor")
    public AsyncTaskExecutor mvcAsyncTaskExecutor() {
        return this.mvcAsyncTaskExecutor;
    }

    @Override
    public void configureAsyncSupport(AsyncSupportConfigurer configurer) {
        configurer.setTaskExecutor(mvcAsyncTaskExecutor);

    }
}
