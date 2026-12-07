package com.pulseops.mcp_server.tools;

import com.pulseops.mcp_server.config.PulseOpsServicesProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

@Component
public class DockerCliContainerOperations implements ContainerOperations {
    private static final Logger log = LoggerFactory.getLogger(DockerCliContainerOperations.class);
    private static final Pattern SAFE_CONTAINER_NAME = Pattern.compile("^[a-zA-Z0-9._-]+$");
    private final PulseOpsServicesProperties properties;
    private final Set<String> allowedContainers;

    public DockerCliContainerOperations(PulseOpsServicesProperties properties) {
        this.properties = properties;
        this.allowedContainers = properties.containers() == null
                ? Set.of()
                : properties.containers().values().stream()
                .filter(java.util.Objects::nonNull)
                .map(String::trim)
                .filter(name -> !name.isEmpty())
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    @Override
    public String recentLogs(String containerName, int lines, Duration timeout) {
        String resolvedContainer = resolveAllowedContainer(containerName);
        if (resolvedContainer == null) {
            return "Container operation rejected: invalid or unapproved container name";
        }
        return run(List.of("docker", "logs", "--tail", Integer.toString(lines), resolvedContainer), timeout);
    }

    @Override
    public String restart(String containerName, Duration timeout) {
        String resolvedContainer = resolveAllowedContainer(containerName);
        if (resolvedContainer == null) {
            return "Container operation rejected: invalid or unapproved container name";
        }
        return run(List.of("docker", "restart", "--time", "10", resolvedContainer), timeout);
    }

    boolean isAllowedContainer(String containerName) {
        return resolveAllowedContainer(containerName) != null;
    }

    private String resolveAllowedContainer(String nameOrService) {
        if (nameOrService == null) {
            log.warn("Rejected Docker operation for an invalid or unapproved container name");
            return null;
        }

        String normalizedName = nameOrService.trim();
        if (isSafeAllowedContainer(normalizedName)) {
            return normalizedName;
        }

        String configuredContainer = properties.containers() == null
                ? null
                : properties.containers().entrySet().stream()
                .filter(entry -> entry.getKey() != null
                        && entry.getKey().trim().equals(normalizedName))
                .map(java.util.Map.Entry::getValue)
                .filter(java.util.Objects::nonNull)
                .map(String::trim)
                .findFirst()
                .orElse(null);
        if (configuredContainer != null && isSafeAllowedContainer(configuredContainer)) {
            return configuredContainer;
        }

        log.warn("Rejected Docker operation for an invalid or unapproved container name");
        return null;
    }

    private boolean isSafeAllowedContainer(String containerName) {
        return containerName != null
                && SAFE_CONTAINER_NAME.matcher(containerName).matches()
                && allowedContainers.contains(containerName);
    }

    String run(List<String> command, Duration timeout) {
        Path outputFile = null;
        try {
            outputFile = Files.createTempFile("pulseops-docker-", ".log");
            Process process = new ProcessBuilder(new ArrayList<>(command))
                    .redirectErrorStream(true)
                    .redirectOutput(outputFile.toFile())
                    .start();
            if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                process.destroyForcibly();
                String output = readOutput(outputFile);
                if (!output.isBlank()) {
                    log.warn("Docker operation timed out: {}", output);
                    return "Container operation timed out: " + output;
                }
                return "Container operation timed out";
            }
            String output = readOutput(outputFile);
            if (process.exitValue() != 0) {
                String error = "Container operation failed with exit code "
                        + process.exitValue() + (output.isBlank() ? "" : ": " + output);
                log.warn("{}", error);
                return error;
            }
            return output.isBlank() ? "Container operation completed" : output;
        }
        catch (IOException exception) {
            log.warn("Docker CLI is unavailable or permission was denied", exception);
            return "Container operation unavailable: " + exception.getMessage();
        }
        catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return "Container operation interrupted";
        } finally {
            if (outputFile != null) {
                try {
                    Files.deleteIfExists(outputFile);
                } catch (IOException exception) {
                    log.debug("Could not remove temporary Docker output file", exception);
                }
            }
        }
    }

    private String readOutput(Path outputFile) throws IOException {
        return Files.readString(outputFile, StandardCharsets.UTF_8).trim();
    }
}
