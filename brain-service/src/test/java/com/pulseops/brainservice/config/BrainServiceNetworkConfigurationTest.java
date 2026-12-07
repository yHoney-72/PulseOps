package com.pulseops.brainservice.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.mock.env.MockEnvironment;

class BrainServiceNetworkConfigurationTest {

    @Test
    void bindsToLoopbackByDefaultAndSupportsExplicitNetworkConfiguration() throws IOException {
        var applicationConfig = new YamlPropertySourceLoader()
                .load("application", new FileSystemResource("src/main/resources/application.yaml"))
                .get(0);
        MockEnvironment environment = new MockEnvironment();
        environment.getPropertySources().addLast(applicationConfig);

        assertThat(environment.getProperty("server.address")).isEqualTo("127.0.0.1");
        assertThat(environment.getProperty("pulseops.security.api-key")).isBlank();
        assertThat(environment.getProperty("pulseops.security.operator-api-key")).isBlank();

        environment.getPropertySources().addFirst(new MapPropertySource(
                "deployment", Map.of("PULSEOPS_SERVER_ADDRESS", "192.0.2.10")));

        assertThat(environment.getProperty("server.address")).isEqualTo("192.0.2.10");
    }
}
