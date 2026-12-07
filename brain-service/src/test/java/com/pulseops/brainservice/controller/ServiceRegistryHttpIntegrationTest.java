package com.pulseops.brainservice.controller;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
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
import org.springframework.http.MediaType;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "pulseops.security.api-key=registration-integration-key",
                "pulseops.security.operator-api-key=registry-operator-key",
                "pulseops.polling.enabled=false",
                "pulseops.ui.open-browser=false",
                "pulseops.ai.enabled=false"
        })
class ServiceRegistryHttpIntegrationTest {

    @Autowired
    private TestRestTemplate restTemplate;

    @LocalServerPort
    private int port;

    @Test
    void registrationReturnsFourHundredForMalformedOrInvalidRequests() {
        String registerUrl = "http://127.0.0.1:" + port + "/api/v1/registry/register";
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-PulseOps-Key", "registration-integration-key");
        headers.setContentType(MediaType.APPLICATION_JSON);

        ResponseEntity<String> malformed = restTemplate.exchange(
                registerUrl,
                HttpMethod.POST,
                new HttpEntity<>("{", headers),
                String.class);
        assertThat(malformed.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(malformed.getBody()).contains("INVALID_REQUEST");

        ResponseEntity<String> missingBody = restTemplate.exchange(
                registerUrl,
                HttpMethod.POST,
                new HttpEntity<>(headers),
                String.class);
        assertThat(missingBody.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        ResponseEntity<String> nullBody = restTemplate.exchange(
                registerUrl,
                HttpMethod.POST,
                new HttpEntity<>("null", headers),
                String.class);
        assertThat(nullBody.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        ResponseEntity<String> invalidFields = restTemplate.exchange(
                registerUrl,
                HttpMethod.POST,
                new HttpEntity<>(Map.of(
                        "serviceName", "",
                        "hostIp", "10.1.0.10",
                        "port", 0,
                        "pid", 7771,
                        "runtimeType", "LOCAL_JVM",
                        "healthUrl", "http://10.1.0.10:0/actuator/health",
                        "logsUrl", "http://10.1.0.10:0/pulseops/logs"), headers),
                String.class);
        assertThat(invalidFields.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(invalidFields.getBody()).contains("VALIDATION_FAILED");

        HttpHeaders unsupportedHeaders = new HttpHeaders();
        unsupportedHeaders.set("X-PulseOps-Key", "registration-integration-key");
        unsupportedHeaders.setContentType(MediaType.TEXT_PLAIN);
        ResponseEntity<String> unsupportedMedia = restTemplate.exchange(
                registerUrl,
                HttpMethod.POST,
                new HttpEntity<>("{}", unsupportedHeaders),
                String.class);
        assertThat(unsupportedMedia.getStatusCode()).isEqualTo(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
    }

    @Test
    void registrationRequiresConsumerKeyAndAcceptsValidRequest() {
        String registerUrl = "http://127.0.0.1:" + port + "/api/v1/registry/register";
        Map<String, Object> payload =
                registration("valid-registry-request", "instance", "10.1.0.12", 18103);
        HttpHeaders noKeyHeaders = new HttpHeaders();
        noKeyHeaders.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<String> unauthorized = restTemplate.exchange(
                registerUrl,
                HttpMethod.POST,
                new HttpEntity<>(payload, noKeyHeaders),
                String.class);
        assertThat(unauthorized.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        HttpHeaders consumerHeaders = new HttpHeaders();
        consumerHeaders.set("X-PulseOps-Key", "registration-integration-key");
        consumerHeaders.setContentType(MediaType.APPLICATION_JSON);
        assertThat(register(consumerHeaders, payload).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(findService(services(operatorHeaders()), "valid-registry-request")
                .path("instances")).hasSize(1);
    }

    @Test
    void registrationHeartbeatAndDeregistrationPreserveIndependentInstances() throws Exception {
        String baseUrl = "http://127.0.0.1:" + port;
        HttpHeaders consumerHeaders = new HttpHeaders();
        consumerHeaders.set("X-PulseOps-Key", "registration-integration-key");
        consumerHeaders.setContentType(org.springframework.http.MediaType.APPLICATION_JSON);
        HttpHeaders operatorHeaders = new HttpHeaders();
        operatorHeaders.set("X-PulseOps-Operator-Key", "registry-operator-key");
        operatorHeaders.setContentType(org.springframework.http.MediaType.APPLICATION_JSON);

        Map<String, Object> first = registration("web-api", "instance-a", "10.1.0.10", 18101);
        ResponseEntity<Void> firstRegistration = register(consumerHeaders, first);
        assertThat(firstRegistration.getStatusCode()).isEqualTo(HttpStatus.OK);

        JsonNode registered = services(operatorHeaders);
        JsonNode service = findService(registered, "web-api");
        assertThat(service.path("instances")).hasSize(1);
        JsonNode firstInstance = service.path("instances").get(0);
        assertThat(firstInstance.path("instanceId").asText()).isEqualTo("LOCAL_JVM:instance-a");
        assertThat(service.path("serviceName").asText()).isEqualTo("web-api");
        assertThat(service.path("hostIp").asText()).isEqualTo("10.1.0.10");
        assertThat(service.path("port").asInt()).isEqualTo(18101);
        assertThat(service.path("pid").asLong()).isEqualTo(7771);
        assertThat(service.path("javaVersion").asText()).isEqualTo(System.getProperty("java.version"));
        assertThat(service.path("javaVendor").asText()).isEqualTo(System.getProperty("java.vendor"));
        Instant firstHeartbeat = Instant.parse(
                firstInstance.path("lastHeartbeatAt").asText());

        Thread.sleep(10);
        assertThat(register(consumerHeaders, first).getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode refreshed = findService(services(operatorHeaders), "web-api");
        assertThat(refreshed.path("instances")).hasSize(1);
        Instant refreshedHeartbeat = Instant.parse(
                refreshed.path("instances").get(0).path("lastHeartbeatAt").asText());
        assertThat(refreshedHeartbeat).isAfter(firstHeartbeat);

        Map<String, Object> restartedAtSameEndpoint =
                new java.util.HashMap<>(
                        registration("web-api", "instance-a-restarted", "10.1.0.10", 18101));
        restartedAtSameEndpoint.put("pid", 9999);
        assertThat(register(consumerHeaders, restartedAtSameEndpoint).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        JsonNode restarted = findService(services(operatorHeaders), "web-api");
        assertThat(restarted.path("instances")).hasSize(1);
        assertThat(restarted.path("instances").get(0).path("instanceId").asText())
                .isEqualTo("LOCAL_JVM:instance-a");
        assertThat(restarted.path("pid").asLong()).isEqualTo(9999);

        Map<String, Object> second = registration("web-api", "instance-b", "10.1.0.11", 18102);
        assertThat(register(consumerHeaders, second).getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode withTwoInstances = findService(services(operatorHeaders), "web-api");
        assertThat(withTwoInstances.path("instances")).hasSize(2);
        assertThat(withTwoInstances.path("activeInstanceId").asText())
                .isEqualTo("LOCAL_JVM:instance-b");

        Map<String, String> deregistration = Map.of(
                "serviceName", "web-api", "instanceId", "LOCAL_JVM:instance-b");
        ResponseEntity<Void> stopped = restTemplate.exchange(
                baseUrl + "/api/v1/registry/deregister",
                HttpMethod.POST,
                new HttpEntity<>(deregistration, consumerHeaders),
                Void.class);
        assertThat(stopped.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode afterDeregister = findService(services(operatorHeaders), "web-api");
        assertThat(afterDeregister.path("instances")).hasSize(1);
        assertThat(afterDeregister.path("activeInstanceId").asText())
                .isEqualTo("LOCAL_JVM:instance-a");
    }

    private ResponseEntity<Void> register(HttpHeaders headers, Map<String, Object> payload) {
        return restTemplate.exchange(
                "http://127.0.0.1:" + port + "/api/v1/registry/register",
                HttpMethod.POST,
                new HttpEntity<>(payload, headers),
                Void.class);
    }

    private HttpHeaders operatorHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-PulseOps-Operator-Key", "registry-operator-key");
        headers.setContentType(MediaType.APPLICATION_JSON);
        return headers;
    }

    private JsonNode services(HttpHeaders headers) {
        ResponseEntity<JsonNode> response = restTemplate.exchange(
                "http://127.0.0.1:" + port + "/api/v1/registry/services",
                HttpMethod.GET,
                new HttpEntity<>(headers),
                JsonNode.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return response.getBody();
    }

    private JsonNode findService(JsonNode services, String serviceName) {
        for (JsonNode service : services) {
            if (serviceName.equals(service.path("serviceName").asText())) {
                return service;
            }
        }
        throw new AssertionError("Service was not registered: " + serviceName);
    }

    private Map<String, Object> registration(
            String serviceName, String instanceId, String hostIp, int instancePort) {
        return Map.ofEntries(
                Map.entry("serviceName", serviceName),
                Map.entry("instanceId", "LOCAL_JVM:" + instanceId),
                Map.entry("hostIp", hostIp),
                Map.entry("host", "consumer-" + instanceId),
                Map.entry("port", instancePort),
                Map.entry("pid", 7771),
                Map.entry("runtimeType", "LOCAL_JVM"),
                Map.entry("javaVersion", System.getProperty("java.version")),
                Map.entry("javaVendor", System.getProperty("java.vendor")),
                Map.entry("healthUrl", "http://" + hostIp + ":" + instancePort + "/actuator/health"),
                Map.entry("logsUrl", "http://" + hostIp + ":" + instancePort + "/pulseops/logs"),
                Map.entry("containerName", ""),
                Map.entry("restartCommand", ""),
                Map.entry("restartWebhookUrl", ""));
    }
}
