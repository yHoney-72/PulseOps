package com.pulseops.brainservice.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.pulseops.brainservice.entity.IncidentEntity;
import com.pulseops.brainservice.entity.MonitoringFailureStateEntity;
import com.pulseops.brainservice.entity.RegisteredServiceInstanceEntity;
import com.pulseops.brainservice.repository.MonitoringFailureStateRepository;
import com.pulseops.brainservice.repository.RegisteredServiceInstanceRepository;
import com.pulseops.brainservice.service.IncidentPersistenceService;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class IncidentDetectorTest {

    @Test
    void consecutiveDownPollsDoNotRegisterDuplicateWhenPersistedIncidentIsActive() {
        IncidentRegistry registry = mock(IncidentRegistry.class);
        IncidentPersistenceService persistence = mock(IncidentPersistenceService.class);
        when(persistence.hasActiveIncident("payment-service", IncidentRegistry.TRIGGER_HEALTH))
                .thenReturn(true);
        IncidentDetector detector = new IncidentDetector(registry, persistence);

        for (int poll = 0; poll < 5; poll++) {
            assertFalse(detector.evaluateHealth("payment-service", "DOWN"));
        }

        verify(registry, never()).registerIncident(
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyString());
        verify(registry, never()).registerIncident(
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void consecutiveDownPollsRegisterOnlyOneIncidentInLocalRegistry() {
        IncidentRegistry registry = new IncidentRegistry();
        IncidentDetector detector = new IncidentDetector(registry);

        assertTrue(detector.evaluateHealth("payment-service", "DOWN"));
        for (int poll = 0; poll < 5; poll++) {
            assertFalse(detector.evaluateHealth("payment-service", "DOWN"));
        }

        assertTrue(registry.getActiveIncident("payment-service").isPresent());
    }

    @Test
    void uncaughtExceptionRegistersHighSeverityIncident() {
        IncidentRegistry registry = mock(IncidentRegistry.class);
        IncidentDetector detector = new IncidentDetector(registry);

        assertTrue(detector.evaluateException(
                "payment-service", "NullPointerException at PaymentController:23"));

        verify(registry).registerIncident(
                org.mockito.ArgumentMatchers.eq("payment-service"),
                org.mockito.ArgumentMatchers.eq(IncidentRegistry.Severity.HIGH),
                org.mockito.ArgumentMatchers.eq("Uncaught exception detected: NullPointerException"),
                org.mockito.ArgumentMatchers.isNull(),
                org.mockito.ArgumentMatchers.eq("The registered service reported an uncaught exception."),
                org.mockito.ArgumentMatchers.contains("exception type: NullPointerException"));
    }

    @Test
    void registeredInstanceRequiresTwoConsecutiveFailuresAndStoresSafeEvidence() {
        IncidentRegistry registry = mock(IncidentRegistry.class);
        IncidentDetector detector = new IncidentDetector(registry);

        assertFalse(detector.evaluateHealth("orders-api", "instance-a", "DOWN"));
        assertTrue(detector.evaluateHealth("orders-api", "instance-a", "DOWN"));

        verify(registry).registerIncident(
                org.mockito.ArgumentMatchers.eq("orders-api"),
                org.mockito.ArgumentMatchers.eq(IncidentRegistry.Severity.HIGH),
                org.mockito.ArgumentMatchers.eq("Health check failure detected for registered instance"),
                org.mockito.ArgumentMatchers.eq("instance-a"),
                org.mockito.ArgumentMatchers.eq("The registered health endpoint reported an unhealthy state."),
                org.mockito.ArgumentMatchers.contains("consecutive failed observations: 2"));
    }

    @Test
    void heartbeatExpiryEvidenceIsNotDescribedAsAHealthEndpointFailure() {
        IncidentRegistry registry = mock(IncidentRegistry.class);
        IncidentDetector detector = new IncidentDetector(registry);

        assertFalse(detector.evaluateHealth(
                "orders-api", "instance-a", "DOWN: registered instance heartbeat expired"));
        assertTrue(detector.evaluateHealth(
                "orders-api", "instance-a", "DOWN: registered instance heartbeat expired"));

        verify(registry).registerIncident(
                org.mockito.ArgumentMatchers.eq("orders-api"),
                org.mockito.ArgumentMatchers.eq(IncidentRegistry.Severity.HIGH),
                org.mockito.ArgumentMatchers.eq("Health check failure detected for registered instance"),
                org.mockito.ArgumentMatchers.eq("instance-a"),
                org.mockito.ArgumentMatchers.eq("The registered instance heartbeat expired."),
                org.mockito.ArgumentMatchers.contains("registered instance heartbeat expiry"));
    }

    @Test
    void memoryPressureEvidenceIdentifiesRuntimeThresholdWithoutStoringRawMetrics() {
        IncidentRegistry registry = mock(IncidentRegistry.class);
        IncidentDetector detector = new IncidentDetector(registry);

        detector.evaluateHealth("orders-api", "instance-a", "HIGH_MEMORY_PRESSURE: heap=900/1000MB");
        assertTrue(detector.evaluateHealth(
                "orders-api", "instance-a", "HIGH_MEMORY_PRESSURE: heap=900/1000MB"));

        ArgumentCaptor<String> evidence = ArgumentCaptor.forClass(String.class);
        verify(registry).registerIncident(
                org.mockito.ArgumentMatchers.eq("orders-api"),
                org.mockito.ArgumentMatchers.eq(IncidentRegistry.Severity.HIGH),
                org.mockito.ArgumentMatchers.eq("Health check failure detected for registered instance"),
                org.mockito.ArgumentMatchers.eq("instance-a"),
                org.mockito.ArgumentMatchers.eq(
                        "The instance exceeded the configured 80% heap-utilization threshold."),
                evidence.capture());
        assertFalse(evidence.getValue().contains("900/1000"));
    }

    @Test
    void differentMonitoringSignalsDoNotCombineToCrossTheConsecutiveFailureThreshold() {
        IncidentRegistry registry = mock(IncidentRegistry.class);
        IncidentDetector detector = new IncidentDetector(registry);

        assertFalse(detector.evaluateHealth("orders-api", "instance-a", "DOWN"));
        assertFalse(detector.evaluateHealth(
                "orders-api", "instance-a", "HIGH_MEMORY_PRESSURE: heap=900/1000MB"));

        verify(registry, never()).registerIncident(
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void healthyReplicaDoesNotRecoverAnIncidentWhileAnotherReplicaIsFailing() {
        IncidentRegistry registry = new IncidentRegistry();
        IncidentPersistenceService persistence = mock(IncidentPersistenceService.class);
        IncidentDetector detector = new IncidentDetector(registry, persistence);

        assertFalse(detector.evaluateHealth("orders-api", "instance-a", "DOWN"));
        assertFalse(detector.evaluateHealth("orders-api", "instance-b", "UP"));

        verify(persistence, never()).recordRecoveredService("orders-api");
    }

    @Test
    void recoveryWaitsUntilEveryFailingReplicaHasRecovered() {
        IncidentRegistry registry = new IncidentRegistry();
        IncidentPersistenceService persistence = mock(IncidentPersistenceService.class);
        IncidentDetector detector = new IncidentDetector(registry, persistence);

        assertFalse(detector.evaluateHealth("orders-api", "instance-a", "DOWN"));
        assertTrue(detector.evaluateHealth("orders-api", "instance-a", "DOWN"));
        assertFalse(detector.evaluateHealth("orders-api", "instance-b", "DOWN"));
        assertFalse(detector.evaluateHealth("orders-api", "instance-a", "UP"));
        verify(persistence, never()).recordRecoveredService("orders-api");

        assertFalse(detector.evaluateHealth("orders-api", "instance-b", "UP"));
        verify(persistence).recordRecoveredService("orders-api");
        assertFalse(registry.isIncidentActive("orders-api"));
    }

    @Test
    void simultaneousFailingInstancesStillCreateOnlyOneServiceIncident() {
        IncidentRegistry registry = new IncidentRegistry();
        IncidentDetector detector = new IncidentDetector(registry);

        detector.evaluateHealth("orders-api", "instance-a", "DOWN");
        assertTrue(detector.evaluateHealth("orders-api", "instance-a", "DOWN"));
        detector.evaluateHealth("orders-api", "instance-b", "DOWN");
        assertFalse(detector.evaluateHealth("orders-api", "instance-b", "DOWN"));

        assertTrue(registry.getActiveIncident("orders-api").isPresent());
        assertEquals("Health check failure detected for registered instance",
                registry.getActiveIncident("orders-api").orElseThrow().description());
    }

    @Test
    void healthRecoveryDoesNotClearExceptionIncident() {
        IncidentRegistry registry = new IncidentRegistry();
        registry.registerIncident("payment-service", IncidentRegistry.Severity.HIGH,
                "Uncaught exception detected: NullPointerException");
        IncidentPersistenceService persistence = mock(IncidentPersistenceService.class);
        IncidentDetector detector = new IncidentDetector(registry, persistence);

        assertFalse(detector.evaluateHealth("payment-service", "UP"));

        assertTrue(registry.getActiveIncident("payment-service").isPresent());
        verify(persistence, never()).recordRecoveredService("payment-service");
    }

    @Test
    void healthRecoveryPreservesPersistedApprovalIncident() {
        IncidentRegistry registry = new IncidentRegistry();
        registry.registerIncident("payment-service", IncidentRegistry.Severity.CRITICAL,
                "Health check failure");
        IncidentPersistenceService persistence = mock(IncidentPersistenceService.class);
        when(persistence.shouldPreserveOnHealthRecovery("payment-service")).thenReturn(true);
        IncidentDetector detector = new IncidentDetector(registry, persistence);

        detector.evaluateHealth("payment-service", "UP");

        assertTrue(registry.getActiveIncident("payment-service").isPresent());
        verify(persistence, never()).recordRecoveredService("payment-service");
    }

    @Test
    void activeExceptionIncidentDoesNotBlockDownHealthIncident() {
        IncidentRegistry registry = new IncidentRegistry();
        IncidentPersistenceService persistence = mock(IncidentPersistenceService.class);
        IncidentDetector detector = new IncidentDetector(registry, persistence);

        assertTrue(detector.evaluateException(
                "orders-api", "instance-a", "NullPointerException at OrderController:42"));
        when(persistence.hasActiveIncident("orders-api", IncidentRegistry.TRIGGER_EXCEPTION))
                .thenReturn(true);
        assertFalse(detector.evaluateHealth("orders-api", "instance-a", "DOWN"));
        assertTrue(detector.evaluateHealth("orders-api", "instance-a", "DOWN"));

        assertTrue(registry.isIncidentActive("orders-api", IncidentRegistry.TRIGGER_EXCEPTION));
        assertTrue(registry.isIncidentActive("orders-api", IncidentRegistry.TRIGGER_HEALTH));
        verify(persistence).markIncidentTriggerType(
                registry.getActiveIncident("orders-api", IncidentRegistry.TRIGGER_EXCEPTION)
                        .orElseThrow().incidentId(),
                IncidentRegistry.TRIGGER_EXCEPTION);
        verify(persistence).markIncidentTriggerType(
                registry.getActiveIncident("orders-api", IncidentRegistry.TRIGGER_HEALTH)
                        .orElseThrow().incidentId(),
                IncidentRegistry.TRIGGER_HEALTH);
    }

    @Test
    void activeHealthIncidentDoesNotBlockNewExceptionIncident() {
        IncidentRegistry registry = new IncidentRegistry();
        IncidentPersistenceService persistence = mock(IncidentPersistenceService.class);
        IncidentDetector detector = new IncidentDetector(registry, persistence);

        assertFalse(detector.evaluateHealth("orders-api", "instance-a", "DOWN"));
        assertTrue(detector.evaluateHealth("orders-api", "instance-a", "DOWN"));
        when(persistence.hasActiveIncident("orders-api", IncidentRegistry.TRIGGER_HEALTH))
                .thenReturn(true);
        assertTrue(detector.evaluateException(
                "orders-api", "instance-a", "IllegalStateException at OrderService:99"));

        assertTrue(registry.isIncidentActive("orders-api", IncidentRegistry.TRIGGER_HEALTH));
        assertTrue(registry.isIncidentActive("orders-api", IncidentRegistry.TRIGGER_EXCEPTION));
    }

    @Test
    void healthRecoveryResolvesHealthIncidentWhileKeepingActiveExceptionIncident() {
        IncidentRegistry registry = new IncidentRegistry();
        IncidentPersistenceService persistence = mock(IncidentPersistenceService.class);
        IncidentDetector detector = new IncidentDetector(registry, persistence);

        assertTrue(detector.evaluateException(
                "orders-api", "instance-a", "NullPointerException at OrderController:42"));
        assertFalse(detector.evaluateHealth("orders-api", "instance-a", "DOWN"));
        assertTrue(detector.evaluateHealth("orders-api", "instance-a", "DOWN"));

        assertFalse(detector.evaluateHealth("orders-api", "instance-a", "UP"));

        assertFalse(registry.isIncidentActive("orders-api", IncidentRegistry.TRIGGER_HEALTH));
        assertTrue(registry.isIncidentActive("orders-api", IncidentRegistry.TRIGGER_EXCEPTION));
        verify(persistence).recordRecoveredService("orders-api");
    }

    @Test
    void benignHealthPayloadsContainingErrorOrDownSubstringsDoNotTriggerFalseOutage() {
        IncidentRegistry registry = new IncidentRegistry();
        IncidentDetector detector = new IncidentDetector(registry);
        Locale previousDefault = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            String jsonHealthWithBenignKeys = """
                    {
                      "status": "UP",
                      "components": {
                        "diskSpace": { "status": "UP", "details": { "errorCount": 0 } },
                        "shutdownHook": { "status": "OK" },
                        "downloadService": { "status": "UP" }
                      }
                    }
                    """;
            assertFalse(detector.evaluateHealth("orders-api", jsonHealthWithBenignKeys));
            assertFalse(detector.evaluateHealth("orders-api",
                    "errorCount=0 shutdownHook=OK downloadService=UP no error error: 0"));
            assertFalse(registry.isIncidentActive("orders-api", IncidentRegistry.TRIGGER_HEALTH));

            assertTrue(detector.evaluateHealth("orders-api",
                    "{\"status\":\"DOWN\",\"components\":{\"db\":{\"status\":\"DOWN\"}}}"));
            assertTrue(registry.isIncidentActive("orders-api", IncidentRegistry.TRIGGER_HEALTH));
        } finally {
            Locale.setDefault(previousDefault);
        }
    }

    @Test
    void stoppedFailedInstanceDoesNotBlockRecoveryWhenRemainingReplicaIsHealthy() {
        IncidentRegistry registry = new IncidentRegistry();
        IncidentPersistenceService persistence = mock(IncidentPersistenceService.class);
        RegisteredServiceInstanceRepository instanceRepository =
                mock(RegisteredServiceInstanceRepository.class);
        RegisteredServiceInstanceEntity stoppedInstanceA = new RegisteredServiceInstanceEntity();
        stoppedInstanceA.setInstanceId("instance-a");
        stoppedInstanceA.setServiceName("orders-api");
        stoppedInstanceA.setStatus("UP");
        when(instanceRepository.findById("instance-a"))
                .thenReturn(Optional.of(stoppedInstanceA));

        IncidentDetector detector = new IncidentDetector(
                registry, persistence, instanceRepository, null);

        assertFalse(detector.evaluateHealth("orders-api", "instance-a", "DOWN"));
        assertTrue(detector.evaluateHealth("orders-api", "instance-a", "DOWN"));
        assertTrue(registry.isIncidentActive("orders-api", IncidentRegistry.TRIGGER_HEALTH));

        stoppedInstanceA.setStatus("STOPPED");

        assertFalse(detector.evaluateHealth("orders-api", "instance-b", "UP"));
        assertFalse(registry.isIncidentActive("orders-api", IncidentRegistry.TRIGGER_HEALTH));
        verify(persistence).recordRecoveredService("orders-api");
    }

    @Test
    void expiredFailureFromTerminatedInstanceDoesNotBlockRecovery() {
        IncidentRegistry registry = new IncidentRegistry();
        IncidentPersistenceService persistence = mock(IncidentPersistenceService.class);
        IncidentDetector detector = new IncidentDetector(registry, persistence);
        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-06T04:00:00Z"));
        detector.setClockForTest(new Clock() {
            @Override
            public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
            @Override
            public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override
            public Instant instant() { return now.get(); }
        });
        detector.setFailureExpiryMs(30_000L);

        assertFalse(detector.evaluateHealth("orders-api", "instance-a", "DOWN"));
        assertTrue(detector.evaluateHealth("orders-api", "instance-a", "DOWN"));
        assertTrue(registry.isIncidentActive("orders-api", IncidentRegistry.TRIGGER_HEALTH));

        now.set(now.get().plusSeconds(31));

        assertFalse(detector.evaluateHealth("orders-api", "instance-b", "UP"));
        assertFalse(registry.isIncidentActive("orders-api", IncidentRegistry.TRIGGER_HEALTH));
        verify(persistence).recordRecoveredService("orders-api");
    }

    @Test
    void incidentRegistryRehydratesActiveIncidentsAfterRestart() {
        IncidentPersistenceService persistence = mock(IncidentPersistenceService.class);
        IncidentEntity activeHealth = new IncidentEntity(
                "INC-RESTORE1", "orders-api", "HIGH", "OPEN", Instant.now());
        activeHealth.setTriggerType(IncidentRegistry.TRIGGER_HEALTH);
        activeHealth.setDetectionReason("Health endpoint reported DOWN");
        when(persistence.findActiveIncidents()).thenReturn(List.of(activeHealth));

        IncidentRegistry restartedRegistry = new IncidentRegistry(persistence);
        restartedRegistry.rehydrateActiveIncidents();

        assertTrue(restartedRegistry.isIncidentActive("orders-api", IncidentRegistry.TRIGGER_HEALTH));
        assertEquals("INC-RESTORE1", restartedRegistry
                .getActiveIncident("orders-api", IncidentRegistry.TRIGGER_HEALTH)
                .orElseThrow().incidentId());
    }

    @Test
    void failureCountersPersistAndRehydrateAcrossDetectorRestart() {
        List<MonitoringFailureStateEntity> storedStates = new ArrayList<>();
        MonitoringFailureStateRepository failureRepo = mock(MonitoringFailureStateRepository.class);
        when(failureRepo.save(org.mockito.ArgumentMatchers.any()))
                .thenAnswer(invocation -> {
                    MonitoringFailureStateEntity entity = invocation.getArgument(0);
                    storedStates.removeIf(existing ->
                            existing.getStateKey().equals(entity.getStateKey()));
                    storedStates.add(entity);
                    return entity;
                });
        when(failureRepo.findAll()).thenAnswer(invocation -> List.copyOf(storedStates));

        IncidentPersistenceService persistence = mock(IncidentPersistenceService.class);
        IncidentRegistry firstRegistry = new IncidentRegistry();
        IncidentDetector beforeRestart = new IncidentDetector(
                firstRegistry, persistence, null, failureRepo);

        assertFalse(beforeRestart.evaluateHealth("orders-api", "instance-a", "DOWN"));
        assertEquals(1, storedStates.size());

        IncidentRegistry afterRestartRegistry = new IncidentRegistry();
        IncidentDetector afterRestart = new IncidentDetector(
                afterRestartRegistry, persistence, null, failureRepo);
        afterRestart.rehydrateFailureStates();

        assertTrue(afterRestart.evaluateHealth("orders-api", "instance-a", "DOWN"));
        assertTrue(afterRestartRegistry.isIncidentActive(
                "orders-api", IncidentRegistry.TRIGGER_HEALTH));
    }

    @Test
    void usesConfiguredCriticalServicesInsteadOfHardcodingPaymentService() {
        IncidentRegistry registry = new IncidentRegistry();
        IncidentDetector defaultDetector = new IncidentDetector(registry);

        assertTrue(defaultDetector.evaluateHealth("payment-service", "DOWN"));
        assertEquals("HIGH", registry
                .getActiveIncident("payment-service", IncidentRegistry.TRIGGER_HEALTH)
                .orElseThrow().severity());

        defaultDetector.setCriticalServices("checkout-service, auth-service");
        assertTrue(defaultDetector.evaluateHealth("CHECKOUT-SERVICE", "DOWN"));
        assertEquals("CRITICAL", registry
                .getActiveIncident("CHECKOUT-SERVICE", IncidentRegistry.TRIGGER_HEALTH)
                .orElseThrow().severity());

        assertTrue(defaultDetector.evaluateHealth("billing-service", "DOWN"));
        assertEquals("HIGH", registry
                .getActiveIncident("billing-service", IncidentRegistry.TRIGGER_HEALTH)
                .orElseThrow().severity());
    }
}
