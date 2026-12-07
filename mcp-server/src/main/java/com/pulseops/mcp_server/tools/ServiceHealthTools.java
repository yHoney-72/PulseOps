package com.pulseops.mcp_server.tools;

import com.pulseops.mcp_server.config.PulseOpsServicesProperties;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
public class ServiceHealthTools {
    private final RestClient restClient;
    private final PulseOpsServicesProperties properties;

    public ServiceHealthTools(RestClient.Builder builder, PulseOpsServicesProperties properties) {
        this.restClient = builder.build();
        this.properties = properties;
    }

    @Tool(description = "Check the health status of an allowed PulseOps service")
    public String checkServiceHealth(@ToolParam(description = "Service name, for example payment-service") String serviceName) {
        String baseUrl = serviceName == null || properties.services() == null
                ? null : properties.services().get(serviceName);
        if (baseUrl == null || baseUrl.isBlank()) {
            return "Unknown or unconfigured service: " + serviceName;
        }
        try {
            return restClient.get().uri(baseUrl + "/actuator/health").retrieve().body(String.class);
        } catch (Exception exception) {
            return "Health check failed for " + serviceName + ": " + exception.getMessage();
        }
    }
}