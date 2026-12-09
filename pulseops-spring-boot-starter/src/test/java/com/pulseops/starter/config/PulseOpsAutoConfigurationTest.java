package com.pulseops.starter.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulseops.starter.agent.PulseOpsRegistrationAgent;
import com.pulseops.starter.annotation.EnablePulseOps;
import com.pulseops.starter.chaos.PulseOpsChaosService;
import com.pulseops.starter.agent.PulseOpsObservabilityAgent;
import com.pulseops.starter.diagnostics.PulseOpsObservabilityCollector;
import com.pulseops.starter.web.PulseOpsActuatorEndpoints;
import com.pulseops.starter.web.PulseOpsMetricsEndpoint;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class PulseOpsAutoConfigurationTest {

    private final WebApplicationContextRunner discoveredAutoConfiguration =
            new WebApplicationContextRunner()
                    .withUserConfiguration(DiscoveryApplication.class);

    @Test
    void autoConfigurationIsRegisteredForBootDiscovery() throws IOException {
        try (var imports = getClass().getClassLoader().getResourceAsStream(
                "META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports")) {
            assertThat(imports).isNotNull();
            assertThat(new String(imports.readAllBytes(), StandardCharsets.UTF_8))
                    .contains(PulseOpsAutoConfiguration.class.getName());
        }
    }

    @Test
    void generatedConfigurationMetadataDocumentsEverySupportedProperty() throws IOException {
        try (var metadata = getClass().getClassLoader().getResourceAsStream(
                "META-INF/spring-configuration-metadata.json")) {
            assertThat(metadata).isNotNull();
            JsonNode properties = new ObjectMapper().readTree(metadata).path("properties");
            Set<String> propertyNames = new HashSet<>();
            for (JsonNode property : properties) {
                String name = property.path("name").asText();
                propertyNames.add(name);
                assertThat(property.path("description").asText()).isNotBlank();
                if ("pulseops.security.api-key".equals(name)) {
                    assertThat(property.path("defaultValue").asText()).isEmpty();
                }
            }

            assertThat(propertyNames).containsExactlyInAnyOrder(
                    "pulseops.enabled",
                    "pulseops.server-url",
                    "pulseops.runtime-type",
                    "pulseops.container-name",
                    "pulseops.restart-command",
                    "pulseops.restart-webhook-url",
                    "pulseops.log-buffer-size",
                    "pulseops.security.api-key",
                    "pulseops.security.operator-api-key",
                    "pulseops.security.actuator-token",
                    "pulseops.registration.host-ip",
                    "pulseops.registration.heartbeat-interval-ms",
                    "pulseops.observability.enabled",
                    "pulseops.observability.collection-interval-ms",
                    "pulseops.quickstart.enabled",
                    "pulseops.chaos.enabled");
        }
    }

    @Test
    void discoveredAutoConfigurationCreatesStarterBeansByDefault() {
        discoveredAutoConfiguration.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(PulseOpsProperties.class);
            assertThat(context).hasSingleBean(PulseOpsRegistrationAgent.class);
            assertThat(context).hasSingleBean(PulseOpsChaosService.class);
            assertThat(context).hasSingleBean(PulseOpsActuatorEndpoints.class);
            assertThat(context).hasSingleBean(PulseOpsObservabilityAgent.class);
            assertThat(context).hasSingleBean(PulseOpsObservabilityCollector.class);
            assertThat(context).hasSingleBean(PulseOpsMetricsEndpoint.class);
            assertThat(context).hasBean("pulseOpsEndpointSecurityFilter");
            assertThat(context).doesNotHaveBean("pulseOpsChaosFilter");
            assertThat(context).hasBean("pulseOpsActuatorSecurityFilter");
            assertThat(context).hasBean("pulseOpsQuickstartGenerator");
        });
    }

    @Test
    void chaosFilterIsOptInAndOnlyRegisteredWhenExplicitlyEnabled() {
        discoveredAutoConfiguration
                .withPropertyValues("pulseops.chaos.enabled=true")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasBean("pulseOpsEndpointSecurityFilter");
                    assertThat(context).hasBean("pulseOpsChaosFilter");
                });
    }

    @Test
    void enableAnnotationImportsAutoConfigurationWithoutDuplicateBeans() {
        new WebApplicationContextRunner()
                .withUserConfiguration(EnableAndDiscoveryApplication.class)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(PulseOpsProperties.class);
                    assertThat(context).hasSingleBean(PulseOpsRegistrationAgent.class);
                    assertThat(context).hasSingleBean(PulseOpsActuatorEndpoints.class);
                    assertThat(context).hasSingleBean(PulseOpsObservabilityAgent.class);
                });
    }

    @Test
    void disabledModeLeavesHostBeansAvailableAndCreatesNoPulseOpsBeans() {
        discoveredAutoConfiguration
                .withUserConfiguration(HostApplicationConfiguration.class)
                .withPropertyValues("pulseops.enabled=false")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasBean("hostApplicationMarker");
                    assertThat(context).doesNotHaveBean(PulseOpsProperties.class);
                    assertThat(context).doesNotHaveBean(PulseOpsRegistrationAgent.class);
                    assertThat(context).doesNotHaveBean(PulseOpsChaosService.class);
                    assertThat(context).doesNotHaveBean(PulseOpsActuatorEndpoints.class);
                    assertThat(context).doesNotHaveBean(PulseOpsObservabilityAgent.class);
                    assertThat(context).doesNotHaveBean(PulseOpsObservabilityCollector.class);
                    assertThat(context).doesNotHaveBean(PulseOpsMetricsEndpoint.class);
                    assertThat(context).doesNotHaveBean("pulseOpsEndpointSecurityFilter");
                    assertThat(context).doesNotHaveBean("pulseOpsChaosFilter");
                    assertThat(context).hasBean("pulseOpsActuatorSecurityFilter");
                    assertThat(context).doesNotHaveBean("pulseOpsQuickstartGenerator");
                });
    }

    @Test
    void disabledModeAlsoAppliesWhenExplicitlyEnabledByAnnotation() {
        new WebApplicationContextRunner()
                .withUserConfiguration(EnableAndDiscoveryApplication.class)
                .withPropertyValues("pulseops.enabled=false")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(PulseOpsProperties.class);
                    assertThat(context).doesNotHaveBean(PulseOpsRegistrationAgent.class);
                    assertThat(context).doesNotHaveBean(PulseOpsChaosService.class);
                    assertThat(context).doesNotHaveBean(PulseOpsActuatorEndpoints.class);
                    assertThat(context).doesNotHaveBean(PulseOpsObservabilityAgent.class);
                });
    }

    @Test
    void userProvidedBeansTakePrecedenceOverStarterDefaults() {
        discoveredAutoConfiguration
                .withUserConfiguration(CustomChaosConfiguration.class)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(PulseOpsChaosService.class);
                    assertThat(context.getBean(PulseOpsChaosService.class))
                            .isSameAs(CustomChaosConfiguration.CUSTOM_SERVICE);
                });
    }

    @Test
    void configurationPropertiesBindNestedValuesAndPreserveBaseUrlFormatting() {
        new WebApplicationContextRunner()
                .withUserConfiguration(PropertiesApplication.class)
                .withPropertyValues(
                        "pulseops.server-url=https://pulseops.example/control/",
                        "pulseops.registration.host-ip=10.10.0.4",
                        "pulseops.registration.heartbeat-interval-ms=1200",
                        "pulseops.log-buffer-size=512",
                        "pulseops.observability.collection-interval-ms=1200",
                        "pulseops.observability.enabled=false",
                        "pulseops.quickstart.enabled=false",
                        "pulseops.runtime-type=local_jvm")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    PulseOpsProperties properties = context.getBean(PulseOpsProperties.class);
                    assertThat(properties.getServerUrl())
                            .isEqualTo("https://pulseops.example/control/");
                    assertThat(properties.getRegistration().getHostIp()).isEqualTo("10.10.0.4");
                    assertThat(properties.getRegistration().getHeartbeatIntervalMs()).isEqualTo(1200);
                    assertThat(properties.getLogBufferSize()).isEqualTo(512);
                    assertThat(properties.getObservability().getCollectionIntervalMs()).isEqualTo(1200);
                    assertThat(properties.getObservability().isEnabled()).isFalse();
                    assertThat(properties.getQuickstart().isEnabled()).isFalse();
                    assertThat(properties.getRuntimeType()).isEqualTo("LOCAL_JVM");
                });
    }

    @Test
    void invalidServerUrlFailsConfigurationBinding() {
        for (String value : new String[] {"file:///tmp/pulseops",
                "https://user:password@pulseops.example", "https://pulseops.example?debug=true"}) {
            new WebApplicationContextRunner()
                    .withUserConfiguration(PropertiesApplication.class)
                    .withPropertyValues("pulseops.server-url=" + value)
                    .run(context -> assertThat(context).hasFailed());
        }
    }

    @Test
    void starterUsesIpv4LoopbackByDefaultAndAllowsAConfiguredBrainUrl() {
        new WebApplicationContextRunner()
                .withUserConfiguration(PropertiesApplication.class)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(PulseOpsProperties.class).getServerUrl())
                            .isEqualTo("http://127.0.0.1:8084");
                });

        new WebApplicationContextRunner()
                .withUserConfiguration(PropertiesApplication.class)
                .withPropertyValues("pulseops.runtime-type=DOCKER", "pulseops.server-url=")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(PulseOpsProperties.class).getServerUrl())
                            .isEqualTo("http://host.docker.internal:8084");
                });

        new WebApplicationContextRunner()
                .withUserConfiguration(PropertiesApplication.class)
                .withPropertyValues("PULSEOPS_SERVER_URL=https://pulseops.example")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    PulseOpsProperties properties = context.getBean(PulseOpsProperties.class);
                    assertThat(properties.getServerUrl(context.getEnvironment()))
                            .isEqualTo("https://pulseops.example");
                });

        new WebApplicationContextRunner()
                .withUserConfiguration(PropertiesApplication.class)
                .withPropertyValues("pulseops.server-url=http://host.docker.internal:8084")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(PulseOpsProperties.class).getServerUrl())
                            .isEqualTo("http://host.docker.internal:8084");
                });
    }

    @Test
    void nonPositiveLogBufferFailsConfigurationBinding() {
        new WebApplicationContextRunner()
                .withUserConfiguration(PropertiesApplication.class)
                .withPropertyValues("pulseops.log-buffer-size=0")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void tooShortHeartbeatIntervalFailsConfigurationBinding() {
        new WebApplicationContextRunner()
                .withUserConfiguration(PropertiesApplication.class)
                .withPropertyValues("pulseops.registration.heartbeat-interval-ms=999")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void tooShortObservabilityIntervalFailsConfigurationBinding() {
        new WebApplicationContextRunner()
                .withUserConfiguration(PropertiesApplication.class)
                .withPropertyValues("pulseops.observability.collection-interval-ms=999")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void observabilityCanBeDisabledWithoutDisablingOtherPulseOpsFeatures() {
        discoveredAutoConfiguration
                .withPropertyValues("pulseops.observability.enabled=false")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(PulseOpsRegistrationAgent.class);
                    assertThat(context).doesNotHaveBean(PulseOpsObservabilityAgent.class);
                    assertThat(context).doesNotHaveBean(PulseOpsObservabilityCollector.class);
                    assertThat(context).doesNotHaveBean(PulseOpsMetricsEndpoint.class);
                });
    }

    @Test
    void nonServletApplicationCleanlySkipsPulseOpsServletAutoConfiguration() {
        new ApplicationContextRunner()
                .withUserConfiguration(DiscoveryApplication.class)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(PulseOpsRegistrationAgent.class);
                    assertThat(context).doesNotHaveBean(PulseOpsActuatorEndpoints.class);
                    assertThat(context).doesNotHaveBean("pulseOpsEndpointSecurityFilter");
                    assertThat(context).doesNotHaveBean("pulseOpsChaosFilter");
                    assertThat(context).doesNotHaveBean("pulseOpsActuatorSecurityFilter");
                });
    }

    @Test
    void customManagementBasePathConfiguresActuatorSecurityFilter() throws Exception {
        discoveredAutoConfiguration
                .withPropertyValues(
                        "management.endpoints.web.base-path=/manage",
                        "pulseops.security.actuator-token=secret-token")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    @SuppressWarnings("unchecked")
                    FilterRegistrationBean<jakarta.servlet.Filter> bean =
                            context.getBean("pulseOpsActuatorSecurityFilter", FilterRegistrationBean.class);
                    FilterChain allowChain = (req, res) -> {};

                    MockHttpServletRequest metricsReq = new MockHttpServletRequest("GET", "/manage/metrics");
                    metricsReq.setServletPath("/manage/metrics");
                    MockHttpServletResponse metricsRes = new MockHttpServletResponse();
                    bean.getFilter().doFilter(metricsReq, metricsRes, allowChain);
                    assertThat(metricsRes.getStatus()).isEqualTo(401);

                    MockHttpServletRequest healthReq = new MockHttpServletRequest("GET", "/manage/health");
                    healthReq.setServletPath("/manage/health");
                    MockHttpServletResponse healthRes = new MockHttpServletResponse();
                    bean.getFilter().doFilter(healthReq, healthRes, allowChain);
                    assertThat(healthRes.getStatus()).isEqualTo(200);
                });
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class DiscoveryApplication {
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnablePulseOps
    static class EnableAndDiscoveryApplication {
    }

    @SpringBootConfiguration
    @EnableConfigurationProperties(PulseOpsProperties.class)
    static class PropertiesApplication {
    }

    @Configuration(proxyBeanMethods = false)
    static class HostApplicationConfiguration {
        @Bean
        String hostApplicationMarker() {
            return "available";
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class CustomChaosConfiguration {
        private static final PulseOpsChaosService CUSTOM_SERVICE = new PulseOpsChaosService();

        @Bean
        PulseOpsChaosService customPulseOpsChaosService() {
            return CUSTOM_SERVICE;
        }
    }
}
