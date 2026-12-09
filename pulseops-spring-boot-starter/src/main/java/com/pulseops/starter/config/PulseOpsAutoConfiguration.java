package com.pulseops.starter.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulseops.starter.agent.PulseOpsRegistrationAgent;
import com.pulseops.starter.agent.PulseOpsObservabilityAgent;
import com.pulseops.starter.chaos.PulseOpsChaosFilter;
import com.pulseops.starter.chaos.PulseOpsChaosService;
import com.pulseops.starter.diagnostics.PulseOpsExceptionTracker;
import com.pulseops.starter.diagnostics.PulseOpsObservabilityCollector;
import com.pulseops.starter.healing.PulseOpsLiveHealingService;
import com.pulseops.starter.logging.PulseOpsLogBufferAppender;
import com.pulseops.starter.security.PulseOpsEndpointSecurityFilter;
import com.pulseops.starter.web.PulseOpsActuatorEndpoints;
import com.pulseops.starter.web.PulseOpsMetricsEndpoint;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import org.springframework.context.ApplicationContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.Ordered;

@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(prefix = "pulseops", name = "enabled", havingValue = "true", matchIfMissing = true)
@EnableConfigurationProperties(PulseOpsProperties.class)
public class PulseOpsAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public PulseOpsLogBufferAppender pulseOpsLogBufferAppender(PulseOpsProperties properties) {
        PulseOpsLogBufferAppender appender =
                new PulseOpsLogBufferAppender(properties.getLogBufferSize());
        appender.attachToRootLogger();
        return appender;
    }

    @Bean
    @ConditionalOnMissingBean
    public PulseOpsChaosService pulseOpsChaosService() {
        return new PulseOpsChaosService();
    }

    @Bean
    @ConditionalOnMissingBean
    public PulseOpsExceptionTracker pulseOpsExceptionTracker() {
        return new PulseOpsExceptionTracker();
    }

    @Bean
    @ConditionalOnMissingBean
    public PulseOpsLiveHealingService pulseOpsLiveHealingService(
            ApplicationContext applicationContext,
            PulseOpsChaosService chaosService) {
        return new PulseOpsLiveHealingService(applicationContext, chaosService);
    }

    @Bean
    @ConditionalOnMissingBean
    public PulseOpsActuatorEndpoints pulseOpsActuatorEndpoints(
            PulseOpsLogBufferAppender appender,
            PulseOpsChaosService chaosService,
            PulseOpsLiveHealingService healingService,
            PulseOpsExceptionTracker exceptionTracker,
            PulseOpsProperties properties,
            Environment environment) {
        return new PulseOpsActuatorEndpoints(
                appender, chaosService, healingService, exceptionTracker, properties, environment);
    }

    @Bean
    @ConditionalOnMissingBean(name = "pulseOpsEndpointSecurityFilter")
    public FilterRegistrationBean<PulseOpsEndpointSecurityFilter> pulseOpsEndpointSecurityFilter(
            PulseOpsProperties properties) {
        FilterRegistrationBean<PulseOpsEndpointSecurityFilter> registration =
                new FilterRegistrationBean<>();
        registration.setFilter(new PulseOpsEndpointSecurityFilter(properties));
        registration.setName("pulseOpsEndpointSecurityFilter");
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 50);
        registration.addUrlPatterns("/pulseops/*");
        return registration;
    }

    @Bean
    @ConditionalOnProperty(prefix = "pulseops.chaos", name = "enabled",
            havingValue = "true", matchIfMissing = false)
    @ConditionalOnMissingBean(name = "pulseOpsChaosFilter")
    public FilterRegistrationBean<PulseOpsChaosFilter> pulseOpsChaosFilter(
            PulseOpsChaosService chaosService,
            PulseOpsLiveHealingService healingService,
            PulseOpsExceptionTracker exceptionTracker) {
        FilterRegistrationBean<PulseOpsChaosFilter> registration =
                new FilterRegistrationBean<>();
        registration.setFilter(new PulseOpsChaosFilter(
                chaosService, healingService, exceptionTracker));
        registration.setName("pulseOpsChaosFilter");
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 100);
        registration.addUrlPatterns("/*");
        return registration;
    }

    @Bean
    @ConditionalOnMissingBean
    public PulseOpsRegistrationAgent pulseOpsRegistrationAgent(
            PulseOpsProperties properties,
            Environment environment,
            ObjectMapper objectMapper,
            ApplicationContext applicationContext) {
        return new PulseOpsRegistrationAgent(properties, environment, objectMapper, applicationContext);
    }

    @Bean
    @ConditionalOnProperty(prefix = "pulseops.observability", name = "enabled",
            havingValue = "true", matchIfMissing = true)
    @ConditionalOnMissingBean
    public PulseOpsObservabilityCollector pulseOpsObservabilityCollector(
            Environment environment, ObjectProvider<MeterRegistry> meterRegistryProvider) {
        return new PulseOpsObservabilityCollector(environment, meterRegistryProvider.getIfUnique());
    }

    @Bean
    @ConditionalOnProperty(prefix = "pulseops.observability", name = "enabled",
            havingValue = "true", matchIfMissing = true)
    @ConditionalOnMissingBean
    public PulseOpsObservabilityAgent pulseOpsObservabilityAgent(
            PulseOpsProperties properties,
            Environment environment,
            ObjectMapper objectMapper,
            PulseOpsRegistrationAgent registrationAgent,
            PulseOpsObservabilityCollector collector) {
        return new PulseOpsObservabilityAgent(
                properties, environment, objectMapper, registrationAgent, collector);
    }

    @Bean
    @ConditionalOnProperty(prefix = "pulseops.observability", name = "enabled",
            havingValue = "true", matchIfMissing = true)
    @ConditionalOnMissingBean
    public PulseOpsMetricsEndpoint pulseOpsMetricsEndpoint(
            PulseOpsObservabilityCollector collector,
            PulseOpsRegistrationAgent registrationAgent) {
        return new PulseOpsMetricsEndpoint(collector, registrationAgent);
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = "pulseops.quickstart", name = "enabled",
            havingValue = "true", matchIfMissing = true)
    public PulseOpsQuickstartGenerator pulseOpsQuickstartGenerator(
            PulseOpsProperties properties,
            Environment environment) {
        return new PulseOpsQuickstartGenerator(properties, environment);
    }
}
