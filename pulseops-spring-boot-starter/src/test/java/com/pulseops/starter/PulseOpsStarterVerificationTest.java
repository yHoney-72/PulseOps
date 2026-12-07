package com.pulseops.starter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.pulseops.starter.agent.PulseOpsRegistrationAgent;
import com.pulseops.starter.annotation.EnablePulseOps;
import com.pulseops.starter.chaos.PulseOpsChaosService;
import com.pulseops.starter.config.PulseOpsAutoConfiguration;
import com.pulseops.starter.healing.PulseOpsLiveHealingService;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

@SpringBootTest(
        classes = PulseOpsStarterVerificationTest.TestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "pulseops.server-url=http://localhost:0",
                "pulseops.security.api-key=verification-test-key",
                "pulseops.security.operator-api-key=verification-operator-key",
                "pulseops.security.actuator-token=actuator-test-token",
                "pulseops.quickstart.enabled=false",
                "spring.application.name=test-service"
        })
class PulseOpsStarterVerificationTest {

    private static final Logger log =
            LoggerFactory.getLogger(PulseOpsStarterVerificationTest.class);

    @Autowired
    private ApplicationContext applicationContext;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private PulseOpsLiveHealingService healingService;

    @LocalServerPort
    private int port;

    @Test
    void autoConfigurationBeansAndCoreEndpointsWork() throws Exception {
        assertNotNull(applicationContext.getBean(PulseOpsAutoConfiguration.class));
        assertNotNull(applicationContext.getBean(PulseOpsRegistrationAgent.class));
        assertNotNull(applicationContext.getBean(PulseOpsChaosService.class));
        assertNotNull(applicationContext.getBean(PulseOpsLiveHealingService.class));

        log.info("PULSEOPS_TEST_LOG_LINE");

        ResponseEntity<String> logs =
                restTemplate.exchange("/pulseops/logs?lines=50", HttpMethod.GET,
                        pulseOpsRequest(null), String.class);
        assertEquals(HttpStatus.OK, logs.getStatusCode());
        assertTrue(logs.getBody() != null && logs.getBody().contains("PULSEOPS_TEST_LOG_LINE"));

        ResponseEntity<Map> runtime =
                restTemplate.exchange("/pulseops/runtime", HttpMethod.GET,
                        pulseOpsRequest(null), Map.class);
        assertEquals(HttpStatus.OK, runtime.getStatusCode());
        assertNotNull(runtime.getBody());
        assertTrue(List.of("LOCAL_JVM", "DOCKER", "KUBERNETES", "SYSTEMD")
                .contains(runtime.getBody().get("runtimeType")));
        assertEquals("test-service", runtime.getBody().get("serviceName"));
        assertTrue(((Number) runtime.getBody().get("pid")).longValue() > 0);

        ResponseEntity<String> metricsWithoutKey =
                restTemplate.getForEntity("/pulseops/metrics", String.class);
        assertEquals(HttpStatus.UNAUTHORIZED, metricsWithoutKey.getStatusCode());

        ResponseEntity<String> unauthenticatedLogs =
                restTemplate.getForEntity("/pulseops/logs", String.class);
        assertEquals(HttpStatus.UNAUTHORIZED, unauthenticatedLogs.getStatusCode());
        ResponseEntity<String> wrongKeyRuntime = restTemplate.exchange(
                "/pulseops/runtime", HttpMethod.GET,
                pulseOpsRequestWithKey(null, "consumer-key"), String.class);
        assertEquals(HttpStatus.UNAUTHORIZED, wrongKeyRuntime.getStatusCode());

        ResponseEntity<String> unauthenticatedPrometheus =
                restTemplate.getForEntity("/actuator/prometheus", String.class);
        assertEquals(HttpStatus.UNAUTHORIZED, unauthenticatedPrometheus.getStatusCode());
        HttpHeaders actuatorHeaders = new HttpHeaders();
        actuatorHeaders.setBearerAuth("actuator-test-token");
        ResponseEntity<String> authenticatedPrometheus =
                restTemplate.exchange("/actuator/prometheus", HttpMethod.GET,
                        new HttpEntity<>(actuatorHeaders), String.class);
        assertEquals(HttpStatus.NOT_FOUND, authenticatedPrometheus.getStatusCode());

        ResponseEntity<String> health =
                restTemplate.getForEntity("/actuator/health", String.class);
        assertEquals(HttpStatus.OK, health.getStatusCode());

        HttpEntity<Map<String, Object>> flushRequest =
                operatorRequest(Map.of("action", "FLUSH_CACHE"));
        ResponseEntity<Map> flush =
                restTemplate.postForEntity("/pulseops/heal", flushRequest, Map.class);
        assertEquals(HttpStatus.OK, flush.getStatusCode());
        assertNotNull(flush.getBody());
        assertTrue(flush.getBody().containsKey("heapBeforeMb"));
        assertTrue(flush.getBody().containsKey("heapAfterMb"));

        HttpEntity<Map<String, Object>> throttleRequest =
                operatorRequest(Map.of("action", "THROTTLE", "value", 1));
        ResponseEntity<Map> throttle =
                restTemplate.postForEntity("/pulseops/heal", throttleRequest, Map.class);
        assertEquals(HttpStatus.OK, throttle.getStatusCode());
        assertEquals(1, ((Number) throttle.getBody().get("maxConcurrentRequests")).intValue());
        assertEquals(1, healingService.getThrottleSemaphore().availablePermits());

        ExecutorService executor = Executors.newFixedThreadPool(8);
        try {
            List<CompletableFuture<ResponseEntity<String>>> requests = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                requests.add(CompletableFuture.supplyAsync(
                        () -> restTemplate.getForEntity("/throttle-probe", String.class),
                        executor));
            }
            boolean throttled = false;
            for (CompletableFuture<ResponseEntity<String>> request : requests) {
                ResponseEntity<String> response = request.get();
                if (response.getStatusCode().value() == 429) {
                    throttled = true;
                    break;
                }
            }
            assertTrue(throttled, "Traffic throttle should reject concurrent probe requests");
        } finally {
            executor.shutdownNow();
        }

        HttpEntity<Map<String, Object>> resetRequest =
                operatorRequest(Map.of("action", "RESET"));
        ResponseEntity<Map> reset =
                restTemplate.postForEntity("/pulseops/heal", resetRequest, Map.class);
        assertEquals(HttpStatus.OK, reset.getStatusCode());
        assertEquals(PulseOpsLiveHealingService.DEFAULT_MAX_CONCURRENT_REQUESTS,
                ((Number) reset.getBody().get("maxConcurrentRequests")).intValue());

        ResponseEntity<String> restored =
                restTemplate.exchange("/pulseops/runtime", HttpMethod.GET,
                        pulseOpsRequest(null), String.class);
        assertEquals(HttpStatus.OK, restored.getStatusCode());
    }

    private static <T> HttpEntity<T> pulseOpsRequest(T body) {
        return pulseOpsRequestWithKey(body, "verification-test-key");
    }

    private static <T> HttpEntity<T> operatorRequest(T body) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-PulseOps-Operator-Key", "verification-operator-key");
        return new HttpEntity<>(body, headers);
    }

    private static <T> HttpEntity<T> pulseOpsRequestWithKey(T body, String key) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-PulseOps-Key", key);
        return new HttpEntity<>(body, headers);
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnablePulseOps
    static class TestApplication {
    }
}
