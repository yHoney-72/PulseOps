package com.pulseops.brainservice.controller;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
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

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "pulseops.demo.enabled=true",
                "pulseops.security.api-key=demo-test-consumer-key",
                "pulseops.security.operator-api-key=demo-test-operator-key",
                "pulseops.polling.enabled=false",
                "pulseops.ui.open-browser=false",
                "pulseops.ai.enabled=false"
        })
class PortfolioDemoSessionIntegrationTest {

    @Autowired
    private TestRestTemplate restTemplate;

    @LocalServerPort
    private int port;

    @Test
    void demoSessionGrantsOperatorAccessWithoutAdminPrivileges() {
        String baseUrl = "http://127.0.0.1:" + port;
        ResponseEntity<JsonNode> initial = restTemplate.getForEntity(
                baseUrl + "/api/v1/auth/session", JsonNode.class);
        assertThat(initial.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(initial.getBody().path("demoEnabled").asBoolean()).isTrue();
        String csrfToken = initial.getBody().path("csrfToken").asText();
        assertThat(csrfToken).isNotBlank();

        HttpHeaders demoHeaders = new HttpHeaders();
        demoHeaders.set("X-XSRF-TOKEN", csrfToken);
        List<String> initialCookies = initial.getHeaders().get(HttpHeaders.SET_COOKIE);
        if (initialCookies != null && !initialCookies.isEmpty()) {
            demoHeaders.add(HttpHeaders.COOKIE, cookieHeader(initialCookies));
        }

        ResponseEntity<JsonNode> demoLogin = restTemplate.exchange(
                baseUrl + "/api/v1/auth/session/demo",
                HttpMethod.POST,
                new HttpEntity<>(demoHeaders),
                JsonNode.class);
        assertThat(demoLogin.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(demoLogin.getBody().path("authenticated").asBoolean()).isTrue();
        assertThat(demoLogin.getBody().path("user").asText()).isEqualTo("portfolio-demo");
        assertThat(demoLogin.getBody().path("roles").findValuesAsText("").isEmpty()).isTrue();
        assertThat(demoLogin.getBody().path("roles").get(0).asText()).isEqualTo("OPERATOR");

        List<String> sessionCookies = demoLogin.getHeaders().get(HttpHeaders.SET_COOKIE);
        assertThat(sessionCookies).isNotEmpty();

        HttpHeaders sessionHeaders = new HttpHeaders();
        sessionHeaders.add(HttpHeaders.COOKIE, cookieHeader(sessionCookies));
        sessionHeaders.set("X-XSRF-TOKEN", demoLogin.getBody().path("csrfToken").asText());

        ResponseEntity<JsonNode> services = restTemplate.exchange(
                baseUrl + "/api/v1/control-plane/services",
                HttpMethod.GET,
                new HttpEntity<>(sessionHeaders),
                JsonNode.class);
        assertThat(services.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<String> adminOnlyDelete = restTemplate.exchange(
                baseUrl + "/api/v1/incidents/resolved",
                HttpMethod.DELETE,
                new HttpEntity<>(sessionHeaders),
                String.class);
        assertThat(adminOnlyDelete.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    private String cookieHeader(List<String> setCookieHeaders) {
        return setCookieHeaders.stream()
                .map(header -> header.split(";", 2)[0])
                .collect(java.util.stream.Collectors.joining("; "));
    }
}
