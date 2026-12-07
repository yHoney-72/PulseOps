package com.pulseops.brainservice.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulseops.brainservice.dto.RemediationDecision;
import com.pulseops.brainservice.entity.IncidentEntity;
import com.pulseops.brainservice.entity.RegisteredServiceEntity;
import com.pulseops.brainservice.repository.IncidentRepository;
import com.pulseops.brainservice.repository.RegisteredServiceRepository;
import com.pulseops.brainservice.service.McpOperationsService;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class RemediationDryRunTest {

    @Test
    void dryRunDoesNotApplyAnApprovedCodeFix() {
        IncidentRepository incidentRepository = mock(IncidentRepository.class);
        RegisteredServiceRepository serviceRepository = mock(RegisteredServiceRepository.class);
        McpOperationsService mcp = mock(McpOperationsService.class);
        IncidentRegistry registry = new IncidentRegistry();
        String incidentId = registry.registerIncident(
                "orders-api", IncidentRegistry.Severity.HIGH, "Application error");
        IncidentEntity incident = new IncidentEntity(
                incidentId, "orders-api", "HIGH", "INVESTIGATING", Instant.now());
        incident.setPatchedSnippet("patched source");
        when(incidentRepository.findByIncidentId(incidentId)).thenReturn(Optional.of(incident));
        when(serviceRepository.findById("orders-api"))
                .thenReturn(Optional.of(new RegisteredServiceEntity()));
        RemediationExecutorService executor = new RemediationExecutorService(
                mcp, incidentRepository, serviceRepository, new ObjectMapper());
        ReflectionTestUtils.setField(executor, "incidentRegistry", registry);
        ReflectionTestUtils.setField(executor, "allowedServices", "orders-api");

        boolean result = executor.executeRemediation(new RemediationDecision(
                "orders-api", RemediationDecision.ActionType.RESTART_SERVICE,
                true, true, "dry-run test"));

        assertTrue(result);
        verifyNoInteractions(mcp);
    }

    @Test
    void approvedCodeFixRemainsSimulatedWhenDryRunIsEnabled() {
        IncidentRepository incidentRepository = mock(IncidentRepository.class);
        RegisteredServiceRepository serviceRepository = mock(RegisteredServiceRepository.class);
        McpOperationsService mcp = mock(McpOperationsService.class);
        IncidentEntity incident = new IncidentEntity(
                "incident-1", "orders-api", "HIGH", "AWAITING_APPROVAL", Instant.now());
        incident.setAwaitingApproval(true);
        incident.setPendingAction("CODE_FIX");
        incident.setPatchedSnippet("patched source");
        RegisteredServiceEntity service = new RegisteredServiceEntity();
        service.setAutoHealEnabled(true);
        when(incidentRepository.findByIncidentIdAndAwaitingApprovalTrue("incident-1"))
                .thenReturn(Optional.of(incident));
        when(serviceRepository.findById("orders-api")).thenReturn(Optional.of(service));
        RemediationExecutorService executor = new RemediationExecutorService(
                mcp, incidentRepository, serviceRepository, new ObjectMapper());
        ReflectionTestUtils.setField(executor, "dryRun", true);
        ReflectionTestUtils.setField(executor, "allowedServices", "orders-api");

        assertTrue(executor.approveIncident("incident-1"));

        assertEquals("DRY_RUN", incident.getStatus());
        assertFalse(incident.isAwaitingApproval());
        assertTrue(incident.getResolutionNote().contains("no live action was executed"));
        verifyNoInteractions(mcp);
    }

    @Test
    void liveApprovedCodeFixFailsClosedWithoutCallingMcpPatchExecution() {
        IncidentRepository incidentRepository = mock(IncidentRepository.class);
        RegisteredServiceRepository serviceRepository = mock(RegisteredServiceRepository.class);
        McpOperationsService mcp = mock(McpOperationsService.class);
        IncidentEntity incident = new IncidentEntity(
                "incident-1", "orders-api", "HIGH", "AWAITING_APPROVAL", Instant.now());
        incident.setAwaitingApproval(true);
        incident.setPendingAction("CODE_FIX");
        incident.setPatchedSnippet("patched source");
        RegisteredServiceEntity service = new RegisteredServiceEntity();
        service.setAutoHealEnabled(true);
        when(incidentRepository.findByIncidentIdAndAwaitingApprovalTrue("incident-1"))
                .thenReturn(Optional.of(incident));
        when(serviceRepository.findById("orders-api")).thenReturn(Optional.of(service));
        RemediationExecutorService executor = new RemediationExecutorService(
                mcp, incidentRepository, serviceRepository, new ObjectMapper());
        ReflectionTestUtils.setField(executor, "dryRun", false);
        ReflectionTestUtils.setField(executor, "allowedServices", "orders-api");

        assertFalse(executor.approveIncident("incident-1"));

        assertEquals("APPROVAL_EXECUTION_FAILED", incident.getStatus());
        assertEquals("DISABLED_UNSANDBOXED_EXECUTION", incident.getTestVerificationStatus());
        verifyNoInteractions(mcp);
    }

    @Test
    void dryRunAndRejectionClearIncidentRegistryAndRecordLifecycleEvents() {
        IncidentRepository incidentRepository = mock(IncidentRepository.class);
        RegisteredServiceRepository serviceRepository = mock(RegisteredServiceRepository.class);
        com.pulseops.brainservice.service.IncidentPersistenceService persistenceService =
                mock(com.pulseops.brainservice.service.IncidentPersistenceService.class);
        IncidentRegistry registry = new IncidentRegistry();

        String dryRunId = registry.registerIncident(
                "order-service", IncidentRegistry.Severity.HIGH, "NullPointerException");
        IncidentEntity dryRunIncident = new IncidentEntity(
                dryRunId, "order-service", "HIGH", "AWAITING_APPROVAL", Instant.now());
        dryRunIncident.setAwaitingApproval(true);
        dryRunIncident.setPendingAction("CODE_FIX");

        RegisteredServiceEntity service = new RegisteredServiceEntity();
        service.setServiceName("order-service");
        service.setAutoHealEnabled(true);
        when(serviceRepository.findById("order-service")).thenReturn(Optional.of(service));
        when(incidentRepository.findByIncidentIdAndAwaitingApprovalTrue(dryRunId))
                .thenReturn(Optional.of(dryRunIncident));

        RemediationExecutorService executor = new RemediationExecutorService(
                mock(McpOperationsService.class), incidentRepository, serviceRepository, new ObjectMapper());
        ReflectionTestUtils.setField(executor, "dryRun", true);
        ReflectionTestUtils.setField(executor, "allowedServices", "order-service");
        ReflectionTestUtils.setField(executor, "incidentRegistry", registry);
        ReflectionTestUtils.setField(executor, "persistenceService", persistenceService);

        assertTrue(executor.approveIncident(dryRunId));
        assertFalse(registry.isIncidentActive("order-service"));
        verify(persistenceService).recordLifecycleEvent(
                org.mockito.ArgumentMatchers.eq(dryRunId),
                org.mockito.ArgumentMatchers.eq("DRY_RUN"),
                org.mockito.ArgumentMatchers.eq("OPERATOR"),
                org.mockito.ArgumentMatchers.contains("dry-run is ON"));

        String rejectId = registry.registerIncident(
                "order-service", IncidentRegistry.Severity.HIGH, "Health down");
        IncidentEntity rejectIncident = new IncidentEntity(
                rejectId, "order-service", "HIGH", "AWAITING_APPROVAL", Instant.now());
        rejectIncident.setAwaitingApproval(true);
        rejectIncident.setPendingAction("RESTART_SERVICE");
        when(incidentRepository.findByIncidentIdAndAwaitingApprovalTrue(rejectId))
                .thenReturn(Optional.of(rejectIncident));

        assertTrue(executor.rejectIncident(rejectId));
        assertEquals("REJECTED", rejectIncident.getStatus());
        assertFalse(registry.isIncidentActive("order-service"));
        verify(persistenceService).recordLifecycleEvent(
                org.mockito.ArgumentMatchers.eq(rejectId),
                org.mockito.ArgumentMatchers.eq("REJECTED"),
                org.mockito.ArgumentMatchers.eq("OPERATOR"),
                org.mockito.ArgumentMatchers.contains("rejected"));
    }
}
