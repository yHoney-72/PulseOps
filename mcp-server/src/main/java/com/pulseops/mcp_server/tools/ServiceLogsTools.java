package com.pulseops.mcp_server.tools;

import com.pulseops.mcp_server.config.PulseOpsServicesProperties;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;

@Component
public class ServiceLogsTools {
    private final PulseOpsServicesProperties properties;
    private final ContainerOperations containerOperations;

    public ServiceLogsTools(PulseOpsServicesProperties properties, ContainerOperations containerOperations) {
        this.properties = properties;
        this.containerOperations = containerOperations;
    }

    @Tool(description = "Retrieve recent logs for an approved PulseOps service. Docker access must be explicitly enabled.")
    public String getServiceLogs(
            @ToolParam(description = "Approved service name, for example payment-service") String serviceName,
            @ToolParam(description = "Number of recent lines; bounded by server configuration") Integer requestedLines) {
        if (properties.logs() == null || !properties.logs().enabled()) {
            return "Log access is disabled by server configuration";
        }
        String container = configuredContainer(serviceName);
        if (container == null) {
            return "Unknown or unconfigured service: " + serviceName;
        }
        int lines = requestedLines == null ? properties.logs().defaultLines() : requestedLines;
        if (lines < 1 || lines > properties.logs().maxLines()) {
            return "Requested log lines must be between 1 and " + properties.logs().maxLines();
        }
        return redact(containerOperations.recentLogs(container, lines, properties.logs().timeout()));
    }

    private String configuredContainer(String serviceName) {
        if (serviceName == null || properties.containers() == null) {
            return null;
        }
        return properties.containers().get(serviceName);
    }

    private String redact(String output) {
        return output.replaceAll("(?i)(authorization|password|token|api[-_]?key|secret)(\\s*[=:]\\s*)[^\\s,;]+",
                "$1$2[REDACTED]");
    }
}
