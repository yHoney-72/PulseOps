package com.pulseops.mcp_server.tools;

import com.pulseops.mcp_server.config.PulseOpsServicesProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

public @Component
class ServiceRestartTools {
    private static final Logger log = LoggerFactory.getLogger(ServiceRestartTools.class);
    private final PulseOpsServicesProperties properties;
    private final ContainerOperations containerOperations;

    public ServiceRestartTools(PulseOpsServicesProperties properties, ContainerOperations containerOperations) {
        this.properties = properties;
        this.containerOperations = containerOperations;
    }

    @Tool(description = "Validate or explicitly request a restart of an approved PulseOps service. Dry-run is the default.")
    public String restartService(
            @ToolParam(description = "Approved service name") String serviceName,
            @ToolParam(description = "Must be true to request an actual restart; false performs validation only") boolean execute,
            @ToolParam(description = "Registered container name; must exactly match the configured container for this service",
                    required = false) String containerName) {
        PulseOpsServicesProperties.Restart restart = properties.restart();
        if ("mcp-server".equals(serviceName)) {
            return "Restarting the MCP server is not permitted";
        }
        if (serviceName == null || restart == null
                || properties.services() == null || !properties.services().containsKey(serviceName)
                || restart.allowedServices() == null || !restart.allowedServices().contains(serviceName)) {
            return "Service is not approved for restart: " + serviceName;
        }
        String container = properties.containers() == null
                ? null : properties.containers().get(serviceName);
        if (container == null || container.isBlank()) {
            return "Service is not approved for restart: " + serviceName;
        }
        container = container.trim();
        if (containerName != null && !containerName.isBlank()
                && !container.equals(containerName.trim())) {
            return "Registered container is not approved for restart: " + serviceName;
        }
        if (container.toLowerCase().contains("mcp")) {
            return "Restarting the MCP server is not permitted";
        }
        log.warn("Restart request for service={} execute={} dryRun={}", serviceName, execute, restart.dryRun());
        if (!execute || restart.dryRun()) {
            return "Dry-run: restart validated for " + serviceName;
        }
        if (!restart.enabled()) {
            return "Restart execution is disabled by server configuration";
        }
        return containerOperations.restart(container, restart.timeout());
    }

    public String restartService(String serviceName, boolean execute) {
        return restartService(serviceName, execute, null);
    }
}
