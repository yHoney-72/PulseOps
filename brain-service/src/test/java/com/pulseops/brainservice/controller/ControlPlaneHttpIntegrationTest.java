package com.pulseops.brainservice.controller;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulseops.brainservice.dto.DiagnosisResponse;
import com.pulseops.brainservice.entity.RegisteredServiceInstanceEntity;
import com.pulseops.brainservice.repository.IncidentEventRepository;
import com.pulseops.brainservice.repository.IncidentRepository;
import com.pulseops.brainservice.repository.RegisteredServiceInstanceRepository;
import com.pulseops.brainservice.service.IncidentPersistenceService;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "pulseops.security.api-key=control-plane-integration-key",
                "pulseops.security.operator-api-key=control-plane-operator-key",
                "pulseops.registry.instance-timeout-ms=30000",
                "pulseops.polling.enabled=false",
                "pulseops.ui.open-browser=false",
                "pulseops.ai.enabled=false"
        })
class ControlPlaneHttpIntegrationTest {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private RegisteredServiceInstanceRepository instanceRepository;

    @Autowired
    private IncidentRepository incidentRepository;

    @Autowired
    private IncidentEventRepository incidentEventRepository;

    @Autowired
    private IncidentPersistenceService incidentPersistenceService;

    @Autowired
    private ObjectMapper objectMapper;

    @LocalServerPort
    private int port;

