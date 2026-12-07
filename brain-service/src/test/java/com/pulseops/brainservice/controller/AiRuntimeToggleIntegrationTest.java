package com.pulseops.brainservice.controller;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.pulseops.brainservice.config.AiProperties;
import com.pulseops.brainservice.dto.AiConfigurationUpdate;
import com.pulseops.brainservice.repository.AiRuntimeSettingsRepository;
import com.pulseops.brainservice.service.AiRuntimeSettingsService;
import com.pulseops.brainservice.service.IncidentPersistenceService;
import java.io.IOException;
import java.util.List;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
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
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "pulseops.security.api-key=ai-runtime-consumer-key",
                "pulseops.security.operator-api-key=ai-runtime-operator-key",
                "pulseops.ai.enabled=false",
                "pulseops.ai.provider=google-gemini",
                "pulseops.ai.api-key=runtime-gemini-secret",
                "pulseops.ai.model=gemini-3.8-flash",
                "pulseops.polling.enabled=false",
                "pulseops.ui.open-browser=false"
        })
class AiRuntimeToggleIntegrationTest {

    private static final MockWebServer GEMINI_SERVER = startServer();

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private AiConfigurationController aiConfigurationController;

    @Autowired
    private AiRuntimeSettingsRepository settingsRepository;

    @Autowired
    private AiRuntimeSettingsService settingsService;

    @Autowired
    private AiProperties aiProperties;

    @Autowired
    private IncidentPersistenceService incidentPersistenceService;

    @LocalServerPort
    private int port;

    @AfterAll
    static void stopServer() throws IOException {
        GEMINI_SERVER.shutdown();
    }

    @Test
    void enablesGeminiAtRuntimeWhenAppStartedWithAiDisabledWithoutRestart() {
        HttpHeaders operatorHeaders = new HttpHeaders();
        operatorHeaders.set("X-PulseOps-Operator-Key", "ai-runtime-operator-key");

        String incidentId = "INC-RT-" + System.nanoTime();
        incidentPersistenceService.recordIncidentCreated(
                incidentId, "orders-api", "HIGH", "inst-1",
                "Health endpoint reported DOWN.", "DOWN observed.");

        ResponseEntity<JsonNode> initialVerify = restTemplate.exchange(
                baseUrl() + "/api/v1/ai/configuration/verify",
                HttpMethod.POST, new HttpEntity<>(operatorHeaders), JsonNode.class);
        assertThat(initialVerify.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(initialVerify.getBody().path("errorCode").asText()).isEqualTo("DISABLED");

        ResponseEntity<JsonNode> initialDiagnose = restTemplate.exchange(
                baseUrl() + "/api/v1/incident-lifecycle/incidents/" + incidentId + "/diagnose",
                HttpMethod.POST, new HttpEntity<>(operatorHeaders), JsonNode.class);
        assertThat(initialDiagnose.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(initialDiagnose.getBody().path("errorCode").asText()).isEqualTo("DISABLED");

        var adminAuth = new UsernamePasswordAuthenticationToken(
                "pulseops-admin", "N/A",
                List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
        ResponseEntity<?> updateResponse = aiConfigurationController.update(
                null,
                adminAuth,
                new AiConfigurationUpdate(
                        true,
                        "google-gemini",
                        GEMINI_SERVER.url("/").toString(),
                        "gemini-3.8-flash",
                        0.1,
                        3000L,
                        5000L));
        assertThat(updateResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(settingsRepository.findById("active"))
                .isPresent()
                .get()
                .satisfies(saved -> assertThat(saved.isEnabled()).isTrue());

        ResponseEntity<JsonNode> updatedConfig = restTemplate.exchange(
                baseUrl() + "/api/v1/ai/configuration",
                HttpMethod.GET, new HttpEntity<>(operatorHeaders), JsonNode.class);
        assertThat(updatedConfig.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(updatedConfig.getBody().path("enabled").asBoolean()).isTrue();
        assertThat(updatedConfig.getBody().path("provider").asText()).isEqualTo("google-gemini");

        GEMINI_SERVER.enqueue(new MockResponse().setBody("""
                {"candidates":[{"content":{"parts":[{"text":"OK"}]}}]}
                """));
        ResponseEntity<JsonNode> runtimeVerify = restTemplate.exchange(
                baseUrl() + "/api/v1/ai/configuration/verify",
                HttpMethod.POST, new HttpEntity<>(operatorHeaders), JsonNode.class);
        assertThat(runtimeVerify.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(runtimeVerify.getBody().path("success").asBoolean()).isTrue();

        GEMINI_SERVER.enqueue(new MockResponse().setBody("""
                {"candidates":[{"content":{"parts":[{"text":"{\\"rootCause\\":\\"Runtime Gemini connected\\",\\"evidence\\":\\"Mock Gemini response\\",\\"confidence\\":0.91,\\"recommendedNextSteps\\":[\\"Inspect service logs\\"]}"}]}}]}
                """));
        ResponseEntity<JsonNode> runtimeDiagnose = restTemplate.exchange(
                baseUrl() + "/api/v1/incident-lifecycle/incidents/" + incidentId + "/diagnose",
                HttpMethod.POST, new HttpEntity<>(operatorHeaders), JsonNode.class);
        assertThat(runtimeDiagnose.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(runtimeDiagnose.getBody().path("incident").path("diagnosis").path("rootCause")
                .asText()).isEqualTo("Runtime Gemini connected");

        // Simulate restart with missing API key: startup restore disables AI gracefully instead of throwing.
        aiProperties.setApiKey("");
        settingsService.restorePersistedSettings();
        assertThat(aiProperties.isEnabled()).isFalse();

        // Restore valid state and clean up persisted runtime toggle.
        aiProperties.setApiKey("runtime-gemini-secret");
        aiConfigurationController.update(
                null,
                adminAuth,
                new AiConfigurationUpdate(
                        false,
                        "google-gemini",
                        null,
                        "gemini-3.8-flash",
                        0.0,
                        10000L,
                        90000L));
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + port;
    }

    private static MockWebServer startServer() {
        MockWebServer server = new MockWebServer();
        try {
            server.start();
            return server;
        } catch (IOException ex) {
            throw new ExceptionInInitializerError(ex);
        }
    }
}
