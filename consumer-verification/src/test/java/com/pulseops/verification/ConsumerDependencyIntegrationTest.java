package com.pulseops.verification;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.application.name=independent-consumer",
                "pulseops.security.api-key=consumer-verification-key",
                "pulseops.security.operator-api-key=consumer-verification-operator-key",
                "pulseops.security.actuator-token=consumer-verification-metrics-token",
                "consumer.verification.control-key=consumer-health-control-key",
                "pulseops.runtime-type=LOCAL_JVM",
                "pulseops.registration.heartbeat-interval-ms=1000",
                "pulseops.observability.collection-interval-ms=1000",
                "pulseops.quickstart.enabled=false"
        })
@ActiveProfiles("verification")
class ConsumerDependencyIntegrationTest {

    private static final String API_KEY = "consumer-verification-key";
    private static final String OPERATOR_KEY = "consumer-verification-operator-key";
    private static final String METRICS_TOKEN = "consumer-verification-metrics-token";
    private static final String HEALTH_CONTROL_KEY = "consumer-health-control-key";
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final CountDownLatch HEARTBEATS = new CountDownLatch(3);
    private static final CountDownLatch OBSERVABILITY_RETRIED = new CountDownLatch(1);
    private static final CountDownLatch HTTP_METRIC_SNAPSHOT = new CountDownLatch(1);
    private static final AtomicInteger OBSERVABILITY_REQUEST_COUNT = new AtomicInteger();
    private static final List<Map<String, Object>> REGISTRATIONS =
            Collections.synchronizedList(new ArrayList<>());
    private static final List<Map<String, Object>> OBSERVABILITY_SNAPSHOTS =
            Collections.synchronizedList(new ArrayList<>());
    private static final List<String> REGISTRATION_KEYS =
            Collections.synchronizedList(new ArrayList<>());
    private static final AtomicServer CONTROL_PLANE = startControlPlane();

    @Autowired
    private TestRestTemplate restTemplate;

    @LocalServerPort
    private int port;

    @DynamicPropertySource
    static void controlPlaneProperties(DynamicPropertyRegistry registry) {
        registry.add("pulseops.server-url", CONTROL_PLANE::baseUrl);
    }

