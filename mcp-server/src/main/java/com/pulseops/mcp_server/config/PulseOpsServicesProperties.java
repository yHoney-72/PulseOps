package com.pulseops.mcp_server.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;
import jakarta.validation.constraints.AssertTrue;

import java.time.Duration;
import java.util.Map;
import java.util.Set;

@ConfigurationProperties(prefix = "pulseops")
@Validated
public record PulseOpsServicesProperties(
        Map<String, String> services,
        Metrics metrics,
        Map<String, String> containers,
        Logs logs,
        Restart restart,
        String workspaceRoot
) {
    @AssertTrue(message = "pulseops container and restart services must be configured service names")
    public boolean serviceNamesAreConfigured() {
        Set<String> configuredServices = services == null ? Set.of() : services.keySet();
        boolean containersValid = containers == null || configuredServices.containsAll(containers.keySet());
        boolean restartsValid = restart == null || restart.allowedServices() == null
                || configuredServices.containsAll(restart.allowedServices());
        return containersValid && restartsValid;
    }

    @AssertTrue(message = "pulseops log and restart limits must be positive")
    public boolean limitsArePositive() {
        boolean logsValid = logs == null || (logs.defaultLines() > 0 && logs.maxLines() >= logs.defaultLines()
                && logs.timeout() != null && !logs.timeout().isNegative() && !logs.timeout().isZero());
        boolean restartValid = restart == null || (restart.timeout() != null
                && !restart.timeout().isNegative() && !restart.timeout().isZero());
        return logsValid && restartValid;
    }

    public record Metrics(Set<String> allowed) {}

    public record Logs(boolean enabled, int defaultLines, int maxLines, Duration timeout) {}

    public record Restart(boolean enabled, boolean dryRun, Duration timeout, Set<String> allowedServices) {}
}