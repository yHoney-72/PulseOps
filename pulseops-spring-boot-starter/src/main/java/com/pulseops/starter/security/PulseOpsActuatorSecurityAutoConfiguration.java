package com.pulseops.starter.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;

@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class PulseOpsActuatorSecurityAutoConfiguration {

    @Bean
    public FilterRegistrationBean<PulseOpsActuatorSecurityFilter> pulseOpsActuatorSecurityFilter(
            @Value("${pulseops.security.actuator-token:${PULSEOPS_METRICS_TOKEN:}}")
            String actuatorToken,
            @Value("${management.endpoints.web.base-path:/actuator}")
            String actuatorBasePath) {
        FilterRegistrationBean<PulseOpsActuatorSecurityFilter> registration =
                new FilterRegistrationBean<>();
        registration.setFilter(new PulseOpsActuatorSecurityFilter(actuatorToken, actuatorBasePath));
        registration.setName("pulseOpsActuatorSecurityFilter");
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        registration.addUrlPatterns("/*");
        return registration;
    }
}
