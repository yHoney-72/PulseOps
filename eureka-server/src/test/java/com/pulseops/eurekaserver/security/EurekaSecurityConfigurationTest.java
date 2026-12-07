package com.pulseops.eurekaserver.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.junit.jupiter.api.io.TempDir;

class EurekaSecurityConfigurationTest {

    private final EurekaSecurityConfiguration configuration =
            new EurekaSecurityConfiguration();

    @Test
    void unauthenticatedConfigurationIsLimitedToLoopback() {
        EurekaSecurityProperties properties = new EurekaSecurityProperties();

        assertThatNoException().isThrownBy(() ->
                configuration.validateEurekaSecurityConfiguration(properties, "127.0.0.1"));
        assertThatThrownBy(() ->
                configuration.validateEurekaSecurityConfiguration(properties, "0.0.0.0"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("loopback binding");
        assertThatThrownBy(() ->
                configuration.validateEurekaSecurityConfiguration(properties, ""))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("loopback binding");
    }

    @Test
    void enabledAuthenticationRequiresNonBlankCredentials() {
        EurekaSecurityProperties properties = new EurekaSecurityProperties();
        properties.setEnabled(true);

        assertThatThrownBy(() ->
                configuration.validateEurekaSecurityConfiguration(properties, "127.0.0.1"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("at least 32 characters");

        properties.setPassword("test-eureka-password-123456789012");
        assertThatNoException().isThrownBy(() ->
                configuration.validateEurekaSecurityConfiguration(properties, "0.0.0.0"));
    }

    @Test
    void mountedConfigTreeProvidesEurekaPassword(@TempDir Path secretDirectory)
            throws IOException {
        String password = "test-eureka-password-123456789012";
        Files.writeString(
                secretDirectory.resolve("eureka.password"), password);

        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withPropertyValues(
                        "spring.config.import=optional:configtree:"
                                + secretDirectory.toAbsolutePath() + "/")
                .withUserConfiguration(TestPropertiesConfiguration.class)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(EurekaSecurityProperties.class).getPassword())
                            .isEqualTo(password);
                });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(EurekaSecurityProperties.class)
    static class TestPropertiesConfiguration {
    }

}
