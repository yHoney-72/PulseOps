package com.pulseops.brainservice.controller;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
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
                "pulseops.security.api-key=observability-integration-key",
                "pulseops.security.operator-api-key=observability-operator-key",
                "pulseops.polling.enabled=false",
                "pulseops.ui.open-browser=false",
                "pulseops.ai.enabled=false"
        })
class ObservabilityHttpIntegrationTest {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @LocalServerPort
    private int port;

    @Test
    void acceptsAuthenticatedSnapshotsOnlyForTheirRegisteredServiceInstance() throws Exception {
        String baseUrl = "http://127.0.0.1:" + port;
        String serviceName = "metrics-consumer";
        String instanceId = "LOCAL_JVM:metrics-instance";
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-PulseOps-Key", "observability-integration-key");
        HttpHeaders operatorHeaders = new HttpHeaders();
        operatorHeaders.setContentType(MediaType.APPLICATION_JSON);
        operatorHeaders.set("X-PulseOps-Operator-Key", "observability-operator-key");

        assertThat(postRegistration(baseUrl, headers, serviceName, instanceId).getStatusCode())
                .isEqualTo(HttpStatus.OK);

        String body = objectMapper.writeValueAsString(Map.of(
                "schemaVersion", 1,
                "serviceName", serviceName,
                "instanceId", instanceId,
                "collectedAt", Instant.now().toString(),
                "metrics", Map.of(
                        "jvm.memory.heap.used.bytes", 123456.0,
                        "http.server.requests.count", 8.0)));
        ResponseEntity<Void> unauthorized = restTemplate.exchange(
                baseUrl + "/api/v1/observability/snapshots",
                HttpMethod.POST,
                new HttpEntity<>(body, jsonHeaders()),
                Void.class);
        assertThat(unauthorized.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        ResponseEntity<Void> accepted = restTemplate.exchange(
                baseUrl + "/api/v1/observability/snapshots",
                HttpMethod.POST,
                new HttpEntity<>(body, headers),
                Void.class);
        assertThat(accepted.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);

        ResponseEntity<JsonNode> unauthorizedRead = restTemplate.exchange(
                baseUrl + "/api/v1/observability/snapshots/" + instanceId,
                HttpMethod.GET,
                new HttpEntity<>(jsonHeaders()),
                JsonNode.class);
        assertThat(unauthorizedRead.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        ResponseEntity<JsonNode> stored = restTemplate.exchange(
                baseUrl + "/api/v1/observability/snapshots/" + instanceId,
                HttpMethod.GET,
                new HttpEntity<>(operatorHeaders),
                JsonNode.class);
        assertThat(stored.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(stored.getBody().path("serviceName").asText()).isEqualTo(serviceName);
        assertThat(stored.getBody().path("instanceId").asText()).isEqualTo(instanceId);
        assertThat(stored.getBody().path("metrics").path("http.server.requests.count").asDouble())
                .isEqualTo(8.0);

        ResponseEntity<JsonNode> history = restTemplate.exchange(
                baseUrl + "/api/v1/observability/history?serviceName=" + serviceName,
                HttpMethod.GET,
                new HttpEntity<>(operatorHeaders),
                JsonNode.class);
        assertThat(history.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(history.getBody()).hasSize(1);
        assertThat(history.getBody().get(0).path("metrics")
                .path("jvm.memory.heap.used.bytes").asDouble()).isEqualTo(123456.0);

        String mismatchedService = body.replace(serviceName, "some-other-service");
        ResponseEntity<Void> mismatch = restTemplate.exchange(
                baseUrl + "/api/v1/observability/snapshots",
                HttpMethod.POST,
                new HttpEntity<>(mismatchedService, headers),
                Void.class);
        assertThat(mismatch.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void rejectsUnsupportedSchemaAndOversizedSnapshot() throws Exception {
        String baseUrl = "http://127.0.0.1:" + port;
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-PulseOps-Key", "observability-integration-key");

        String unsupported = objectMapper.writeValueAsString(Map.of(
                "schemaVersion", 2,
                "serviceName", "metrics-consumer",
                "instanceId", "LOCAL_JVM:unknown",
                "collectedAt", Instant.now().toString(),
                "metrics", Map.of("jvm.threads.live", 2.0)));
        ResponseEntity<Void> invalid = restTemplate.exchange(
                baseUrl + "/api/v1/observability/snapshots",
                HttpMethod.POST,
                new HttpEntity<>(unsupported, headers),
                Void.class);
        assertThat(invalid.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        String oversized = "{\"unused\":\"" + "x".repeat(70 * 1024) + "\"}";
        ResponseEntity<Void> tooLarge = restTemplate.exchange(
                baseUrl + "/api/v1/observability/snapshots",
                HttpMethod.POST,
                new HttpEntity<>(oversized, headers),
                Void.class);
        assertThat(tooLarge.getStatusCode()).isEqualTo(HttpStatus.PAYLOAD_TOO_LARGE);
    }

    @Test
    void acceptsMicrometerUnavailableSentinelButRejectsOtherNegativeMetrics() throws Exception {
        String baseUrl = "http://127.0.0.1:" + port;
        String serviceName = "micrometer-sentinel-consumer";
        String instanceId = "LOCAL_JVM:sentinel-instance";
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-PulseOps-Key", "observability-integration-key");
        HttpHeaders operatorHeaders = new HttpHeaders();
        operatorHeaders.set("X-PulseOps-Operator-Key", "observability-operator-key");

        assertThat(postRegistration(baseUrl, headers, serviceName, instanceId).getStatusCode())
                .isEqualTo(HttpStatus.OK);

        String validWithSentinel = objectMapper.writeValueAsString(Map.of(
                "schemaVersion", 1,
                "serviceName", serviceName,
                "instanceId", instanceId,
                "collectedAt", Instant.now().toString(),
                "metrics", Map.of(
                        "jvm.memory.heap.used.bytes", 123456.0,
                        "jvm.memory.nonheap.max.bytes", -1.0,
                        "system.cpu.usage", -1.0)));
        ResponseEntity<Void> accepted = restTemplate.exchange(
                baseUrl + "/api/v1/observability/snapshots",
                HttpMethod.POST,
                new HttpEntity<>(validWithSentinel, headers),
                Void.class);
        assertThat(accepted.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);

        ResponseEntity<JsonNode> stored = restTemplate.exchange(
                baseUrl + "/api/v1/observability/snapshots/" + instanceId,
                HttpMethod.GET,
                new HttpEntity<>(operatorHeaders),
                JsonNode.class);
        assertThat(stored.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(stored.getBody().path("metrics").path("jvm.memory.nonheap.max.bytes").asDouble())
                .isEqualTo(-1.0);

        for (double invalidValue : new double[] { -2.0, -0.5 }) {
            String invalidNegative = objectMapper.writeValueAsString(Map.of(
                    "schemaVersion", 1,
                    "serviceName", serviceName,
                    "instanceId", instanceId,
                    "collectedAt", Instant.now().toString(),
                    "metrics", Map.of("jvm.threads.live", invalidValue)));
            ResponseEntity<Void> rejected = restTemplate.exchange(
                    baseUrl + "/api/v1/observability/snapshots",
                    HttpMethod.POST,
                    new HttpEntity<>(invalidNegative, headers),
                    Void.class);
            assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        }
    }

    @Test
    void acceptsFreshDockerSnapshotAfterAnotherRuntimeRegistersTheSameService() throws Exception {
        String baseUrl = "http://127.0.0.1:" + port;
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-PulseOps-Key", "observability-integration-key");
        HttpHeaders operatorHeaders = new HttpHeaders();
        operatorHeaders.set("X-PulseOps-Operator-Key", "observability-operator-key");

        String dockerInstanceId = "DOCKER:metrics-container";
        assertThat(postRegistration(baseUrl, headers, "multi-runtime-consumer",
                dockerInstanceId, "172.17.0.2", 18112, "DOCKER").getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(postRegistration(baseUrl, headers, "multi-runtime-consumer",
                "LOCAL_JVM:metrics-instance", "127.0.0.1", 18113, "LOCAL_JVM").getStatusCode())
                .isEqualTo(HttpStatus.OK);

        String body = objectMapper.writeValueAsString(Map.of(
                "schemaVersion", 1,
                "serviceName", "multi-runtime-consumer",
                "instanceId", dockerInstanceId,
                "collectedAt", Instant.now().toString(),
                "metrics", Map.of(
                        "jvm.memory.heap.used.bytes", 123456.0,
                        "jvm.gc.collections.count", 8.0,
                        "system.memory.total.bytes", 1.0e10,
                        "system.cpu.usage", 0.25,
                        "process.cpu.usage", 0.1,
                        "jvm.threads.live", 12.0)));

        ResponseEntity<Void> accepted = restTemplate.exchange(
                baseUrl + "/api/v1/observability/snapshots",
                HttpMethod.POST,
                new HttpEntity<>(body, headers),
                Void.class);
        assertThat(accepted.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);

        ResponseEntity<JsonNode> stored = restTemplate.exchange(
                baseUrl + "/api/v1/observability/snapshots/" + dockerInstanceId,
                HttpMethod.GET,
                new HttpEntity<>(operatorHeaders),
                JsonNode.class);
        assertThat(stored.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(stored.getBody().path("metrics").path("jvm.memory.heap.used.bytes").asDouble())
                .isEqualTo(123456.0);
        assertThat(stored.getBody().path("metrics").path("jvm.gc.collections.count").asDouble())
                .isEqualTo(8.0);
        assertThat(stored.getBody().path("metrics").path("system.memory.total.bytes").asDouble())
                .isEqualTo(1.0e10);
        assertThat(stored.getBody().path("metrics").path("system.cpu.usage").asDouble())
                .isEqualTo(0.25);
        assertThat(stored.getBody().path("metrics").path("process.cpu.usage").asDouble())
                .isEqualTo(0.1);
    }

    @Test
    void historyReturnsEmptyListWhenValidRangeIsOlderThanSevenDaysOverHttp() {
        String baseUrl = "http://127.0.0.1:" + port;
        HttpHeaders operatorHeaders = new HttpHeaders();
        operatorHeaders.set("X-PulseOps-Operator-Key", "observability-operator-key");

        Instant now = Instant.now();
        Instant fromOlder = now.minusSeconds(10L * 24 * 3600);
        Instant toOlder = now.minusSeconds(8L * 24 * 3600);

        ResponseEntity<JsonNode> oldRangeResponse = restTemplate.exchange(
                baseUrl + "/api/v1/observability/history?from=" + fromOlder + "&to=" + toOlder,
                HttpMethod.GET,
                new HttpEntity<>(operatorHeaders),
                JsonNode.class);
        assertThat(oldRangeResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(oldRangeResponse.getBody()).isNotNull();
        assertThat(oldRangeResponse.getBody().isArray()).isTrue();
        assertThat(oldRangeResponse.getBody()).isEmpty();

        ResponseEntity<String> invertedRangeResponse = restTemplate.exchange(
                baseUrl + "/api/v1/observability/history?from=" + now + "&to=" + now.minusSeconds(60),
                HttpMethod.GET,
                new HttpEntity<>(operatorHeaders),
                String.class);
        assertThat(invertedRangeResponse.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    private ResponseEntity<Void> postRegistration(
            String baseUrl, HttpHeaders headers, String serviceName, String instanceId) {
        return postRegistration(
                baseUrl, headers, serviceName, instanceId, "127.0.0.1", 18111, "LOCAL_JVM");
    }

    private ResponseEntity<Void> postRegistration(
            String baseUrl,
            HttpHeaders headers,
            String serviceName,
            String instanceId,
            String hostIp,
            int port,
            String runtimeType) {
        Map<String, Object> registration = Map.ofEntries(
                Map.entry("serviceName", serviceName),
                Map.entry("instanceId", instanceId),
                Map.entry("hostIp", hostIp),
                Map.entry("host", "metrics-consumer"),
                Map.entry("port", port),
                Map.entry("pid", 12345),
                Map.entry("runtimeType", runtimeType),
                Map.entry("healthUrl", "http://" + hostIp + ":" + port + "/actuator/health"),
                Map.entry("logsUrl", "http://" + hostIp + ":" + port + "/pulseops/logs"),
                Map.entry("containerName", ""),
                Map.entry("restartCommand", ""),
                Map.entry("restartWebhookUrl", ""));
        return restTemplate.exchange(
                baseUrl + "/api/v1/registry/register",
                HttpMethod.POST,
                new HttpEntity<>(registration, headers),
                Void.class);
    }

    private HttpHeaders jsonHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        return headers;
    }
}
