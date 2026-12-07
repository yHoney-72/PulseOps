package com.pulseops.mcp_server.tools;

import com.pulseops.mcp_server.config.PulseOpsServicesProperties;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.time.Duration;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class ServiceOperationsToolsTest {
    private final ContainerOperations containers = mock(ContainerOperations.class);
    private final PulseOpsServicesProperties properties = new PulseOpsServicesProperties(
            Map.of("payment-service", "http://payment"),
            new PulseOpsServicesProperties.Metrics(Set.of("jvm.memory.used")),
            Map.of("payment-service", "pulseops-payment"),
            new PulseOpsServicesProperties.Logs(true, 50, 100, Duration.ofSeconds(2)),
            new PulseOpsServicesProperties.Restart(true, true, Duration.ofSeconds(2),
                    Set.of("payment-service")),
            "..");

    @Test
    void restartToolPublishesContainerNameArgumentExpectedByBrainService() throws Exception {
        Method restartMethod = ServiceRestartTools.class.getMethod(
            "restartService", String.class, boolean.class, String.class);

        assertEquals("containerName", restartMethod.getParameters()[2].getName());
    }

    @Test
    void logsUseConfiguredLineLimit() {
        when(containers.recentLogs("pulseops-payment", 25, Duration.ofSeconds(2)))
                .thenReturn("safe log");

        assertEquals("safe log", new ServiceLogsTools(properties, containers)
                .getServiceLogs("payment-service", 25));
    }

    @Test
    void logsRejectUnknownServiceAndExcessiveLines() {
        ServiceLogsTools tools = new ServiceLogsTools(properties, containers);

        assertEquals("Unknown or unconfigured service: unknown",
                tools.getServiceLogs("unknown", 10));
        assertEquals("Requested log lines must be between 1 and 100",
                tools.getServiceLogs("payment-service", 101));
        verifyNoInteractions(containers);
    }

    @Test
    void restartDefaultsToDryRunAndDoesNotInvokeContainer() {
        ServiceRestartTools tools = new ServiceRestartTools(properties, containers);

        assertEquals("Dry-run: restart validated for payment-service",
                tools.restartService("payment-service", true));
        verifyNoInteractions(containers);
    }

    @Test
    void restartUsesMappedContainerNameWhenExecutionIsEnabled() {
        PulseOpsServicesProperties liveRestartProperties = new PulseOpsServicesProperties(
                properties.services(),
                properties.metrics(),
                properties.containers(),
                properties.logs(),
                new PulseOpsServicesProperties.Restart(true, false, Duration.ofSeconds(2),
                        Set.of("payment-service")),
                properties.workspaceRoot());
        when(containers.restart("pulseops-payment", Duration.ofSeconds(2)))
                .thenReturn("pulseops-payment");

        assertEquals("pulseops-payment",
                new ServiceRestartTools(liveRestartProperties, containers)
                        .restartService("payment-service", true));
        verify(containers).restart(eq("pulseops-payment"), eq(Duration.ofSeconds(2)));
    }

    @Test
    void restartAcceptsRegisteredContainerOnlyWhenItMatchesTheConfiguredAllowlist() {
        PulseOpsServicesProperties liveRestartProperties = new PulseOpsServicesProperties(
                properties.services(),
                properties.metrics(),
                properties.containers(),
                properties.logs(),
                new PulseOpsServicesProperties.Restart(true, false, Duration.ofSeconds(2),
                        Set.of("payment-service")),
                properties.workspaceRoot());
        when(containers.restart("pulseops-payment", Duration.ofSeconds(2)))
                .thenReturn("container restarted");

        assertEquals("container restarted",
                new ServiceRestartTools(liveRestartProperties, containers)
                        .restartService("payment-service", true, "pulseops-payment"));
        verify(containers).restart("pulseops-payment", Duration.ofSeconds(2));
    }

    @Test
    void restartRejectsUnregisteredServiceAndContainerOutsideAllowlist() {
        PulseOpsServicesProperties liveRestartProperties = new PulseOpsServicesProperties(
                properties.services(),
                properties.metrics(),
                properties.containers(),
                properties.logs(),
                new PulseOpsServicesProperties.Restart(true, false, Duration.ofSeconds(2),
                        Set.of("payment-service")),
                properties.workspaceRoot());
        ServiceRestartTools tools = new ServiceRestartTools(liveRestartProperties, containers);

        assertEquals("Service is not approved for restart: new-project",
                tools.restartService("new-project", true, "unlisted-container"));
        assertEquals("Registered container is not approved for restart: payment-service",
                tools.restartService("payment-service", true, "unlisted-container"));
        verifyNoInteractions(containers);
    }

    @Test
    void restartRejectsUnapprovedAndMcpService() {
        ServiceRestartTools tools = new ServiceRestartTools(properties, containers);

        assertEquals("Service is not approved for restart: unknown",
                tools.restartService("unknown", true));
        assertEquals("Restarting the MCP server is not permitted",
                tools.restartService("mcp-server", true));
    }
}
