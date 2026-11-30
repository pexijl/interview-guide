package interview.guide.common.config;

import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.IOException;

/**
 *
 */
@Configuration
public class RedissonConfig {
    @Bean(destroyMethod = "shutdown")
    public RedissonClient redissonClient(
            @Value("${redisson.config:}") String configYaml) {

        // 如果 YAML 字符串为空，可以在这里提供一个默认配置或抛出明确异常
        if (configYaml == null || configYaml.isBlank()) {
            throw new IllegalStateException(
                    "Redisson config is empty. Please set 'redisson.config' property."
            );
        }

        Config config = Config.fromYAML(configYaml);
        return Redisson.create(config);
    }
}
