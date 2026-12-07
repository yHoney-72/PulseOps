package com.pulseops.eurekaserver;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "pulseops.eureka.security.enabled=true",
                "pulseops.eureka.security.username=test-eureka-user",
                "pulseops.eureka.security.password=test-eureka-password-123456789012"
        })
class EurekaServerApplicationTests {

    @Autowired
    private TestRestTemplate restTemplate;

    @BeforeEach
    void clearTestRegistration() {
        restTemplate.withBasicAuth(
                        "test-eureka-user", "test-eureka-password-123456789012")
                .delete("/eureka/apps/TEST-PULSEOPS/test-pulseops-instance");
    }

    @Test
    void contextLoads() {
    }

    @Test
    void registryAndMetricsRequireAuthenticationAndAllowConfiguredClients() {
        ResponseEntity<String> anonymousDiscovery =
                restTemplate.getForEntity("/eureka/apps", String.class);
        assertThat(anonymousDiscovery.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        HttpHeaders registrationHeaders = new HttpHeaders();
        registrationHeaders.setContentType(MediaType.APPLICATION_JSON);
        String registration = """
                {
                  "instance": {
                    "instanceId": "test-pulseops-instance",
                    "hostName": "localhost",
                    "app": "TEST-PULSEOPS",
                    "ipAddr": "127.0.0.1",
                    "status": "UP",
                    "port": {"$": 8081, "@enabled": "true"},
                    "dataCenterInfo": {
                      "@class": "com.netflix.appinfo.InstanceInfo$DefaultDataCenterInfo",
                      "name": "MyOwn"
                    }
                  }
                }
                """;
        ResponseEntity<String> anonymousRegistration = restTemplate.exchange(
                "/eureka/apps/TEST-PULSEOPS",
                HttpMethod.POST,
                new HttpEntity<>(registration, registrationHeaders),
                String.class);
        assertThat(anonymousRegistration.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        TestRestTemplate authenticatedClient =
                restTemplate.withBasicAuth(
                        "test-eureka-user", "test-eureka-password-123456789012");
        ResponseEntity<String> authenticatedRegistration = authenticatedClient.exchange(
                "/eureka/apps/TEST-PULSEOPS",
                HttpMethod.POST,
                new HttpEntity<>(registration, registrationHeaders),
                String.class);
        assertThat(authenticatedRegistration.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        ResponseEntity<String> authenticatedDiscovery =
                authenticatedClient.getForEntity("/eureka/apps/TEST-PULSEOPS", String.class);
        assertThat(authenticatedDiscovery.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(authenticatedDiscovery.getBody()).contains("test-pulseops-instance");

        assertThat(restTemplate.getForEntity("/actuator/prometheus", String.class)
                .getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(authenticatedClient.getForEntity("/actuator/prometheus", String.class)
                .getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(restTemplate.getForEntity("/actuator/health", String.class)
                .getStatusCode()).isEqualTo(HttpStatus.OK);
    }

}
