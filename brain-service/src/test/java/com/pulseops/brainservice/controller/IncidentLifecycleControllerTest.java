package com.pulseops.brainservice.controller;

import com.pulseops.brainservice.dto.DiagnosisResponse;
import com.pulseops.brainservice.engine.ActionPolicyEngine;
import com.pulseops.brainservice.engine.IncidentRegistry;
import com.pulseops.brainservice.entity.IncidentEntity;
import com.pulseops.brainservice.entity.RegisteredServiceEntity;
import com.pulseops.brainservice.repository.IncidentEventRepository;
import com.pulseops.brainservice.repository.IncidentRepository;
import com.pulseops.brainservice.repository.RegisteredServiceRepository;
import com.pulseops.brainservice.service.DiagnosisService;
import com.pulseops.brainservice.service.IncidentPersistenceService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class IncidentLifecycleControllerTest {

    @Test
    void resolveRemovesIncidentFromIncidentRegistrySoNextTriggerCreatesNewIncident() {
        IncidentRepository incidentRepository = mock(IncidentRepository.class);
        IncidentEventRepository eventRepository = mock(IncidentEventRepository.class);
        IncidentPersistenceService persistenceService = mock(IncidentPersistenceService.class);
        DiagnosisService diagnosisService = mock(DiagnosisService.class);

        IncidentRegistry registry = new IncidentRegistry();
        String incidentId = registry.registerIncident(
                "order-service", IncidentRegistry.Severity.HIGH, "Health failed");
        IncidentEntity resolvedEntity = new IncidentEntity(
                incidentId, "order-service", "HIGH", "RESOLVED", Instant.now());

        when(incidentRepository.existsByIncidentId(incidentId)).thenReturn(true);
        when(persistenceService.resolveLifecycleIncident(incidentId)).thenReturn(true);
        when(incidentRepository.findByIncidentId(incidentId)).thenReturn(Optional.of(resolvedEntity));
        when(eventRepository.findByIncidentIncidentIdOrderByOccurredAtAsc(incidentId))
                .thenReturn(List.of());

        IncidentLifecycleController controller = new IncidentLifecycleController(
                incidentRepository, eventRepository, persistenceService, diagnosisService);
        ReflectionTestUtils.setField(controller, "apiKey", "operator-secret");
        ReflectionTestUtils.setField(controller, "incidentRegistry", registry);

        var response = controller.resolve(incidentId, "operator-secret");

        assertEquals(200, response.getStatusCode().value());
        assertFalse(registry.isIncidentActive("order-service"));
    }

    @Test
    void manualDiagnoseWithCodeFixQueuesCoPilotApprovalWhenPolicyAllows() {
        IncidentRepository incidentRepository = mock(IncidentRepository.class);
        IncidentEventRepository eventRepository = mock(IncidentEventRepository.class);
        IncidentPersistenceService persistenceService = mock(IncidentPersistenceService.class);
        DiagnosisService diagnosisService = mock(DiagnosisService.class);
        RegisteredServiceRepository serviceRepository = mock(RegisteredServiceRepository.class);

        IncidentEntity incident = new IncidentEntity(
                "INC-MANDIAG", "order-service", "HIGH", "OPEN", Instant.now());
        RegisteredServiceEntity service = new RegisteredServiceEntity();
        service.setServiceName("order-service");
        service.setStatus("UP");
        service.setAutoHealEnabled(true);
        service.setApprovalRequired(true);

        DiagnosisResponse diagnosis = new DiagnosisResponse();
        diagnosis.setRootCause("Uncaught IllegalStateException");
        diagnosis.setHasCodeFix(true);
        diagnosis.setPatchedSnippet("patched();");

        when(incidentRepository.findByIncidentId("INC-MANDIAG")).thenReturn(Optional.of(incident));
        when(persistenceService.beginDiagnosis("INC-MANDIAG")).thenReturn(true);
        when(diagnosisService.diagnose(any())).thenReturn(diagnosis);
        when(persistenceService.recordDiagnosis("INC-MANDIAG", diagnosis)).thenReturn(true);
        when(serviceRepository.findById("order-service")).thenReturn(Optional.of(service));
        when(eventRepository.findByIncidentIncidentIdOrderByOccurredAtAsc("INC-MANDIAG"))
                .thenReturn(List.of());

        ActionPolicyEngine policyEngine = new ActionPolicyEngine(serviceRepository);
        ReflectionTestUtils.setField(policyEngine, "allowedServices", "order-service");

        IncidentLifecycleController controller = new IncidentLifecycleController(
                incidentRepository, eventRepository, persistenceService, diagnosisService);
        ReflectionTestUtils.setField(controller, "apiKey", "operator-secret");
        ReflectionTestUtils.setField(controller, "actionPolicyEngine", policyEngine);
        ReflectionTestUtils.setField(controller, "registeredServiceRepository", serviceRepository);

        var response = controller.diagnose("INC-MANDIAG", "operator-secret");

        assertEquals(200, response.getStatusCode().value());
        verify(persistenceService).markInvestigationAwaitingApproval(
                eq("INC-MANDIAG"), eq("CODE_FIX"), org.mockito.ArgumentMatchers.contains("Co-Pilot approval"));
    }
}
