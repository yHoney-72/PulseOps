package com.pulseops.brainservice.engine;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.pulseops.brainservice.dto.RemediationDecision;
import com.pulseops.brainservice.entity.IncidentEntity;
import com.pulseops.brainservice.entity.RegisteredServiceEntity;
import com.pulseops.brainservice.repository.IncidentRepository;
import com.pulseops.brainservice.repository.RegisteredServiceRepository;
import com.pulseops.brainservice.service.IncidentPersistenceService;
import com.pulseops.brainservice.service.McpOperationsService;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class RemediationExecutorServiceTest {

    @Test
    void liveHealingUsesOperatorCredentialInsteadOfConsumerCredential() throws Exception {
        try (MockWebServer target = new MockWebServer()) {
            target.enqueue(new MockResponse().setResponseCode(200)
                    .setBody("{\"action\":\"FLUSH_CACHE\"}"));
            target.start();

            RegisteredServiceRepository serviceRepository = mock(RegisteredServiceRepository.class);
            RegisteredServiceEntity service = service("payment-service", "DOCKER");
            service.setHealthUrl(target.url("/actuator/health").toString());
            when(serviceRepository.findById("payment-service")).thenReturn(Optional.of(service));
            RemediationExecutorService executor = new RemediationExecutorService(
                    mock(McpOperationsService.class),
                    mock(IncidentRepository.class),
                    serviceRepository,
                    new ObjectMapper());
            ReflectionTestUtils.setField(executor, "apiKey", "consumer-key");
            ReflectionTestUtils.setField(executor, "operatorApiKey", "operator-key");

            Boolean successful = ReflectionTestUtils.invokeMethod(
                    executor, "postLiveHealing", "payment-service", Map.of("action", "FLUSH_CACHE"));
            RecordedRequest request = target.takeRequest();

            assertEquals(Boolean.TRUE, successful);
            assertEquals("operator-key", request.getHeader("X-PulseOps-Operator-Key"));
            assertNull(request.getHeader("X-PulseOps-Key"));
        }
    }

    @Test
    void serverDryRunOverridesApprovedLiveDecision() {
        McpOperationsService mcpOperationsService = mock(McpOperationsService.class);
        RegisteredServiceRepository serviceRepository = mock(RegisteredServiceRepository.class);
        when(serviceRepository.findById("payment-service"))
                .thenReturn(Optional.of(service("payment-service", "DOCKER")));
        RemediationExecutorService executor = new RemediationExecutorService(
                mcpOperationsService, mock(IncidentRepository.class),
                serviceRepository, new ObjectMapper());
        ReflectionTestUtils.setField(executor, "allowedServices", "payment-service");

        assertTrue(executor.executeRemediation(restartDecision("payment-service")));
        verifyNoInteractions(mcpOperationsService);
    }

    @Test
    void serverAllowlistDeniesCallerApprovedAction() {
        McpOperationsService mcpOperationsService = mock(McpOperationsService.class);
        RegisteredServiceRepository serviceRepository = mock(RegisteredServiceRepository.class);
        when(serviceRepository.findById("payment-service"))
                .thenReturn(Optional.of(service("payment-service", "DOCKER")));
        RemediationExecutorService executor = new RemediationExecutorService(
                mcpOperationsService, mock(IncidentRepository.class),
                serviceRepository, new ObjectMapper());
        ReflectionTestUtils.setField(executor, "dryRun", false);
        ReflectionTestUtils.setField(executor, "allowedServices", "another-service");

        assertFalse(executor.executeRemediation(restartDecision("payment-service")));
        verifyNoInteractions(mcpOperationsService);
    }

    @Test
    void approvalRequiredPersistsPendingActionForNonCodeRemediation() {
        IncidentRepository incidentRepository = mock(IncidentRepository.class);
        RegisteredServiceRepository serviceRepository = mock(RegisteredServiceRepository.class);
        IncidentRegistry registry = new IncidentRegistry();
        String incidentId = registry.registerIncident(
                "payment-service", IncidentRegistry.Severity.CRITICAL, "Health check failed");
        IncidentEntity incident = new IncidentEntity(
                incidentId, "payment-service", "CRITICAL", "INVESTIGATING", Instant.now());
        RegisteredServiceEntity service = new RegisteredServiceEntity();
        service.setServiceName("payment-service");
        service.setApprovalRequired(true);

        when(incidentRepository.findByIncidentId(incidentId)).thenReturn(Optional.of(incident));
        when(serviceRepository.findById("payment-service")).thenReturn(Optional.of(service));

        ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
        RemediationExecutorService executor = new RemediationExecutorService(
                mock(McpOperationsService.class),
                incidentRepository,
                serviceRepository,
                objectMapper);
        ReflectionTestUtils.setField(executor, "incidentRegistry", registry);

        boolean executed = executor.executeRemediation(new RemediationDecision(
                "payment-service",
                RemediationDecision.ActionType.RESTART_SERVICE,
                false,
                false,
                "Co-Pilot approval required"));

        assertFalse(executed);
        assertEquals("AWAITING_APPROVAL", incident.getStatus());
        assertEquals("RESTART_SERVICE", incident.getPendingAction());
        org.junit.jupiter.api.Assertions.assertTrue(incident.isAwaitingApproval());
        JsonNode response = objectMapper.valueToTree(incident);
        assertEquals(true, response.path("awaitingApproval").asBoolean());
        assertEquals("RESTART_SERVICE", response.path("pendingAction").asText());
        verify(incidentRepository).save(incident);
    }

    @Test
    void approvedDecisionDoesNotReturnToApprovalQueue() {
        IncidentRepository incidentRepository = mock(IncidentRepository.class);
        RegisteredServiceRepository serviceRepository = mock(RegisteredServiceRepository.class);
        IncidentRegistry registry = new IncidentRegistry();
        String incidentId = registry.registerIncident(
                "payment-service", IncidentRegistry.Severity.CRITICAL, "Health check failed");
        IncidentEntity incident = new IncidentEntity(
                incidentId, "payment-service", "CRITICAL", "APPROVING", Instant.now());
        RegisteredServiceEntity service = new RegisteredServiceEntity();
        service.setServiceName("payment-service");
        service.setApprovalRequired(true);

        when(incidentRepository.findByIncidentId(incidentId)).thenReturn(Optional.of(incident));
        when(serviceRepository.findById("payment-service")).thenReturn(Optional.of(service));

        RemediationExecutorService executor = new RemediationExecutorService(
                mock(McpOperationsService.class),
                incidentRepository,
                serviceRepository,
                new ObjectMapper());
        ReflectionTestUtils.setField(executor, "incidentRegistry", registry);

        boolean executed = executor.executeRemediation(new RemediationDecision(
                "payment-service",
                RemediationDecision.ActionType.SCALE_UP,
                true,
                false,
                "Approved by Co-Pilot"));

        assertFalse(executed);
        assertEquals("APPROVING", incident.getStatus());
        assertFalse(incident.isAwaitingApproval());
    }

    @Test
    void rejectedDockerRestartIsReportedAsFailure() {
        IncidentRepository incidentRepository = mock(IncidentRepository.class);
        RegisteredServiceRepository serviceRepository = mock(RegisteredServiceRepository.class);
        McpOperationsService mcpOperationsService = mock(McpOperationsService.class);
        RegisteredServiceEntity service = new RegisteredServiceEntity();
        service.setServiceName("payment-service");
        service.setRuntimeType("DOCKER");
        when(serviceRepository.findById("payment-service")).thenReturn(Optional.of(service));
        when(mcpOperationsService.restartService("payment-service", "payment-service"))
                .thenReturn("Container operation rejected: invalid or unapproved container name");

        RemediationExecutorService executor = new RemediationExecutorService(
                mcpOperationsService,
                incidentRepository,
                serviceRepository,
                new ObjectMapper());
        enableLiveRemediation(executor);

        boolean executed = executor.executeRemediation(new RemediationDecision(
                "payment-service",
                RemediationDecision.ActionType.RESTART_SERVICE,
                true,
                false,
                "Service is down"));

        assertFalse(executed);
    }

    @Test
    void dockerRestartUsesRegisteredContainerName() {
        IncidentRepository incidentRepository = mock(IncidentRepository.class);
        RegisteredServiceRepository serviceRepository = mock(RegisteredServiceRepository.class);
        McpOperationsService mcpOperationsService = mock(McpOperationsService.class);
        RegisteredServiceEntity service = service("payment-service", "DOCKER");
        service.setContainerName("registered-payment-container");
        when(serviceRepository.findById("payment-service")).thenReturn(Optional.of(service));
        when(mcpOperationsService.restartService(
                "payment-service", "registered-payment-container")).thenReturn("restarted");

        RemediationExecutorService executor = new RemediationExecutorService(
                mcpOperationsService, incidentRepository, serviceRepository, new ObjectMapper());
        enableLiveRemediation(executor);

        assertTrue(executor.executeRemediation(restartDecision("payment-service")));
        verify(mcpOperationsService).restartService(
                "payment-service", "registered-payment-container");
    }

    @Test
    void dockerRestartFallsBackToRegisteredHostnameThenServiceName() {
        IncidentRepository incidentRepository = mock(IncidentRepository.class);
        RegisteredServiceRepository serviceRepository = mock(RegisteredServiceRepository.class);
        McpOperationsService mcpOperationsService = mock(McpOperationsService.class);
        RegisteredServiceEntity service = service("payment-service", "DOCKER");
        service.setHostIp("10.0.0.8");
        service.setHost("payment-pod");
        when(serviceRepository.findById("payment-service")).thenReturn(Optional.of(service));
        when(mcpOperationsService.restartService("payment-service", "payment-pod"))
                .thenReturn("restarted");

        RemediationExecutorService executor = new RemediationExecutorService(
                mcpOperationsService, incidentRepository, serviceRepository, new ObjectMapper());
        enableLiveRemediation(executor);

        assertTrue(executor.executeRemediation(restartDecision("payment-service")));
        verify(mcpOperationsService).restartService("payment-service", "payment-pod");
    }

    @Test
    void kubernetesRestartUsesConfiguredDeploymentName() {
        AtomicReference<List<String>> command = new AtomicReference<>();
        RegisteredServiceRepository serviceRepository = mock(RegisteredServiceRepository.class);
        RegisteredServiceEntity service = service("payment-service", "KUBERNETES");
        service.setContainerName("payment-deployment");
        when(serviceRepository.findById("payment-service")).thenReturn(Optional.of(service));
        RemediationExecutorService executor = new RemediationExecutorService(
                mock(McpOperationsService.class), mock(IncidentRepository.class),
                serviceRepository, new ObjectMapper(),
                (arguments, directory) -> {
                    command.set(arguments);
                    return new RemediationExecutorService.RestartResult(true, "rollout started");
                });
        enableLiveRemediation(executor);

        assertTrue(executor.executeRemediation(restartDecision("payment-service")));
        assertEquals(List.of(
                "kubectl", "rollout", "restart", "deployment/payment-deployment"), command.get());
    }

    @Test
    void systemdRestartUsesServiceNameAsAnArgument() {
        AtomicReference<List<String>> command = new AtomicReference<>();
        RegisteredServiceRepository serviceRepository = mock(RegisteredServiceRepository.class);
        when(serviceRepository.findById("payment-service"))
                .thenReturn(Optional.of(service("payment-service", "SYSTEMD")));
        RemediationExecutorService executor = new RemediationExecutorService(
                mock(McpOperationsService.class), mock(IncidentRepository.class),
                serviceRepository, new ObjectMapper(),
                (arguments, directory) -> {
                    command.set(arguments);
                    return new RemediationExecutorService.RestartResult(true, "restarted");
                });
        enableLiveRemediation(executor);

        assertTrue(executor.executeRemediation(restartDecision("payment-service")));
        assertEquals(List.of("systemctl", "restart", "payment-service"), command.get());
    }

    @Test
    void webhookRestartRejectsUntrustedOrNonTlsDestination() throws Exception {
        try (MockWebServer webhook = new MockWebServer()) {
            webhook.start();
            RegisteredServiceRepository serviceRepository = mock(RegisteredServiceRepository.class);
            RegisteredServiceEntity service = service("payment-service", "SYSTEMD");
            service.setRestartWebhookUrl(webhook.url("/restart").toString());
            service.setRestartCommand("systemctl restart payment");
            when(serviceRepository.findById("payment-service")).thenReturn(Optional.of(service));
            RemediationExecutorService executor = new RemediationExecutorService(
                    mock(McpOperationsService.class), mock(IncidentRepository.class),
                    serviceRepository, new ObjectMapper(),
                    (arguments, directory) -> {
                        throw new AssertionError("Configured command must be lower priority than webhook");
                    });
            enableLiveRemediation(executor);

            assertFalse(executor.executeRemediation(restartDecision("payment-service")));
            assertEquals(0, webhook.getRequestCount());
        }
    }

    @Test
    void registeredRestartCommandIsNeverEvaluatedAsShellInput() {
        AtomicReference<List<String>> command = new AtomicReference<>();
        RegisteredServiceRepository serviceRepository = mock(RegisteredServiceRepository.class);
        RegisteredServiceEntity service = service("payment-service", "SYSTEMD");
        service.setRestartCommand("touch /tmp/pulseops-untrusted-command");
        when(serviceRepository.findById("payment-service")).thenReturn(Optional.of(service));
        RemediationExecutorService executor = new RemediationExecutorService(
                mock(McpOperationsService.class), mock(IncidentRepository.class),
                serviceRepository, new ObjectMapper(),
                (arguments, directory) -> {
                    command.set(arguments);
                    return new RemediationExecutorService.RestartResult(true, "command completed");
                });
        enableLiveRemediation(executor);

        assertTrue(executor.executeRemediation(restartDecision("payment-service")));
        assertEquals(List.of("systemctl", "restart", "payment-service"), command.get());
    }

    @Test
    void localJvmRestartFailsClosedInsteadOfExecutingRegisteredLaunchCommand() throws Exception {
        Path workingDirectory = Files.createTempDirectory("pulseops-local-jvm-test");
        try {
            RegisteredServiceEntity service = service("payment-service", "LOCAL_JVM");
            service.setWorkingDir(workingDirectory.toString());
            service.setLaunchCommand("exit 1");
            RegisteredServiceRepository serviceRepository = mock(RegisteredServiceRepository.class);
            when(serviceRepository.findById("payment-service")).thenReturn(Optional.of(service));
            AtomicReference<List<String>> externalCommand = new AtomicReference<>();
            RemediationExecutorService executor = new RemediationExecutorService(
                    mock(McpOperationsService.class), mock(IncidentRepository.class),
                    serviceRepository, new ObjectMapper(),
                    (arguments, directory) -> {
                        externalCommand.set(arguments);
                        return new RemediationExecutorService.RestartResult(true, "unexpected");
                    });
            enableLiveRemediation(executor);

            assertFalse(executor.executeRemediation(restartDecision("payment-service")));
            assertEquals(null, externalCommand.get());
        } finally {
            Files.deleteIfExists(workingDirectory);
        }
    }

    @Test
    void missingSystemdUnitDoesNotFallBackToRegisteredLaunchCommand() throws Exception {
        Path workingDirectory = Files.createTempDirectory("pulseops-systemd-fallback-test");
        try {
            RegisteredServiceRepository serviceRepository = mock(RegisteredServiceRepository.class);
            RegisteredServiceEntity service = service("payment-service", "SYSTEMD");
            service.setWorkingDir(workingDirectory.toString());
            service.setLaunchCommand("exec sleep 10");
            when(serviceRepository.findById("payment-service")).thenReturn(Optional.of(service));
            AtomicReference<List<String>> systemdCommand = new AtomicReference<>();
            RemediationExecutorService executor = new RemediationExecutorService(
                    mock(McpOperationsService.class), mock(IncidentRepository.class),
                    serviceRepository, new ObjectMapper(),
                    (arguments, directory) -> {
                        systemdCommand.set(arguments);
                        return new RemediationExecutorService.RestartResult(
                                false, "Restart command exited with code 5: Unit payment-service.service could not be found");
                    });
            enableLiveRemediation(executor);

            assertFalse(executor.executeRemediation(restartDecision("payment-service")));
            assertEquals(List.of("systemctl", "restart", "payment-service"), systemdCommand.get());
        } finally {
            Files.deleteIfExists(workingDirectory);
        }
    }

    @Test
    void approvedCodeFixFailsClosedWithDisabledUnsandboxedExecutionWhenDryRunFalse() {
        McpOperationsService mcpOperationsService = mock(McpOperationsService.class);
        IncidentRepository incidentRepository = mock(IncidentRepository.class);
        RegisteredServiceRepository serviceRepository = mock(RegisteredServiceRepository.class);
        IncidentPersistenceService persistenceService = mock(IncidentPersistenceService.class);
        IncidentRegistry registry = new IncidentRegistry();
        String incidentId = registry.registerIncident(
                "order-service", IncidentRegistry.Severity.HIGH, "NullPointerException");

        IncidentEntity incident = new IncidentEntity(
                incidentId, "order-service", "HIGH", "AWAITING_APPROVAL", Instant.now());
        incident.setAwaitingApproval(true);
        incident.setPendingAction("CODE_FIX");
        incident.setOriginalSnippet("return reference.trim();");
        incident.setPatchedSnippet("return reference == null ? \"\" : reference.trim();");

        RegisteredServiceEntity service = service("order-service", "SYSTEMD");
        service.setAutoHealEnabled(true);
        service.setApprovalRequired(true);

        when(incidentRepository.findByIncidentIdAndAwaitingApprovalTrue(incidentId))
                .thenReturn(Optional.of(incident));
        when(serviceRepository.findById("order-service")).thenReturn(Optional.of(service));

        AtomicReference<List<String>> executedCommand = new AtomicReference<>();
        RemediationExecutorService executor = new RemediationExecutorService(
                mcpOperationsService,
                incidentRepository,
                serviceRepository,
                new ObjectMapper(),
                (arguments, directory) -> {
                    executedCommand.set(arguments);
                    return new RemediationExecutorService.RestartResult(true, "unexpected");
                });
        ReflectionTestUtils.setField(executor, "dryRun", false);
        ReflectionTestUtils.setField(executor, "allowedServices", "order-service");
        ReflectionTestUtils.setField(executor, "incidentRegistry", registry);
        ReflectionTestUtils.setField(executor, "persistenceService", persistenceService);

        boolean approved = executor.approveIncident(incidentId);

        assertFalse(approved);
        assertFalse(incident.isAwaitingApproval());
        assertEquals("DISABLED_UNSANDBOXED_EXECUTION", incident.getTestVerificationStatus());
        assertEquals("APPROVAL_EXECUTION_FAILED", incident.getStatus());
        assertTrue(registry.getActiveIncident("order-service").isEmpty());
        assertNull(executedCommand.get());
        verifyNoInteractions(mcpOperationsService);
        verify(persistenceService).recordLifecycleEvent(
                incidentId, "APPROVAL_EXECUTION_FAILED", "SYSTEM",
                "Approved code fix failed verification or pull request creation");
    }

    private RegisteredServiceEntity service(String serviceName, String runtimeType) {
        RegisteredServiceEntity service = new RegisteredServiceEntity();
        service.setServiceName(serviceName);
        service.setRuntimeType(runtimeType);
        return service;
    }

    private RemediationDecision restartDecision(String serviceName) {
        return new RemediationDecision(
                serviceName,
                RemediationDecision.ActionType.RESTART_SERVICE,
                true,
                false,
                "Service is down");
    }

    private void enableLiveRemediation(RemediationExecutorService executor) {
        ReflectionTestUtils.setField(executor, "dryRun", false);
        ReflectionTestUtils.setField(executor, "allowedServices", "payment-service");
    }
}
