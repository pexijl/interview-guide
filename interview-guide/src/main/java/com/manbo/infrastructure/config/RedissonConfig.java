package com.manbo.infrastructure.config;

import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.redisson.config.SingleServerConfig;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.data.redis.autoconfigure.DataRedisProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;

/**
 * Redisson 配置：复用 {@code spring.data.redis.*} 的连接参数，仅自定义连接池规格。
 */
@Configuration
@EnableConfigurationProperties(DataRedisProperties.class)
public class RedissonConfig {

    @Bean(destroyMethod = "shutdown")
    public RedissonClient redissonClient(DataRedisProperties props, RedissonProperties pool) {
        Config config = new Config();

        // Redis 6+ ACL：用户名必须先于密码设置，否则 AUTH 失败
        if (StringUtils.hasText(props.getUsername())) {
            config.setUsername(props.getUsername());
        }
        // 只有真正配了密码才设置，避免空串触发 AUTH 失败
        if (StringUtils.hasText(props.getPassword())) {
            config.setPassword(props.getPassword());
        }

        SingleServerConfig single = config.useSingleServer()
                .setAddress(address(props))
                .setDatabase(props.getDatabase())          // 与 Spring Data Redis 保持一致
                .setConnectionMinimumIdleSize(pool.getConnectionMinimumIdleSize())
                .setConnectionPoolSize(pool.getConnectionPoolSize())
                .setSubscriptionConnectionMinimumIdleSize(pool.getSubscriptionConnectionMinimumIdleSize())
                .setSubscriptionConnectionPoolSize(pool.getSubscriptionConnectionPoolSize())
                .setTimeout(props.getTimeout() != null ? (int) props.getTimeout().toMillis() : 3000);

        if (props.getConnectTimeout() != null) {
            single.setConnectTimeout((int) props.getConnectTimeout().toMillis());
        }

        return Redisson.create(config);
    }

    /**
     * 由 {@code spring.data.redis.host/port} 推导连接地址，并按 {@code ssl.enabled} 选择 scheme。
     *
     * <p>这里刻意不读 {@code spring.data.redis.url}：主配置把 host/port 写成了无默认值的占位符
     * （缺失即启动失败），地址的唯一定义来源就是 host/port，url 分支在当前配置下永远走不到。
     * 若将来改用单条 URL 部署，需同时把 host/port 改回可选并在此恢复 url 优先。
     */
    private String address(DataRedisProperties props) {
        String scheme = props.getSsl() != null && props.getSsl().isEnabled() ? "rediss://" : "redis://";
        return scheme + props.getHost() + ":" + props.getPort();
    }
}
