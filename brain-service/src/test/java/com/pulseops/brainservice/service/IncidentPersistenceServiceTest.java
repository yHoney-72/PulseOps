package com.pulseops.brainservice.service;

import com.pulseops.brainservice.dto.DiagnosisResponse;
import com.pulseops.brainservice.entity.IncidentEntity;
import com.pulseops.brainservice.repository.IncidentEventRepository;
import com.pulseops.brainservice.entity.RemediationAuditEntity;
import com.pulseops.brainservice.repository.IncidentRepository;
import com.pulseops.brainservice.repository.RegisteredServiceRepository;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.never;

class IncidentPersistenceServiceTest {

    @Test
    void activePersistedIncidentsPreventNewIncidentStorms() {
        IncidentRepository incidentRepository = org.mockito.Mockito.mock(IncidentRepository.class);
        IncidentEntity openIncident = new IncidentEntity(
                "INC-12345678", "payment-service", "CRITICAL", "OPEN", Instant.now());
        when(incidentRepository.findByServiceName("payment-service"))
                .thenReturn(List.of(openIncident));
        IncidentPersistenceService persistence = new IncidentPersistenceService(
                incidentRepository, org.mockito.Mockito.mock(RegisteredServiceRepository.class));

        org.junit.jupiter.api.Assertions.assertTrue(persistence.hasActiveIncident("payment-service"));
        verify(incidentRepository, never()).save(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void recoveryResolvesAllLingeringIncidents() {
        IncidentRepository incidentRepository = org.mockito.Mockito.mock(IncidentRepository.class);
        IncidentEntity open = new IncidentEntity(
                "INC-OPEN1234", "payment-service", "CRITICAL", "OPEN", Instant.now());
        IncidentEntity investigating = new IncidentEntity(
                "INC-INV1234", "payment-service", "CRITICAL", "INVESTIGATING", Instant.now());
        IncidentEntity escalated = new IncidentEntity(
                "INC-ESC1234", "payment-service", "CRITICAL", "ESCALATED", Instant.now());
        when(incidentRepository.findForUpdateByServiceName("payment-service"))
                .thenReturn(List.of(open, investigating, escalated));
        IncidentPersistenceService persistence = new IncidentPersistenceService(
                incidentRepository, org.mockito.Mockito.mock(RegisteredServiceRepository.class));

        persistence.recordRecoveredService("payment-service");

        org.junit.jupiter.api.Assertions.assertEquals("RESOLVED", open.getStatus());
        org.junit.jupiter.api.Assertions.assertEquals("RESOLVED", investigating.getStatus());
        org.junit.jupiter.api.Assertions.assertEquals("RESOLVED", escalated.getStatus());
        verify(incidentRepository).save(open);
        verify(incidentRepository).save(investigating);
        verify(incidentRepository).save(escalated);
    }

    @Test
    void recoveryLeavesExceptionAndAwaitingApprovalIncidentsActive() {
        IncidentRepository incidentRepository = mock(IncidentRepository.class);
        IncidentEntity exceptionIncident = new IncidentEntity(
                "INC-EXC12345", "payment-service", "HIGH", "INVESTIGATING", Instant.now());
        exceptionIncident.setTriggerType("EXCEPTION");
        IncidentEntity approvalIncident = new IncidentEntity(
                "INC-APP12345", "payment-service", "CRITICAL", "AWAITING_APPROVAL", Instant.now());
        IncidentEntity remediationIncident = new IncidentEntity(
                "INC-REM12345", "payment-service", "CRITICAL", "REMEDIATION_PENDING", Instant.now());
        IncidentEntity healthIncident = new IncidentEntity(
                "INC-HLT12345", "payment-service", "CRITICAL", "OPEN", Instant.now());
        when(incidentRepository.findForUpdateByServiceName("payment-service"))
                .thenReturn(List.of(exceptionIncident, approvalIncident, remediationIncident, healthIncident));
        IncidentPersistenceService persistence = new IncidentPersistenceService(
                incidentRepository, mock(RegisteredServiceRepository.class));

        persistence.recordRecoveredService("payment-service");

        assertEquals("INVESTIGATING", exceptionIncident.getStatus());
        assertEquals("AWAITING_APPROVAL", approvalIncident.getStatus());
        assertEquals("REMEDIATION_PENDING", remediationIncident.getStatus());
        assertEquals("RESOLVED", healthIncident.getStatus());
        verify(incidentRepository, never()).save(exceptionIncident);
        verify(incidentRepository, never()).save(approvalIncident);
        verify(incidentRepository, never()).save(remediationIncident);
        verify(incidentRepository).save(healthIncident);
    }

    @Test
    void activeIncidentsAreIsolatedByTriggerTypeForDetectionAndRecoveryPreservation() {
        IncidentRepository incidentRepository = mock(IncidentRepository.class);
        IncidentEntity exceptionIncident = new IncidentEntity(
                "INC-EXC99999", "orders-api", "HIGH", "OPEN", Instant.now());
        exceptionIncident.setTriggerType("EXCEPTION");
        when(incidentRepository.findByServiceName("orders-api"))
                .thenReturn(List.of(exceptionIncident));
        IncidentPersistenceService persistence = new IncidentPersistenceService(
                incidentRepository, mock(RegisteredServiceRepository.class));

        org.junit.jupiter.api.Assertions.assertTrue(
                persistence.hasActiveIncident("orders-api", "EXCEPTION"));
        assertFalse(persistence.hasActiveIncident("orders-api", "HEALTH"));
        assertFalse(persistence.shouldPreserveOnHealthRecovery("orders-api"));
    }

    @Test
    void diagnosisRemainsInvestigatingUntilExecutorRecordsApprovalAction() {
        IncidentRepository incidentRepository = mock(IncidentRepository.class);
        IncidentEntity incident = new IncidentEntity(
                "INC-12345678", "payment-service", "CRITICAL", "OPEN", Instant.now());
        when(incidentRepository.findForUpdateByIncidentId(incident.getIncidentId()))
                .thenReturn(Optional.of(incident));
        DiagnosisResponse diagnosis = new DiagnosisResponse();
        diagnosis.setRootCause("Service is down");
        diagnosis.setConfidence(0.95);
        diagnosis.setEvidence("Health endpoint unavailable");
        diagnosis.setRecommendedNextSteps(List.of("Restart service"));

        IncidentPersistenceService persistence = new IncidentPersistenceService(
                incidentRepository, mock(RegisteredServiceRepository.class));
        Instant beforeDiagnosis = Instant.now();
        persistence.recordDiagnosis(incident.getIncidentId(), diagnosis);
        Instant afterDiagnosis = Instant.now();

        assertEquals("INVESTIGATING", incident.getStatus());
        assertFalse(incident.isAwaitingApproval());
        assertNotNull(incident.getDiagnosis());
        assertEquals("Service is down", incident.getDiagnosis().getRootCause());
        assertNotNull(incident.getDiagnosis().getDiagnosedAt());
        org.junit.jupiter.api.Assertions.assertFalse(
                incident.getDiagnosis().getDiagnosedAt().isBefore(beforeDiagnosis));
        org.junit.jupiter.api.Assertions.assertFalse(
                incident.getDiagnosis().getDiagnosedAt().isAfter(afterDiagnosis));
        verify(incidentRepository).save(incident);
    }

    @Test
    void diagnosisReservationPreventsConcurrentAndRepeatedRequests() {
        IncidentRepository incidentRepository = mock(IncidentRepository.class);
        IncidentEventRepository eventRepository = mock(IncidentEventRepository.class);
        IncidentEntity incident = new IncidentEntity(
                "INC-DIAG1234", "payment-service", "HIGH", "OPEN", Instant.now());
        ReflectionTestUtils.setField(incident, "id", 1L);
        when(incidentRepository.findForUpdateByIncidentId(incident.getIncidentId()))
                .thenReturn(Optional.of(incident));
        IncidentPersistenceService persistence = new IncidentPersistenceService(
                incidentRepository, mock(RegisteredServiceRepository.class), eventRepository);

        org.junit.jupiter.api.Assertions.assertTrue(persistence.beginDiagnosis(incident.getIncidentId()));
        org.junit.jupiter.api.Assertions.assertFalse(persistence.beginDiagnosis(incident.getIncidentId()));

        verify(incidentRepository).save(incident);
        verify(eventRepository).save(org.mockito.ArgumentMatchers.any());
        assertEquals(true, incident.isDiagnosisPending());
    }

    @Test
    void remediationAuditIsUpdatedInsteadOfInsertedTwice() {
        IncidentRepository incidentRepository = mock(IncidentRepository.class);
        IncidentEntity incident = new IncidentEntity(
                "INC-12345678", "payment-service", "CRITICAL", "INVESTIGATING", Instant.now());
        RemediationAuditEntity existingAudit = new RemediationAuditEntity(
                incident, "RESTART_SERVICE", false, "first attempt", false);
        incident.setRemediation(existingAudit);
        when(incidentRepository.findByIncidentId(incident.getIncidentId()))
                .thenReturn(Optional.of(incident));
        IncidentPersistenceService persistence = new IncidentPersistenceService(
                incidentRepository, mock(RegisteredServiceRepository.class));

        persistence.recordRemediation(
                incident.getIncidentId(), "RESTART_SERVICE", false, "retry succeeded", true);

        assertEquals(existingAudit, incident.getRemediation());
        assertEquals("retry succeeded", existingAudit.getMcpToolOutput());
        assertEquals(true, existingAudit.getIsSuccessful());
        verify(incidentRepository).save(incident);
    }
}
