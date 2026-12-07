package com.pulseops.mcp_server.tools;

import com.pulseops.mcp_server.config.PulseOpsServicesProperties;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DockerCliContainerOperationsTest {
    @Test
    void allowsConfiguredContainerNamesAndMappedServiceNames() {
        PulseOpsServicesProperties properties = new PulseOpsServicesProperties(
                Map.of("payment-service", "http://payment"),
                new PulseOpsServicesProperties.Metrics(Set.of()),
                Map.of("payment-service", "pulseops-payment"),
                new PulseOpsServicesProperties.Logs(true, 50, 100, Duration.ofSeconds(2)),
                new PulseOpsServicesProperties.Restart(true, false, Duration.ofSeconds(2),
                        Set.of("payment-service")),
                "..");
        DockerCliContainerOperations operations = new DockerCliContainerOperations(properties);

        assertTrue(operations.isAllowedContainer("pulseops-payment"));
        assertTrue(operations.isAllowedContainer("payment-service"));
        assertTrue(operations.isAllowedContainer("  pulseops-payment  "));
        assertFalse(operations.isAllowedContainer("pulseops-payment;id"));
        assertFalse(operations.isAllowedContainer("unconfigured-service"));
    }

    @Test
    void doesNotAllowContainerNamesOutsideConfiguredContainerAllowlist() {
        PulseOpsServicesProperties properties = new PulseOpsServicesProperties(
                Map.of(),
                new PulseOpsServicesProperties.Metrics(Set.of()),
                Map.of(),
                new PulseOpsServicesProperties.Logs(true, 50, 100, Duration.ofSeconds(2)),
                new PulseOpsServicesProperties.Restart(true, false, Duration.ofSeconds(2), Set.of()),
                "..");
        DockerCliContainerOperations operations = new DockerCliContainerOperations(properties);

        assertFalse(operations.isAllowedContainer("registered-container_1"));
        assertFalse(operations.isAllowedContainer("registered-container;id"));
    }

    @Test
    void preservesDockerCliErrorOutputOnNonzeroExit() {
        PulseOpsServicesProperties properties = new PulseOpsServicesProperties(
                Map.of(), new PulseOpsServicesProperties.Metrics(Set.of()), Map.of(),
                new PulseOpsServicesProperties.Logs(true, 50, 100, Duration.ofSeconds(2)),
                new PulseOpsServicesProperties.Restart(true, false, Duration.ofSeconds(2), Set.of()),
                "..");
        DockerCliContainerOperations operations = new DockerCliContainerOperations(properties);

        String result = operations.run(
                List.of("/bin/sh", "-c", "echo 'permission denied by Docker daemon' >&2; exit 17"),
                Duration.ofSeconds(2));

        assertTrue(result.contains("exit code 17"));
        assertTrue(result.contains("permission denied by Docker daemon"));
    }
}
