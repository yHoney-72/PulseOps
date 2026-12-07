package com.pulseops.brainservice.controller;

import com.pulseops.brainservice.engine.RecoveryVerificationService;
import com.pulseops.brainservice.engine.RemediationExecutorService;
import com.pulseops.brainservice.entity.IncidentEntity;
import com.pulseops.brainservice.repository.IncidentRepository;
import com.pulseops.brainservice.repository.IncidentEventRepository;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class IncidentAuditControllerTest {

    @Test
    void clearResolvedRemovesLifecycleEventsBeforeResolvedIncidents() {
        IncidentRepository incidentRepository = mock(IncidentRepository.class);
        IncidentEventRepository eventRepository = mock(IncidentEventRepository.class);
        IncidentAuditController controller = new IncidentAuditController(
                incidentRepository, eventRepository, mock(RemediationExecutorService.class),
                mock(RecoveryVerificationService.class));

        var response = controller.clearResolvedIncidents();

        assertEquals(204, response.getStatusCode().value());
        var operations = inOrder(eventRepository, incidentRepository);
        operations.verify(eventRepository).deleteEventsForResolvedIncidents();
        operations.verify(incidentRepository).findByStatusIgnoreCase("RESOLVED");
        verify(incidentRepository).deleteAll(java.util.List.of());
    }

    @Test
    void approveIsIdempotentWhileIncidentIsAlreadyApproving() {
        IncidentRepository incidentRepository = mock(IncidentRepository.class);
        RemediationExecutorService remediationExecutor = mock(RemediationExecutorService.class);
        IncidentEntity incident = new IncidentEntity(
                "INC-12345678", "payment-service", "CRITICAL", "APPROVING", Instant.now());
        when(incidentRepository.findByIncidentId(incident.getIncidentId()))
                .thenReturn(Optional.of(incident));
        IncidentAuditController controller = new IncidentAuditController(
                incidentRepository, mock(IncidentEventRepository.class), remediationExecutor,
                mock(RecoveryVerificationService.class));

        var response = controller.approve(incident.getIncidentId());

        assertEquals(200, response.getStatusCode().value());
        assertSame(incident, response.getBody());
        verify(remediationExecutor, never()).approveIncident(incident.getIncidentId());
        verify(remediationExecutor, never()).executeRemediation(
                org.mockito.ArgumentMatchers.any());
    }

    @Test
    void approveDelegatesThroughRemediationExecutorSoDryRunAndAllowlistApply() {
        IncidentRepository incidentRepository = mock(IncidentRepository.class);
        RemediationExecutorService remediationExecutor = mock(RemediationExecutorService.class);
        IncidentEntity awaiting = new IncidentEntity(
                "INC-DELEGATE", "payment-service", "HIGH", "AWAITING_APPROVAL", Instant.now());
        awaiting.setAwaitingApproval(true);
        awaiting.setPendingAction("RESTART_SERVICE");
        IncidentEntity dryRunDone = new IncidentEntity(
                "INC-DELEGATE", "payment-service", "HIGH", "DRY_RUN", Instant.now());
        when(incidentRepository.findByIncidentId("INC-DELEGATE"))
                .thenReturn(Optional.of(awaiting), Optional.of(dryRunDone));
        when(remediationExecutor.approveIncident("INC-DELEGATE")).thenReturn(true);

        IncidentAuditController controller = new IncidentAuditController(
                incidentRepository, mock(IncidentEventRepository.class), remediationExecutor,
                mock(RecoveryVerificationService.class));

        var response = controller.approve("INC-DELEGATE");

        assertEquals(200, response.getStatusCode().value());
        assertEquals("DRY_RUN", response.getBody().getStatus());
        verify(remediationExecutor).approveIncident("INC-DELEGATE");
    }

    @Test
    void clearResolvedAlsoClearsIncidentRegistryEntries() {
        IncidentRepository incidentRepository = mock(IncidentRepository.class);
        IncidentEventRepository eventRepository = mock(IncidentEventRepository.class);
        com.pulseops.brainservice.engine.IncidentRegistry registry =
                new com.pulseops.brainservice.engine.IncidentRegistry();
        String incidentId = registry.registerIncident(
                "order-service", com.pulseops.brainservice.engine.IncidentRegistry.Severity.HIGH,
                "Resolved incident");
        IncidentEntity resolvedEntity = new IncidentEntity(
                incidentId, "order-service", "HIGH", "RESOLVED", Instant.now());
        when(incidentRepository.findByStatusIgnoreCase("RESOLVED"))
                .thenReturn(java.util.List.of(resolvedEntity));

        IncidentAuditController controller = new IncidentAuditController(
                incidentRepository, eventRepository, mock(RemediationExecutorService.class),
                mock(RecoveryVerificationService.class));
        org.springframework.test.util.ReflectionTestUtils.setField(controller, "incidentRegistry", registry);

        var response = controller.clearResolvedIncidents();

        assertEquals(204, response.getStatusCode().value());
        org.junit.jupiter.api.Assertions.assertFalse(registry.isIncidentActive("order-service"));
    }
}
