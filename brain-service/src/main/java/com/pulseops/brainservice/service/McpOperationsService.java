package com.pulseops.brainservice.service;

import com.pulseops.brainservice.config.McpProperties;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientSseClientTransport;
import io.modelcontextprotocol.spec.McpSchema;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;

import java.net.http.HttpClient;
import java.util.Map;

@Service
public class McpOperationsService {
    private static final Logger log = LoggerFactory.getLogger(McpOperationsService.class);
    private final McpProperties properties;

    @Value("${pulseops.security.operator-api-key:}")
    private String apiKey = "";

    public McpOperationsService(McpProperties properties) {
        this.properties = properties;
    }

    public boolean isEnabled() {
        return properties.isEnabled();
    }

    public String checkServiceHealth(String serviceName) {
        return call("checkServiceHealth", Map.of("serviceName", serviceName));
    }

    public String getServiceMetric(String serviceName, String metricName) {
        return call("getServiceMetric", Map.of("serviceName", serviceName, "metricName", metricName));
    }
    public String getServiceLogs(String serviceName, int tailLines) {
        return call("getServiceLogs", Map.of("serviceName", serviceName, "tailLines", tailLines));
    }
    public String restartService(String serviceName) {
        log.info("⚡ [McpOperations] Dispatching restart tool call for service '{}' to MCP server...", serviceName);
        return call("restartService", Map.of("serviceName", serviceName, "execute", true));
    }
    public String restartService(String serviceName, String containerName) {
        log.info("⚡ [McpOperations] Dispatching registered container restart for service '{}'", serviceName);
        return call("restartService", Map.of(
                "serviceName", serviceName,
                "execute", true,
                "containerName", containerName));
    }
    public String readSource(String serviceName, String className, int lineNumber) {
        return call("readSourceByClass",
                Map.of("serviceName", serviceName, "className", className, "lineNumber", lineNumber));
    }
    private String call(String toolName, Map<String, Object> arguments) {
        if (!properties.isEnabled()) {
            return "MCP operations are disabled by server configuration";
        }
        try (McpSyncClient client = createClient()) {
            client.initialize();
            McpSchema.CallToolResult result = client.callTool(
                    new McpSchema.CallToolRequest(toolName, arguments));
            String toolOutput = result.content().stream()
                    .filter(McpSchema.TextContent.class::isInstance)
                    .map(McpSchema.TextContent.class::cast)
                    .map(McpSchema.TextContent::text)
                    .findFirst()
                    .orElse("MCP tool returned no text");
            if (Boolean.TRUE.equals(result.isError())) {
                log.warn("MCP tool {} reported an error: {}", toolName, toolOutput);
                return "MCP tool failed: " + toolOutput;
            }
            return toolOutput;
        }
        catch (Exception exception) {
            log.warn("MCP operation {} failed: {}", toolName, exception.getMessage());
            return "MCP operation unavailable";
        }
    }

    private McpSyncClient createClient() {
        HttpClient.Builder httpClient = HttpClient.newBuilder()
                .connectTimeout(properties.getTimeout());
        HttpClientSseClientTransport.Builder transportBuilder =
                HttpClientSseClientTransport.builder(properties.getUrl())
                        .clientBuilder(httpClient);
        if (apiKey != null && !apiKey.isBlank()) {
            transportBuilder.customizeRequest(request ->
                    request.header("X-PulseOps-Operator-Key", apiKey));
        }
        HttpClientSseClientTransport transport = transportBuilder.build();
        return McpClient.sync(transport)
                .requestTimeout(properties.getTimeout())
                .initializationTimeout(properties.getTimeout())
                .clientInfo(new McpSchema.Implementation("pulseops-brain-service", "1.0.0"))
                .build();
    }
}
