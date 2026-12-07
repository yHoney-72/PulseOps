package com.pulseops.brainservice.engine;

import com.pulseops.brainservice.entity.IncidentEntity;
import com.pulseops.brainservice.entity.RemediationAuditEntity;
import com.pulseops.brainservice.entity.RegisteredServiceEntity;
import com.pulseops.brainservice.repository.IncidentRepository;
import com.pulseops.brainservice.repository.RegisteredServiceRepository;
import com.pulseops.brainservice.service.IncidentPersistenceService;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;

class IncidentInvestigationWatchdogTest {

    @Test
    void stalledDownIncidentIsEscalatedWithoutAutomaticRemediation() {
        IncidentRepository incidentRepository = mock(IncidentRepository.class);
        RegisteredServiceRepository serviceRepository = mock(RegisteredServiceRepository.class);
        IncidentPersistenceService persistenceService = mock(IncidentPersistenceService.class);
        IncidentRegistry incidentRegistry = mock(IncidentRegistry.class);

        IncidentEntity incident = staleIncident();
        RegisteredServiceEntity service = downService(true, true);
        when(incidentRepository.findByStatusIgnoreCase("INVESTIGATING")).thenReturn(List.of(incident));
        when(incidentRepository.findByIncidentId(incident.getIncidentId())).thenReturn(Optional.of(incident));
        when(serviceRepository.findById(incident.getServiceName())).thenReturn(Optional.of(service));

        IncidentInvestigationWatchdog watchdog = new IncidentInvestigationWatchdog(
                incidentRepository, serviceRepository, persistenceService, incidentRegistry);
        ReflectionTestUtils.setField(watchdog, "timeoutMs", 0L);

        watchdog.resolveStalledInvestigations();

        verify(persistenceService).markStalledIncidentEscalated(
                incident.getIncidentId(),
                "Investigation timed out while service was DOWN; no automatic remediation is performed");
    }

    @Test
    void stalledDownIncidentIsEscalatedRegardlessOfAutoHealConfiguration() {
        IncidentRepository incidentRepository = mock(IncidentRepository.class);
        RegisteredServiceRepository serviceRepository = mock(RegisteredServiceRepository.class);
        IncidentPersistenceService persistenceService = mock(IncidentPersistenceService.class);
        IncidentEntity incident = staleIncident();
        RegisteredServiceEntity service = downService(false, false);
        when(incidentRepository.findByStatusIgnoreCase("INVESTIGATING")).thenReturn(List.of(incident));
        when(incidentRepository.findByIncidentId(incident.getIncidentId())).thenReturn(Optional.of(incident));
        when(serviceRepository.findById(incident.getServiceName())).thenReturn(Optional.of(service));

        IncidentInvestigationWatchdog watchdog = new IncidentInvestigationWatchdog(
                incidentRepository, serviceRepository, persistenceService, mock(IncidentRegistry.class));
        ReflectionTestUtils.setField(watchdog, "timeoutMs", 0L);

        watchdog.resolveStalledInvestigations();

        verify(persistenceService).markStalledIncidentEscalated(
                incident.getIncidentId(),
                "Investigation timed out while service was DOWN; no automatic remediation is performed");
    }

