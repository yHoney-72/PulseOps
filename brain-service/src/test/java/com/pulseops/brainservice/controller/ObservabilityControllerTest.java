package com.pulseops.brainservice.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulseops.brainservice.dto.ObservabilityHistoryView;
import com.pulseops.brainservice.dto.ObservabilitySnapshot;
import com.pulseops.brainservice.repository.RegisteredServiceInstanceRepository;
import com.pulseops.brainservice.repository.RegisteredServiceRepository;
import com.pulseops.brainservice.service.ObservabilityHistoryService;
import com.pulseops.brainservice.service.ObservabilitySnapshotStore;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class ObservabilityControllerTest {

    private final ObservabilitySnapshotStore snapshotStore = mock(ObservabilitySnapshotStore.class);
    private final ObservabilityHistoryService historyService = mock(ObservabilityHistoryService.class);
    private ObservabilityController controller;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        controller = new ObservabilityController(
                new ObjectMapper().findAndRegisterModules(),
                mock(RegisteredServiceRepository.class),
                mock(RegisteredServiceInstanceRepository.class),
                snapshotStore,
                historyService);
        ReflectionTestUtils.setField(controller, "operatorApiKey", "");
        mockMvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    @Test
    void allowsOidcViewerOperatorAndAdminEvenWhenOperatorKeyIsBlank() throws Exception {
        Instant collectedAt = Instant.parse("2026-12-06T03:00:00Z");
        when(snapshotStore.get("inst-1")).thenReturn(Optional.of(new ObservabilitySnapshot(
                1, "orders-service", "inst-1", collectedAt, Map.of("jvm.threads.live", 10.0))));
        when(historyService.search(eq("orders-service"), eq(null), any(), any(), eq(0), eq(100)))
                .thenReturn(List.of(new ObservabilityHistoryView(
                        "orders-service", "inst-1", collectedAt, Map.of("jvm.threads.live", 10.0))));

        for (String role : List.of("ROLE_VIEWER", "ROLE_OPERATOR", "ROLE_ADMIN")) {
            var principal = new UsernamePasswordAuthenticationToken(
                    "oidc-user", "N/A", List.of(new SimpleGrantedAuthority(role)));

            mockMvc.perform(get("/api/v1/observability/snapshots/inst-1").principal(principal))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.serviceName").value("orders-service"))
                    .andExpect(jsonPath("$.instanceId").value("inst-1"));

            mockMvc.perform(get("/api/v1/observability/history")
                            .param("serviceName", "orders-service")
                            .principal(principal))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].serviceName").value("orders-service"));
        }
    }

    @Test
    void rejectsUnauthenticatedAnonymousAndUnknownRoleRequests() throws Exception {
        mockMvc.perform(get("/api/v1/observability/snapshots/inst-1"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/observability/history"))
                .andExpect(status().isUnauthorized());

        var anonymous = new AnonymousAuthenticationToken(
                "anon-key", "anonymousUser", List.of(new SimpleGrantedAuthority("ROLE_ANONYMOUS")));
        mockMvc.perform(get("/api/v1/observability/snapshots/inst-1").principal(anonymous))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/observability/history").principal(anonymous))
                .andExpect(status().isUnauthorized());

        var guest = new UsernamePasswordAuthenticationToken(
                "guest", "N/A", List.of(new SimpleGrantedAuthority("ROLE_GUEST")));
        mockMvc.perform(get("/api/v1/observability/snapshots/inst-1").principal(guest))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/observability/history").principal(guest))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(snapshotStore, historyService);
    }

    @Test
    void acceptsValidOperatorKeyAndRejectsInvalidOperatorKey() throws Exception {
        ReflectionTestUtils.setField(controller, "operatorApiKey", "operator-secret");
        Instant collectedAt = Instant.parse("2026-12-06T03:00:00Z");
        when(snapshotStore.get("inst-1")).thenReturn(Optional.of(new ObservabilitySnapshot(
                1, "orders-service", "inst-1", collectedAt, Map.of("jvm.threads.live", 10.0))));

        mockMvc.perform(get("/api/v1/observability/snapshots/inst-1")
                        .header("X-PulseOps-Operator-Key", "operator-secret"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/observability/snapshots/inst-1")
                        .header("X-PulseOps-Operator-Key", "wrong-secret"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void historyReturnsEmptyListWhenValidRangeClampsOutsideSevenDayRetentionAndRejectsInvertedRange()
            throws Exception {
        ReflectionTestUtils.setField(controller, "operatorApiKey", "operator-secret");
        Instant now = Instant.now();
        Instant tenDaysAgo = now.minusSeconds(10L * 24 * 3600);
        Instant eightDaysAgo = now.minusSeconds(8L * 24 * 3600);

        mockMvc.perform(get("/api/v1/observability/history")
                        .header("X-PulseOps-Operator-Key", "operator-secret")
                        .param("from", tenDaysAgo.toString())
                        .param("to", eightDaysAgo.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray())
                .andExpect(jsonPath("$.length()").value(0));

        mockMvc.perform(get("/api/v1/observability/history")
                        .header("X-PulseOps-Operator-Key", "operator-secret")
                        .param("from", now.minusSeconds(3600).toString())
                        .param("to", now.minusSeconds(7200).toString()))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(historyService);
    }

    @Test
    void receiveSnapshotDoesNotMutateInMemoryStoreWhenHistoryPersistenceFails() throws Exception {
        ObservabilitySnapshotStore realStore = new ObservabilitySnapshotStore();
        RegisteredServiceRepository serviceRepo = mock(RegisteredServiceRepository.class);
        RegisteredServiceInstanceRepository instanceRepo =
                mock(RegisteredServiceInstanceRepository.class);
        var instance = new com.pulseops.brainservice.entity.RegisteredServiceInstanceEntity();
        instance.setInstanceId("inst-atomic");
        instance.setServiceName("checkout-service");
        instance.setStatus("UP");
        instance.setLastHeartbeatAt(Instant.now());
        when(instanceRepo.findById("inst-atomic")).thenReturn(Optional.of(instance));
        when(serviceRepo.existsById("checkout-service")).thenReturn(true);

        org.mockito.Mockito.doThrow(new IllegalStateException("database unavailable"))
                .when(historyService).record(any());

        ObservabilityController realStoreController = new ObservabilityController(
                new ObjectMapper().findAndRegisterModules(),
                serviceRepo,
                instanceRepo,
                realStore,
                historyService);
        ReflectionTestUtils.setField(realStoreController, "apiKey", "consumer-key");
        MockMvc mvc = MockMvcBuilders.standaloneSetup(realStoreController).build();

        String payload = new ObjectMapper().writeValueAsString(Map.of(
                "schemaVersion", 1,
                "serviceName", "checkout-service",
                "instanceId", "inst-atomic",
                "collectedAt", Instant.now().toString(),
                "metrics", Map.of("jvm.threads.live", 12.0)));

        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/v1/observability/snapshots")
                        .header("X-PulseOps-Key", "consumer-key")
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isServiceUnavailable());

        org.junit.jupiter.api.Assertions.assertTrue(realStore.get("inst-atomic").isEmpty());
    }

    @Test
    void acceptsAuthenticatedAlertmanagerWebhookAndRejectsUnauthorized() throws Exception {
        ReflectionTestUtils.setField(controller, "apiKey", "consumer-key");
        ReflectionTestUtils.setField(controller, "actuatorToken", "metrics-webhook-secret");

        String alertPayload = """
                {
                  "status": "firing",
                  "alerts": [{"status": "firing", "labels": {"alertname": "ServiceDown", "job": "orders-api"}}]
                }
                """;

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/v1/observability/alerts")
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content(alertPayload))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/v1/observability/alerts")
                        .header("Authorization", "Bearer wrong-token")
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content(alertPayload))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/v1/observability/alerts")
                        .header("Authorization", "Bearer metrics-webhook-secret")
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content(alertPayload))
                .andExpect(status().isAccepted());

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/v1/observability/alerts")
                        .header("X-PulseOps-Key", "consumer-key")
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content(alertPayload))
                .andExpect(status().isAccepted());
    }
}