    @Test
    void consolidatesMultipleInstancesAndLatestHealthAndMetricsEvidence() throws Exception {
        String baseUrl = baseUrl();
        String serviceName = "control-plane-" + System.nanoTime();
        HttpHeaders consumerHeaders = authorizedConsumerHeaders();
        HttpHeaders operatorHeaders = authorizedOperatorHeaders();
        register(consumerHeaders, serviceName, "instance-a", 18201);
        register(consumerHeaders, serviceName, "instance-b", 18202);

        RegisteredServiceInstanceEntity healthy = instanceRepository
                .findById(instanceId(serviceName, "instance-a")).orElseThrow();
        healthy.setHealthState("HEALTHY");
        healthy.setHealthCheckedAt(Instant.now());
        instanceRepository.save(healthy);
        RegisteredServiceInstanceEntity unhealthy = instanceRepository
                .findById(instanceId(serviceName, "instance-b")).orElseThrow();
        unhealthy.setHealthState("UNHEALTHY");
        unhealthy.setHealthCheckedAt(Instant.now());
        instanceRepository.save(unhealthy);

        Map<String, Object> snapshot = Map.of(
                "schemaVersion", 1,
                "serviceName", serviceName,
                "instanceId", instanceId(serviceName, "instance-a"),
                "collectedAt", Instant.now().toString(),
                "metrics", Map.of("jvm.threads.live", 12.0));
        ResponseEntity<Void> snapshotResponse = restTemplate.exchange(
                baseUrl + "/api/v1/observability/snapshots",
                HttpMethod.POST,
                new HttpEntity<>(objectMapper.writeValueAsString(snapshot), consumerHeaders),
                Void.class);
        assertThat(snapshotResponse.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);

        ResponseEntity<JsonNode> services = restTemplate.exchange(
                baseUrl + "/api/v1/control-plane/services",
                HttpMethod.GET, new HttpEntity<>(operatorHeaders), JsonNode.class);
        assertThat(services.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(services.getBody().findValuesAsText("serviceName")).contains(serviceName);

        JsonNode service = get(baseUrl + "/api/v1/control-plane/services/" + serviceName, operatorHeaders);
        assertThat(service.path("serviceName").asText()).isEqualTo(serviceName);
        assertThat(service.path("state").asText()).isEqualTo("HEALTHY");
        assertThat(service.path("instanceCount").asInt()).isEqualTo(2);
        assertThat(service.path("healthyInstances").asInt()).isEqualTo(1);

        ResponseEntity<JsonNode> instances = restTemplate.exchange(
                baseUrl + "/api/v1/control-plane/services/" + serviceName + "/instances",
                HttpMethod.GET, new HttpEntity<>(operatorHeaders), JsonNode.class);
        assertThat(instances.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(instances.getBody()).hasSize(2);

        JsonNode overview = get(
                baseUrl + "/api/v1/control-plane/instances/"
                        + instanceId(serviceName, "instance-a"), operatorHeaders);
        assertThat(overview.path("registrationState").asText()).isEqualTo("REGISTERED");
        assertThat(overview.path("availability").asText()).isEqualTo("HEALTHY");
        assertThat(overview.path("health").path("state").asText()).isEqualTo("HEALTHY");
        assertThat(overview.path("health").path("checkedAt").isMissingNode()).isFalse();
        assertThat(overview.path("diagnostics").path("metrics").asBoolean()).isTrue();
        assertThat(overview.path("diagnostics").path("logs").asBoolean()).isTrue();
        assertThat(overview.path("diagnostics").path("exceptions").asBoolean()).isTrue();
        assertThat(overview.path("diagnostics").path("observabilityState").asText())
                .isEqualTo("AVAILABLE");
        assertThat(overview.path("diagnostics").path("latestSnapshotAt").isMissingNode())
                .isFalse();
        assertThat(overview.has("restartCommand")).isFalse();
        assertThat(overview.has("launchCommand")).isFalse();

        JsonNode unavailableSnapshotInstance = get(
                baseUrl + "/api/v1/control-plane/instances/"
                        + instanceId(serviceName, "instance-b"), operatorHeaders);
        assertThat(unavailableSnapshotInstance.path("availability").asText())
                .isEqualTo("UNHEALTHY");
        assertThat(unavailableSnapshotInstance.path("diagnostics").path("metrics").asBoolean())
                .isFalse();
        assertThat(unavailableSnapshotInstance.path("diagnostics")
                .path("observabilityState").asText()).isEqualTo("MISSING");
    }

    @Test
    void requiresSharedKeyAndReturnsNotFoundForMissingResources() {
        String baseUrl = baseUrl();
        for (String endpoint : new String[] {
                "/api/v1/control-plane/services",
                "/api/v1/control-plane/services/missing-control-plane-service",
                "/api/v1/control-plane/services/missing-control-plane-service/instances",
                "/api/v1/control-plane/instances/missing-control-plane-instance"
        }) {
            ResponseEntity<String> unauthorized =
                    restTemplate.getForEntity(baseUrl + endpoint, String.class);
            assertThat(unauthorized.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        }

        HttpHeaders consumerHeaders = authorizedConsumerHeaders();
        assertThat(restTemplate.exchange(
                baseUrl + "/api/v1/control-plane/services",
                HttpMethod.GET, new HttpEntity<>(consumerHeaders), String.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(restTemplate.exchange(
                baseUrl + "/api/v1/incidents",
                HttpMethod.GET, HttpEntity.EMPTY, String.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(restTemplate.exchange(
                baseUrl + "/api/v1/registry/services",
                HttpMethod.GET, new HttpEntity<>(consumerHeaders), String.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(restTemplate.exchange(
                baseUrl + "/api/v1/registry/services/missing-service/policy",
                HttpMethod.PATCH, new HttpEntity<>("{}", consumerHeaders), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        HttpHeaders headers = authorizedOperatorHeaders();
        assertThat(restTemplate.exchange(
                baseUrl + "/api/v1/control-plane/services/missing-control-plane-service",
                HttpMethod.GET, new HttpEntity<>(headers), String.class).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(restTemplate.exchange(
                baseUrl + "/api/v1/control-plane/services/missing-control-plane-service/instances",
                HttpMethod.GET, new HttpEntity<>(headers), String.class).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(restTemplate.exchange(
                baseUrl + "/api/v1/control-plane/instances/missing-control-plane-instance",
                HttpMethod.GET, new HttpEntity<>(headers), String.class).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(restTemplate.exchange(
                baseUrl + "/api/v1/incidents",
                HttpMethod.GET, new HttpEntity<>(headers), String.class).getStatusCode())
                .isEqualTo(HttpStatus.OK);
    }

    @Test
    void sharedKeyCannotCreateDashboardSessionAndServiceKeyGetsOnlyOperatorRole() {
        String baseUrl = baseUrl();
        String sessionUrl = baseUrl + "/api/v1/auth/session";
        ResponseEntity<String> login = restTemplate.postForEntity(
                sessionUrl, Map.of("operatorApiKey", "control-plane-operator-key"), String.class);
        assertThat(login.getStatusCode()).isEqualTo(HttpStatus.GONE);
        assertThat(login.getHeaders().getFirst(HttpHeaders.SET_COOKIE)).isNull();
        ResponseEntity<String> demoLogin = restTemplate.postForEntity(
                sessionUrl + "/demo", HttpEntity.EMPTY, String.class);
        assertThat(demoLogin.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(demoLogin.getHeaders().getFirst(HttpHeaders.SET_COOKIE)).isNull();
        assertThat(restTemplate.getForEntity(sessionUrl, String.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);

        HttpHeaders serviceHeaders = authorizedOperatorHeaders();
        assertThat(restTemplate.exchange(
                baseUrl + "/api/v1/control-plane/services",
                HttpMethod.GET, new HttpEntity<>(serviceHeaders), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(restTemplate.exchange(
                baseUrl + "/api/v1/incidents/resolved",
                HttpMethod.DELETE, new HttpEntity<>(serviceHeaders), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void persistsAuthenticatedOperatorPolicyActionAndItsBackendOutcome() throws Exception {
        String serviceName = "action-audit-" + System.nanoTime();
        register(authorizedConsumerHeaders(), serviceName, "audit-instance", 18205);
        HttpHeaders operatorHeaders = authorizedOperatorHeaders();
        ResponseEntity<JsonNode> updated = restTemplate.exchange(
                baseUrl() + "/api/v1/registry/services/" + serviceName + "/policy",
                HttpMethod.PATCH,
                new HttpEntity<>("{\"approvalRequired\":true}", operatorHeaders),
                JsonNode.class);
        assertThat(updated.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<JsonNode> history = restTemplate.exchange(
                baseUrl() + "/api/v1/action-history?target=" + serviceName,
                HttpMethod.GET,
                new HttpEntity<>(operatorHeaders),
                JsonNode.class);
        assertThat(history.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(history.getBody()).hasSize(1);
        JsonNode action = history.getBody().get(0);
        assertThat(action.path("actor").asText()).isEqualTo("pulseops-service-account");
        assertThat(action.path("actionType").asText()).isEqualTo("PATCH policy");
        assertThat(action.path("successful").asBoolean()).isTrue();
        assertThat(action.path("request").path("approvalRequired").asBoolean()).isTrue();
        assertThat(action.path("outcome").path("approvalRequired").asBoolean()).isTrue();
    }

    @Test
    void staleHeartbeatOverridesOldHealthyEvidenceAndMissingEvidenceIsUnknown() {
        String serviceName = "stale-control-plane-" + System.nanoTime();
        HttpHeaders headers = authorizedOperatorHeaders();
        register(authorizedConsumerHeaders(), serviceName, "stale", 18203);

        RegisteredServiceInstanceEntity stale = instanceRepository
                .findById(instanceId(serviceName, "stale")).orElseThrow();
        stale.setHealthState("HEALTHY");
        stale.setHealthCheckedAt(Instant.now());
        stale.setLastHeartbeatAt(Instant.now().minusSeconds(120));
        instanceRepository.save(stale);
        JsonNode staleOverview = get(
                baseUrl() + "/api/v1/control-plane/instances/"
                        + instanceId(serviceName, "stale"), headers);
        assertThat(staleOverview.path("registrationState").asText()).isEqualTo("STALE");
        assertThat(staleOverview.path("availability").asText()).isEqualTo("STALE");

        String unknownServiceName = "unknown-control-plane-" + System.nanoTime();
        register(authorizedConsumerHeaders(), unknownServiceName, "unknown", 18204);
        JsonNode unknownOverview = get(
                baseUrl() + "/api/v1/control-plane/instances/"
                        + instanceId(unknownServiceName, "unknown"), headers);
        assertThat(unknownOverview.path("availability").asText()).isEqualTo("UNKNOWN");
        assertThat(unknownOverview.path("health").path("state").asText()).isEqualTo("UNKNOWN");
    }

    @Test
    void incidentLifecycleApiAuthenticatesFiltersAndPersistsTransitionsAndHistory() {
        String incidentId = "INC-LIFECYCLE-" + System.nanoTime();
        String serviceName = "lifecycle-service";
        String instanceId = instanceId(serviceName, "instance-a");
        incidentPersistenceService.recordIncidentCreated(
                incidentId, serviceName, "HIGH", instanceId,
                "The registered health endpoint reported an unhealthy state.",
                "UNHEALTHY health check observed twice.");
        incidentPersistenceService.markIncidentTriggerType(incidentId, "HEALTH");

        String api = baseUrl() + "/api/v1/incident-lifecycle/incidents";
        assertThat(restTemplate.getForEntity(api, String.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(restTemplate.postForEntity(
                api + "/" + incidentId + "/acknowledge", null, String.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);

        HttpHeaders headers = authorizedOperatorHeaders();
        ResponseEntity<JsonNode> filtered = restTemplate.exchange(
                api + "?status=OPEN&serviceName=" + serviceName + "&instanceId=" + instanceId,
                HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
        assertThat(filtered.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(filtered.getBody()).hasSize(1);
        assertThat(filtered.getBody().get(0).path("instanceId").asText()).isEqualTo(instanceId);
        assertThat(filtered.getBody().get(0).path("detectionReason").asText())
                .contains("unhealthy state");
        assertThat(filtered.getBody().get(0).has("remediation")).isFalse();
        assertThat(filtered.getBody().get(0).has("proposedPatch")).isFalse();

        ResponseEntity<JsonNode> unfiltered = restTemplate.exchange(
                api, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
        assertThat(unfiltered.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(unfiltered.getBody().findValuesAsText("incidentId")).contains(incidentId);

        ResponseEntity<JsonNode> serviceFiltered = restTemplate.exchange(
                api + "?serviceName=" + serviceName,
                HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
        assertThat(serviceFiltered.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(serviceFiltered.getBody()).hasSize(1);
        assertThat(serviceFiltered.getBody().get(0).path("incidentId").asText())
                .isEqualTo(incidentId);

        ResponseEntity<JsonNode> acknowledged = restTemplate.exchange(
                api + "/" + incidentId + "/acknowledge",
                HttpMethod.POST, new HttpEntity<>(headers), JsonNode.class);
        assertThat(acknowledged.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(acknowledged.getBody().path("incident").path("status").asText())
                .isEqualTo("ACKNOWLEDGED");
        assertThat(acknowledged.getBody().path("incident").path("acknowledgedAt").isMissingNode())
                .isFalse();
        assertThat(incidentEventRepository
                .findByIncidentIncidentIdOrderByOccurredAtAsc(incidentId))
                .extracting(event -> event.getEventType())
                .containsExactly("OPEN", "ACKNOWLEDGED");

        assertThat(restTemplate.exchange(
                api + "/" + incidentId + "/acknowledge",
                HttpMethod.POST, new HttpEntity<>(headers), JsonNode.class).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);

        ResponseEntity<JsonNode> resolved = restTemplate.exchange(
                api + "/" + incidentId + "/resolve",
                HttpMethod.POST, new HttpEntity<>(headers), JsonNode.class);
        assertThat(resolved.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(resolved.getBody().path("incident").path("status").asText())
                .isEqualTo("RESOLVED");
        assertThat(resolved.getBody().path("history")).hasSize(3);

        assertThat(restTemplate.exchange(
                api + "?status=NOT_A_STATUS",
                HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(incidentRepository.findByIncidentId(incidentId).orElseThrow().getStatus())
                .isEqualTo("RESOLVED");
    }

    @Test
    void incidentDiagnosisReportsAiUnavailableWithoutLeakingProviderDetails() {
        String incidentId = "INC-AI-OFF-" + System.nanoTime();
        incidentPersistenceService.recordIncidentCreated(
                incidentId, "diagnosis-disabled-service", "HIGH", null,
                "The registered health endpoint reported an unhealthy state.",
                "UNHEALTHY health-check evidence observed.");

        ResponseEntity<JsonNode> response = restTemplate.exchange(
                baseUrl() + "/api/v1/incident-lifecycle/incidents/"
                        + incidentId + "/diagnose",
                HttpMethod.POST, new HttpEntity<>(authorizedOperatorHeaders()), JsonNode.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody().path("errorCode").asText()).isEqualTo("DISABLED");
        assertThat(response.getBody().path("message").asText()).contains("disabled");
        assertThat(incidentRepository.findByIncidentId(incidentId).orElseThrow().getDiagnosis())
                .isNull();
    }

    @Test
    void incidentDiagnosisSerializesDiagnosedAtAsUtcInstant() {
        String incidentId = "INC-DIAG-UTC-" + System.nanoTime();
        incidentPersistenceService.recordIncidentCreated(
                incidentId, "diagnosis-utc-service", "HIGH", null,
                "Health endpoint reported DOWN.",
                "DOWN health-check evidence observed.");
        DiagnosisResponse diagnosis = new DiagnosisResponse();
        diagnosis.setRootCause("Database pool exhausted");
        diagnosis.setConfidence(0.9);
        diagnosis.setEvidence("HikariPool timeout observed");
        diagnosis.setRecommendedNextSteps(List.of("Inspect DB pool size"));
        assertThat(incidentPersistenceService.recordDiagnosis(incidentId, diagnosis)).isTrue();

        JsonNode detail = get(
                baseUrl() + "/api/v1/incident-lifecycle/incidents/" + incidentId,
                authorizedOperatorHeaders());
        JsonNode incidentNode = detail.path("incident");
        String triggeredAtText = incidentNode.path("triggeredAt").asText();
        String diagnosedAtText = incidentNode.path("diagnosis").path("diagnosedAt").asText();

        assertThat(triggeredAtText).endsWith("Z");
        assertThat(diagnosedAtText).endsWith("Z");
        Instant triggeredAt = Instant.parse(triggeredAtText);
        Instant diagnosedAt = Instant.parse(diagnosedAtText);
        assertThat(diagnosedAt).isAfterOrEqualTo(triggeredAt);
    }

    private void register(
            HttpHeaders headers, String serviceName, String instanceSuffix, int instancePort) {
        Map<String, Object> registration = Map.ofEntries(
                Map.entry("serviceName", serviceName),
                Map.entry("instanceId", instanceId(serviceName, instanceSuffix)),
                Map.entry("hostIp", "127.0.0.1"),
                Map.entry("host", "consumer-" + instanceSuffix),
                Map.entry("port", instancePort),
                Map.entry("pid", 7000),
                Map.entry("runtimeType", "LOCAL_JVM"),
                Map.entry("javaVersion", System.getProperty("java.version")),
                Map.entry("javaVendor", System.getProperty("java.vendor")),
                Map.entry("healthUrl", "http://127.0.0.1:" + instancePort + "/actuator/health"),
                Map.entry("logsUrl", "http://127.0.0.1:" + instancePort + "/pulseops/logs"),
                Map.entry("containerName", ""),
                Map.entry("restartCommand", ""),
                Map.entry("restartWebhookUrl", ""));
        ResponseEntity<Void> response = restTemplate.exchange(
                baseUrl() + "/api/v1/registry/register",
                HttpMethod.POST,
                new HttpEntity<>(registration, headers),
                Void.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    private JsonNode get(String url, HttpHeaders headers) {
        ResponseEntity<JsonNode> response = restTemplate.exchange(
                url, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return response.getBody();
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + port;
    }

    private String instanceId(String serviceName, String suffix) {
        return "LOCAL_JVM:" + serviceName + ":" + suffix;
    }

    private HttpHeaders authorizedConsumerHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-PulseOps-Key", "control-plane-integration-key");
        return headers;
    }

    private HttpHeaders authorizedOperatorHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-PulseOps-Operator-Key", "control-plane-operator-key");
        return headers;
    }
}
