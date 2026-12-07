package com.pulseops.starter.config;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.function.Predicate;

public final class RuntimeEnvironment {
    private static final Path KUBERNETES_SECRETS = Path.of("/var/run/secrets/kubernetes.io");
    private static final Path DOCKER_MARKER = Path.of("/.dockerenv");
    private static final Path CONTAINERD_MARKER = Path.of("/run/.containerenv");

    private RuntimeEnvironment() {
    }

    public static String detectRuntimeType() {
        return detectRuntimeType(System.getenv(), Files::exists);
    }

    static String defaultServerUrl(String runtimeType) {
        if ("DOCKER".equalsIgnoreCase(runtimeType)) {
            return "http://host.docker.internal:8084";
        }
        return "http://127.0.0.1:8084";
    }

    static String detectRuntimeType(Map<String, String> environment, Predicate<Path> exists) {
        if (hasValue(environment, "KUBERNETES_SERVICE_HOST")
                || exists.test(KUBERNETES_SECRETS)) {
            return "KUBERNETES";
        }
        if (exists.test(DOCKER_MARKER) || exists.test(CONTAINERD_MARKER)) {
            return "DOCKER";
        }
        if (hasValue(environment, "INVOCATION_ID")) {
            return "SYSTEMD";
        }
        return "LOCAL_JVM";
    }

    public static String detectContainerName(String configuredName) {
        if (configuredName != null && !configuredName.isBlank()) {
            return configuredName.trim();
        }
        String hostname = System.getenv("HOSTNAME");
        if (hostname != null && !hostname.isBlank()) {
            return hostname.trim();
        }
        try {
            String containerId = Files.readString(Path.of("/proc/self/cgroup"));
            for (String line : containerId.split("\\R")) {
                String candidate = line.substring(line.lastIndexOf('/') + 1).trim();
                if (candidate.matches("[a-fA-F0-9]{12,64}")) {
                    return candidate;
                }
            }
        } catch (IOException ignored) {
            // Hostname and explicit configuration are the normal sources.
        }
        return "";
    }

    private static boolean hasValue(Map<String, String> environment, String name) {
        String value = environment.get(name);
        return value != null && !value.isBlank();
    }
}
