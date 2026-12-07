package com.pulseops.apigateway;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.reactive.server.WebTestClient;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "pulseops.security.actuator-token=gateway-monitor-test-token",
                "eureka.client.enabled=false",
                "management.prometheus.metrics.export.enabled=true"
        })
@AutoConfigureWebTestClient
class ApiGatewayApplicationTests {

    @Autowired
    private WebTestClient webTestClient;

    @Test
    void contextLoads() {
    }

    @Test
    void actuatorHealthIsPublicButMetricsRequireBearerToken() {
        webTestClient.get().uri("/actuator/health")
                .exchange()
                .expectStatus().isOk();

        webTestClient.get().uri("/actuator/prometheus")
                .exchange()
                .expectStatus().isUnauthorized();

        webTestClient.get().uri("/actuator/prometheus")
                .headers(headers -> headers.setBearerAuth("gateway-monitor-test-token"))
                .exchange()
                .expectStatus().isOk();

        webTestClient.get().uri("/actuator/metrics/jvm.memory.used")
                .headers(headers -> headers.setBearerAuth("gateway-monitor-test-token"))
                .exchange()
                .expectStatus().isOk();
    }
}
