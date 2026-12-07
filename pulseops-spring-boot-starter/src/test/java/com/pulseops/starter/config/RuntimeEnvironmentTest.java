package com.pulseops.starter.config;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RuntimeEnvironmentTest {

    @Test
    void detectsKubernetesBeforeOtherRuntimeSignals() {
        assertEquals("KUBERNETES", RuntimeEnvironment.detectRuntimeType(
                Map.of("KUBERNETES_SERVICE_HOST", "10.0.0.1", "INVOCATION_ID", "unit"),
                path -> false));
        assertEquals("KUBERNETES", RuntimeEnvironment.detectRuntimeType(
                Map.of(), path -> path.equals(Path.of("/var/run/secrets/kubernetes.io"))));
    }

    @Test
    void detectsDockerSystemdAndLocalJvm() {
        assertEquals("DOCKER", RuntimeEnvironment.detectRuntimeType(
                Map.of(), path -> path.equals(Path.of("/.dockerenv"))));
        assertEquals("DOCKER", RuntimeEnvironment.detectRuntimeType(
                Map.of(), path -> path.equals(Path.of("/run/.containerenv"))));
        assertEquals("SYSTEMD", RuntimeEnvironment.detectRuntimeType(
                Map.of("INVOCATION_ID", "unit"), path -> false));
        assertEquals("LOCAL_JVM", RuntimeEnvironment.detectRuntimeType(Map.of(), path -> false));
    }

    @Test
    void selectsTheDefaultControlPlaneUrlForDockerAndLocalRuntimes() {
        assertEquals("http://host.docker.internal:8084",
                RuntimeEnvironment.defaultServerUrl("DOCKER"));
        assertEquals("http://127.0.0.1:8084",
                RuntimeEnvironment.defaultServerUrl("LOCAL_JVM"));
        assertEquals("http://127.0.0.1:8084",
                RuntimeEnvironment.defaultServerUrl("KUBERNETES"));
    }
}