    @Test
    void staleOpenDownIncidentIsPickedUpAndEscalatedWithoutRemediation() {
        IncidentRepository incidentRepository = mock(IncidentRepository.class);
        RegisteredServiceRepository serviceRepository = mock(RegisteredServiceRepository.class);
        IncidentPersistenceService persistenceService = mock(IncidentPersistenceService.class);
        IncidentEntity incident = new IncidentEntity(
                "INC-OPEN1234", "payment-service", "CRITICAL", "OPEN",
                Instant.now().minusSeconds(30));
        RegisteredServiceEntity service = downService(false, false);
        when(incidentRepository.findByStatusIgnoreCase("OPEN")).thenReturn(List.of(incident));
        when(incidentRepository.findByStatusIgnoreCase("INVESTIGATING")).thenReturn(List.of());
        when(incidentRepository.findByIncidentId(incident.getIncidentId())).thenReturn(Optional.of(incident));
        when(serviceRepository.findById(incident.getServiceName())).thenReturn(Optional.of(service));

        IncidentInvestigationWatchdog watchdog = new IncidentInvestigationWatchdog(
                incidentRepository, serviceRepository, persistenceService, mock(IncidentRegistry.class));
        ReflectionTestUtils.setField(watchdog, "openTimeoutMs", 0L);

        watchdog.resolveStalledInvestigations();

        verify(persistenceService).markStalledIncidentEscalated(
                incident.getIncidentId(),
                "Investigation timed out while service was DOWN; no automatic remediation is performed");
    }

    @Test
    void stalledDownIncidentWithoutApprovalIsEscalatedAndNeverRestarted() {
        IncidentRepository incidentRepository = mock(IncidentRepository.class);
        RegisteredServiceRepository serviceRepository = mock(RegisteredServiceRepository.class);
        IncidentPersistenceService persistenceService = mock(IncidentPersistenceService.class);
        IncidentEntity incident = staleIncident();
        RegisteredServiceEntity service = downService(true, false);
        when(incidentRepository.findByStatusIgnoreCase("INVESTIGATING")).thenReturn(List.of(incident));
        when(incidentRepository.findByIncidentId(incident.getIncidentId())).thenReturn(Optional.of(incident));
        when(serviceRepository.findById(incident.getServiceName())).thenReturn(Optional.of(service));

        IncidentInvestigationWatchdog watchdog = new IncidentInvestigationWatchdog(
                incidentRepository, serviceRepository, persistenceService, mock(IncidentRegistry.class));
        ReflectionTestUtils.setField(watchdog, "timeoutMs", 0L);

        watchdog.resolveStalledInvestigations();

        verify(persistenceService).markStalledIncidentEscalated(
                incident.getIncidentId(),
                "Investigation timed out while service was DOWN; no automatic remediation is performed");
    }

    @Test
    void staleIncidentWithRecordedRemediationIsNotSubmittedAgain() {
        IncidentRepository incidentRepository = mock(IncidentRepository.class);
        RegisteredServiceRepository serviceRepository = mock(RegisteredServiceRepository.class);
        IncidentPersistenceService persistenceService = mock(IncidentPersistenceService.class);
        IncidentEntity incident = staleIncident();
        incident.setRemediation(new RemediationAuditEntity(
                incident, "RESTART_SERVICE", false, "already attempted", false));
        when(incidentRepository.findByStatusIgnoreCase("OPEN")).thenReturn(List.of());
        when(incidentRepository.findByStatusIgnoreCase("INVESTIGATING")).thenReturn(List.of(incident));
        when(incidentRepository.findByIncidentId(incident.getIncidentId())).thenReturn(Optional.of(incident));

        IncidentInvestigationWatchdog watchdog = new IncidentInvestigationWatchdog(
                incidentRepository, serviceRepository, persistenceService, mock(IncidentRegistry.class));
        ReflectionTestUtils.setField(watchdog, "timeoutMs", 0L);

        watchdog.resolveStalledInvestigations();

        verify(serviceRepository, never()).findById(incident.getServiceName());
        verify(persistenceService, never()).markInvestigationAwaitingApproval(
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString());
    }

    private IncidentEntity staleIncident() {
        return new IncidentEntity(
                "INC-12345678", "payment-service", "CRITICAL", "INVESTIGATING",
                Instant.now().minusSeconds(60));
    }

    private RegisteredServiceEntity downService(boolean autoHeal, boolean approvalRequired) {
        RegisteredServiceEntity service = new RegisteredServiceEntity();
        service.setServiceName("payment-service");
        service.setStatus("DOWN");
        service.setAutoHealEnabled(autoHeal);
        service.setApprovalRequired(approvalRequired);
        return service;
    }
}
