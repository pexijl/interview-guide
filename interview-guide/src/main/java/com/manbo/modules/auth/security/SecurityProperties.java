package com.manbo.modules.auth.security;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "app.security")
public class SecurityProperties {

    private String jwtSecret;
    private long jwtExpirationSeconds = 86400L;
    private String bootstrapAdminUsername = "admin";
    private String bootstrapAdminPassword;
}
