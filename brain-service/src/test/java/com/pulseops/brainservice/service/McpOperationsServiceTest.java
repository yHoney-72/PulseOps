package com.pulseops.brainservice.service;

import com.pulseops.brainservice.config.McpProperties;
import java.time.Duration;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

class McpOperationsServiceTest {
    @Test
    void disabledMcpDoesNotAttemptNetworkAccess() {
        McpProperties properties = new McpProperties();
        properties.setEnabled(false);

        assertEquals("MCP operations are disabled by server configuration",
                new McpOperationsService(properties).checkServiceHealth("eureka-server"));
    }

    @Test
    void unavailableMcpReturnsSafeFailureFastWithoutWaitingFullTimeout() {
        McpProperties properties = new McpProperties();
        properties.setEnabled(true);
        properties.setUrl("http://127.0.0.1:1");
        properties.setTimeout(Duration.ofSeconds(10));

        assertTimeoutPreemptively(Duration.ofSeconds(2), () ->
                assertEquals("MCP operation unavailable",
                        new McpOperationsService(properties)
                                .getServiceMetric("eureka-server", "jvm.memory.used")));
    }
}
