package com.pulseops.mcp_server;

import com.pulseops.mcp_server.tools.ServiceHealthTools;
import com.pulseops.mcp_server.tools.ServiceMetricsTools;
import com.pulseops.mcp_server.tools.ServiceLogsTools;
import com.pulseops.mcp_server.tools.ServiceRestartTools;
import com.pulseops.mcp_server.tools.CodeRemediationToolService;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class McpToolConfiguration {
    @Bean
    public ToolCallbackProvider pulseOpsToolProvider(ServiceHealthTools serviceHealthTools,
                                                     ServiceMetricsTools serviceMetricsTools,
                                                     ServiceLogsTools serviceLogsTools,
                                                     ServiceRestartTools serviceRestartTools,
                                                     CodeRemediationToolService codeRemediationToolService) {
        return MethodToolCallbackProvider.builder()
                .toolObjects(serviceHealthTools, serviceMetricsTools, serviceLogsTools,
                        serviceRestartTools, codeRemediationToolService)
                .build();
    }
}