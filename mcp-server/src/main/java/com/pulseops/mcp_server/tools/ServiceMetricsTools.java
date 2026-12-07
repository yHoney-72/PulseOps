package com.pulseops.mcp_server.tools;

import com.pulseops.mcp_server.config.PulseOpsServicesProperties;
import org.springframework.http.HttpHeaders;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
public class ServiceMetricsTools {
    private final RestClient restClient;
    private final PulseOpsServicesProperties properties;
    private final String actuatorToken;
    private final String eurekaUsername;
    private final String eurekaPassword;

    public ServiceMetricsTools(RestClient.Builder builder,
                               PulseOpsServicesProperties properties,
                               @Value("${pulseops.security.actuator-token:}") String actuatorToken,
                               @Value("${pulseops.eureka.security.username:pulseops-eureka}")
                               String eurekaUsername,
                               @Value("${pulseops.eureka.security.password:}") String eurekaPassword) {
        this.restClient = builder.build();
        this.properties = properties;
        this.actuatorToken = actuatorToken == null ? "" : actuatorToken;
        this.eurekaUsername = eurekaUsername == null ? "" : eurekaUsername;
        this.eurekaPassword = eurekaPassword == null ? "" : eurekaPassword;
    }

    @Tool(description = "Read an allowed operational metric from a PulseOps service")
    public String getServiceMetric(
            @ToolParam(description = "Configured service name, for example eureka-server") String serviceName,
            @ToolParam(description = "Allowed metric name, for example jvm.memory.used") String metricName) {
        String baseUrl = serviceName == null || properties.services() == null
                ? null : properties.services().get(serviceName);
        if (baseUrl == null || baseUrl.isBlank()) {
            return "Unknown or unconfigured service: " + serviceName;
        }
        if (metricName == null || properties.metrics() == null || properties.metrics().allowed() == null
                || !properties.metrics().allowed().contains(metricName)) {
            return "Metric is not allowed: " + metricName;
        }
        boolean eureka = "eureka-server".equals(serviceName);
        if (eureka && (eurekaUsername.isBlank() || eurekaPassword.isBlank())) {
            return "Eureka credentials are not configured";
        }
        try {
            var request = restClient.get().uri(baseUrl + "/actuator/metrics/" + metricName);
            if (eureka) {
                request.headers(headers -> headers.setBasicAuth(eurekaUsername, eurekaPassword));
            } else {
                request.header(HttpHeaders.AUTHORIZATION, "Bearer " + actuatorToken);
            }
            return request.retrieve().body(String.class);
        } catch (Exception exception) {
            return "Metric query failed for " + serviceName + ": " + exception.getMessage();
        }
    }
}