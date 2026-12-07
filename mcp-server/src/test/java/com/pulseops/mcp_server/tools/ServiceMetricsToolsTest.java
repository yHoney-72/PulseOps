package com.pulseops.mcp_server.tools;

import com.pulseops.mcp_server.config.PulseOpsServicesProperties;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class ServiceMetricsToolsTest {
    private static final String EUREKA_USERNAME = "test-eureka-user";
    private static final String EUREKA_PASSWORD = "test-eureka-password";

    @Test
    void eurekaMetricUsesConfiguredBasicCredentials() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        PulseOpsServicesProperties properties = new PulseOpsServicesProperties(
                Map.of("eureka-server", "http://eureka"),
                new PulseOpsServicesProperties.Metrics(Set.of("jvm.memory.used")),
                Map.of(), null, null, "..");
        String basicCredentials = Base64.getEncoder().encodeToString(
                (EUREKA_USERNAME + ":" + EUREKA_PASSWORD).getBytes(StandardCharsets.UTF_8));
        server.expect(requestTo("http://eureka/actuator/metrics/jvm.memory.used"))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Basic " + basicCredentials))
                .andRespond(withSuccess("{\"name\":\"jvm.memory.used\"}",
                        MediaType.APPLICATION_JSON));

        assertEquals("{\"name\":\"jvm.memory.used\"}",
                new ServiceMetricsTools(builder, properties, "monitoring-test-token",
                        EUREKA_USERNAME, EUREKA_PASSWORD)
                        .getServiceMetric("eureka-server", "jvm.memory.used"));
        server.verify();
    }

    @Test
    void otherServiceMetricsUseMonitoringBearerToken() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        PulseOpsServicesProperties properties = new PulseOpsServicesProperties(
                Map.of("order-service", "http://order"),
                new PulseOpsServicesProperties.Metrics(Set.of("jvm.memory.used")),
                Map.of(), null, null, "..");
        server.expect(requestTo("http://order/actuator/metrics/jvm.memory.used"))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer monitoring-test-token"))
                .andRespond(withSuccess("{\"name\":\"jvm.memory.used\"}",
                        MediaType.APPLICATION_JSON));

        assertEquals("{\"name\":\"jvm.memory.used\"}",
                new ServiceMetricsTools(builder, properties, "monitoring-test-token",
                        EUREKA_USERNAME, EUREKA_PASSWORD)
                        .getServiceMetric("order-service", "jvm.memory.used"));
        server.verify();
    }

    @Test
    void eurekaMetricsFailClosedWhenCredentialsAreMissing() {
        PulseOpsServicesProperties properties = new PulseOpsServicesProperties(
                Map.of("eureka-server", "http://eureka"),
                new PulseOpsServicesProperties.Metrics(Set.of("jvm.memory.used")),
                Map.of(), null, null, "..");

        assertEquals("Eureka credentials are not configured",
                new ServiceMetricsTools(RestClient.builder(), properties, "monitoring-test-token",
                        EUREKA_USERNAME, "")
                        .getServiceMetric("eureka-server", "jvm.memory.used"));
    }

    @Test
    void disallowedMetricIsRejected() {
        PulseOpsServicesProperties properties = new PulseOpsServicesProperties(
                Map.of("eureka-server", "http://eureka"),
                new PulseOpsServicesProperties.Metrics(Set.of("jvm.memory.used")),
                Map.of(), null, null, "..");

        assertEquals("Metric is not allowed: secrets",
                new ServiceMetricsTools(RestClient.builder(), properties, "", EUREKA_USERNAME, "")
                        .getServiceMetric("eureka-server", "secrets"));
    }
}