    @Test
    void installedStarterRegistersIdentityAndObservabilityWithoutConsumerIntegrationCode()
            throws Exception {
        assertThat(HEARTBEATS.await(8, TimeUnit.SECONDS)).isTrue();
        assertThat(port).isPositive();

        Map<String, Object> initial = REGISTRATIONS.get(0);
        assertThat(initial.get("serviceName")).isEqualTo("independent-consumer");
        assertThat(initial.get("port")).isEqualTo(port);
        assertThat(((Number) initial.get("pid")).longValue())
                .isEqualTo(ProcessHandle.current().pid());
        assertThat(initial.get("runtimeType")).isEqualTo("LOCAL_JVM");
        assertThat(initial.get("hostIp")).isEqualTo("127.0.0.1");
        assertThat(String.valueOf(initial.get("host"))).isNotBlank();
        assertThat(initial.get("javaVersion")).isEqualTo(System.getProperty("java.version"));
        assertThat(initial.get("javaVendor")).isEqualTo(System.getProperty("java.vendor"));
        assertThat(initial.get("healthUrl"))
                .isEqualTo("http://127.0.0.1:" + port + "/actuator/health");
        assertThat(initial.get("logsUrl"))
                .isEqualTo("http://127.0.0.1:" + port + "/pulseops/logs");
        String instanceId = String.valueOf(initial.get("instanceId"));
        assertThat(instanceId)
                .matches("LOCAL_JVM:[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
        assertThat(REGISTRATIONS).allSatisfy(payload ->
                assertThat(payload.get("instanceId")).isEqualTo(instanceId));
        assertThat(REGISTRATION_KEYS).containsOnly(API_KEY);

        HttpHeaders headers = new HttpHeaders();
        headers.set("X-PulseOps-Key", API_KEY);
        ResponseEntity<Map> metricsEndpoint = restTemplate.exchange(
                "/pulseops/metrics", HttpMethod.GET, new HttpEntity<>(headers), Map.class);
        assertThat(metricsEndpoint.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(metricsEndpoint.getBody()).containsKeys(
                "schemaVersion", "serviceName", "instanceId", "collectedAt", "metrics");
        assertThat(metricsEndpoint.getBody().get("serviceName")).isEqualTo("independent-consumer");
        assertThat(metricsEndpoint.getBody().get("instanceId")).isEqualTo(instanceId);
        Map<?, ?> exposedMetrics = (Map<?, ?>) metricsEndpoint.getBody().get("metrics");
        assertThat(exposedMetrics.containsKey("jvm.memory.heap.used.bytes")).isTrue();
        assertThat(exposedMetrics.containsKey("jvm.threads.live")).isTrue();

        assertThat(OBSERVABILITY_RETRIED.await(8, TimeUnit.SECONDS)).isTrue();
        assertThat(OBSERVABILITY_REQUEST_COUNT.get()).isGreaterThanOrEqualTo(2);
        assertThat(HTTP_METRIC_SNAPSHOT.await(5, TimeUnit.SECONDS)).isTrue();
        Map<String, Object> observabilityWithRequests;
        synchronized (OBSERVABILITY_SNAPSHOTS) {
            observabilityWithRequests = OBSERVABILITY_SNAPSHOTS.stream()
                    .filter(snapshot -> ((Map<?, ?>) snapshot.get("metrics"))
                            .containsKey("http.server.requests.count"))
                    .findFirst()
                    .orElse(null);
        }
        assertThat(observabilityWithRequests).isNotNull();
        assertThat(observabilityWithRequests.get("schemaVersion")).isEqualTo(1);
        assertThat(observabilityWithRequests.get("serviceName")).isEqualTo("independent-consumer");
        assertThat(observabilityWithRequests.get("instanceId")).isEqualTo(instanceId);
        assertThat(observabilityWithRequests.get("collectedAt")).isNotNull();
        Map<?, ?> sentMetrics = (Map<?, ?>) observabilityWithRequests.get("metrics");
        assertThat(sentMetrics.containsKey("jvm.memory.heap.used.bytes")).isTrue();

        ResponseEntity<String> runtime = restTemplate.exchange(
                "/pulseops/runtime", HttpMethod.GET, new HttpEntity<>(headers), String.class);
        assertThat(runtime.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(runtime.getBody())
                .contains("\"serviceName\":\"independent-consumer\"")
                .contains("\"pid\":");

        for (String endpoint : List.of(
                "/pulseops/runtime", "/pulseops/logs", "/pulseops/exceptions", "/pulseops/metrics")) {
            ResponseEntity<String> unauthorized = restTemplate.getForEntity(endpoint, String.class);
            assertThat(unauthorized.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        }
        assertThat(restTemplate.getForEntity("/actuator/health", String.class).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(restTemplate.getForEntity("/actuator/prometheus", String.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        HttpHeaders monitoringHeaders = new HttpHeaders();
        monitoringHeaders.setBearerAuth(METRICS_TOKEN);
        assertThat(restTemplate.exchange(
                "/actuator/metrics", HttpMethod.GET,
                new HttpEntity<>(monitoringHeaders), String.class).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        ResponseEntity<String> consumerCannotAccessChaos = restTemplate.exchange(
                "/pulseops/chaos",
                HttpMethod.GET,
                new HttpEntity<>(headers),
                String.class);
        assertThat(consumerCannotAccessChaos.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        HttpHeaders operatorHeaders = new HttpHeaders();
        operatorHeaders.set("X-PulseOps-Operator-Key", OPERATOR_KEY);
        ResponseEntity<String> operatorCanReadChaosStatus = restTemplate.exchange(
                "/pulseops/chaos",
                HttpMethod.GET,
                new HttpEntity<>(operatorHeaders),
                String.class);
        assertThat(operatorCanReadChaosStatus.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(restTemplate.exchange(
                "/pulseops/logs?lines=10", HttpMethod.GET, new HttpEntity<>(headers), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(restTemplate.exchange(
                "/pulseops/exceptions", HttpMethod.GET, new HttpEntity<>(headers), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.OK);

        assertThat(restTemplate.postForEntity(
                "/verification/health/down", HttpEntity.EMPTY, String.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        HttpHeaders testControlHeaders = new HttpHeaders();
        testControlHeaders.set("X-Consumer-Test-Control-Key", HEALTH_CONTROL_KEY);
        assertThat(restTemplate.exchange(
                "/verification/health/down", HttpMethod.POST,
                new HttpEntity<>(testControlHeaders), String.class).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(restTemplate.getForEntity("/actuator/health", String.class).getBody())
                .contains("\"status\":\"DOWN\"");
        assertThat(restTemplate.exchange(
                "/verification/health/up", HttpMethod.POST,
                new HttpEntity<>(testControlHeaders), String.class).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(restTemplate.getForEntity("/actuator/health", String.class).getBody())
                .contains("\"status\":\"UP\"");
    }

    @AfterAll
    static void stopControlPlane() {
        CONTROL_PLANE.stop();
    }

    private static AtomicServer startControlPlane() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/api/v1/registry/register", exchange -> {
                REGISTRATION_KEYS.add(exchange.getRequestHeaders().getFirst("X-PulseOps-Key"));
                REGISTRATIONS.add(OBJECT_MAPPER.readValue(exchange.getRequestBody(),
                        new TypeReference<>() {}));
                exchange.sendResponseHeaders(200, -1);
                exchange.close();
                HEARTBEATS.countDown();
            });
            server.createContext("/api/v1/observability/snapshots", exchange -> {
                assertThat(exchange.getRequestHeaders().getFirst("X-PulseOps-Key"))
                        .isEqualTo(API_KEY);
                Map<String, Object> snapshot = OBJECT_MAPPER.readValue(exchange.getRequestBody(),
                        new TypeReference<>() {});
                OBSERVABILITY_SNAPSHOTS.add(snapshot);
                if (((Map<?, ?>) snapshot.get("metrics"))
                        .containsKey("http.server.requests.count")) {
                    HTTP_METRIC_SNAPSHOT.countDown();
                }
                int attempt = OBSERVABILITY_REQUEST_COUNT.incrementAndGet();
                exchange.sendResponseHeaders(attempt == 1 ? 503 : 202, -1);
                exchange.close();
                if (attempt >= 2) {
                    OBSERVABILITY_RETRIED.countDown();
                }
            });
            server.createContext("/api/v1/system/status", exchange -> {
                exchange.sendResponseHeaders(404, -1);
                exchange.close();
            });
            server.start();
            return new AtomicServer(server);
        } catch (IOException exception) {
            throw new ExceptionInInitializerError(exception);
        }
    }

    private record AtomicServer(HttpServer server) {
        String baseUrl() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        void stop() {
            server.stop(0);
        }
    }
}
