package com.pulseops.brainservice.engine;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.pulseops.brainservice.entity.RegisteredServiceEntity;
import com.pulseops.brainservice.repository.RegisteredServiceRepository;
import com.pulseops.brainservice.service.McpOperationsService;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;

class RecoveryVerificationServiceTest {

    @Test
    void verifiesRegisteredHealthEndpointWhenMcpDoesNotKnowDynamicService() throws Exception {
        try (MockWebServer healthServer = new MockWebServer()) {
            healthServer.enqueue(new MockResponse()
                    .setResponseCode(200)
                    .setBody("{\"status\":\"UP\"}")
                    .addHeader("Content-Type", "application/json"));
            healthServer.start();

            RegisteredServiceEntity service = new RegisteredServiceEntity();
            service.setServiceName("new-project");
            service.setRuntimeType("DOCKER");
            service.setHealthUrl(healthServer.url("/actuator/health").toString());
            RegisteredServiceRepository serviceRepository = mock(RegisteredServiceRepository.class);
            when(serviceRepository.findById("new-project")).thenReturn(Optional.of(service));
            McpOperationsService mcpOperationsService = mock(McpOperationsService.class);
            when(mcpOperationsService.checkServiceHealth("new-project"))
                    .thenReturn("Unknown or unconfigured service: new-project");

            IncidentRegistry incidentRegistry = new IncidentRegistry();
            String incidentId = incidentRegistry.registerIncident(
                    "new-project", IncidentRegistry.Severity.CRITICAL, "Health check failed");
            RecoveryVerificationService verifier = new RecoveryVerificationService(
                    mcpOperationsService, incidentRegistry, serviceRepository);
            ReflectionTestUtils.setField(verifier, "cooldownMs", 0L);
            ReflectionTestUtils.setField(verifier, "maxAttempts", 1);

            assertTrue(verifier.verifyAndClose("new-project", incidentId, false));
        }
    }
}
