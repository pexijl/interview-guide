package com.manbo.infrastructure.config;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Min;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

/**
 * Redisson 连接池配置，绑定 {@code app.redisson.*}。
 *
 * <p>只覆盖连接池规格；地址、认证与超时统一复用 {@code spring.data.redis.*}，
 * 避免两处配置各说一套。
 */
@Getter
@Setter
@Component
@Validated
@ConfigurationProperties(prefix = "app.redisson")
public class RedissonProperties {

    /**
     * 连接池保持的最小空闲连接数。
     */
    @Min(value = 0, message = "app.redisson.connection-minimum-idle-size 不能为负数")
    private int connectionMinimumIdleSize = 10;

    /**
     * 单节点连接池最大连接数。
     */
    @Min(value = 1, message = "app.redisson.connection-pool-size 至少为 1")
    private int connectionPoolSize = 64;

    /**
     * 订阅（Pub/Sub）连接池保持的最小空闲连接数。
     */
    @Min(value = 0, message = "app.redisson.subscription-connection-minimum-idle-size 不能为负数")
    private int subscriptionConnectionMinimumIdleSize = 1;

    /**
     * 订阅（Pub/Sub）连接池最大连接数。
     */
    @Min(value = 1, message = "app.redisson.subscription-connection-pool-size 至少为 1")
    private int subscriptionConnectionPoolSize = 50;

    /**
     * 连接池上限不得小于最小空闲数，否则 Redisson 会在建连阶段抛配置异常。
     * <p>提前校验可把这类错误从运行期提前到启动期。
     */
    @AssertTrue(message = "连接池上限不能小于最小空闲连接数")
    public boolean isPoolSizeConsistent() {
        return connectionPoolSize >= connectionMinimumIdleSize
                && subscriptionConnectionPoolSize >= subscriptionConnectionMinimumIdleSize;
    }
}
