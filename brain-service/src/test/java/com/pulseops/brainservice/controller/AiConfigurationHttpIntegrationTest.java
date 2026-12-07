package com.pulseops.brainservice.controller;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "pulseops.security.api-key=ai-configuration-test-key",
                "pulseops.security.operator-api-key=ai-operator-test-key",
                "pulseops.ai.enabled=true",
                "pulseops.ai.provider=openai-compatible",
                "pulseops.ai.api-key=provider-test-secret",
                "pulseops.ai.model=fixture-model",
                "pulseops.ai.temperature=0.15",
                "pulseops.polling.enabled=false",
                "pulseops.ui.open-browser=false"
        })
class AiConfigurationHttpIntegrationTest {

    private static final MockWebServer PROVIDER = startProvider();

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @LocalServerPort
    private int port;

    @DynamicPropertySource
    static void providerEndpoint(DynamicPropertyRegistry registry) {
        registry.add("pulseops.ai.base-url", () -> PROVIDER.url("/v1").toString());
    }

    @BeforeEach
    void enqueueProviderResponse() {
        PROVIDER.enqueue(new MockResponse()
                .setBody("""
                        {"choices":[{"message":{"content":"OK"}}]}
                        """)
                .addHeader("Content-Type", "application/json"));
    }

    @AfterAll
    static void stopProvider() throws IOException {
        PROVIDER.shutdown();
    }

    @Test
    void requiresAuthAndReturnsConfigurationThenVerifiesModelOverHttp() throws Exception {
        String configurationPath = baseUrl() + "/api/v1/ai/configuration";
        assertThat(restTemplate.getForEntity(configurationPath, String.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);

        HttpHeaders headers = new HttpHeaders();
        headers.set("X-PulseOps-Operator-Key", "ai-operator-test-key");
        ResponseEntity<JsonNode> configuration = restTemplate.exchange(
                configurationPath, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
        assertThat(configuration.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(configuration.getBody().path("provider").asText()).isEqualTo("openai-compatible");
        assertThat(configuration.getBody().path("model").asText()).isEqualTo("fixture-model");
        assertThat(configuration.getBody().path("apiKeyConfigured").asBoolean()).isTrue();
        assertThat(configuration.getBody().toString()).doesNotContain("provider-test-secret");
        assertThat(configuration.getBody().toString()).doesNotContain("127.0.0.1");

        ResponseEntity<JsonNode> verification = restTemplate.exchange(
                baseUrl() + "/api/v1/ai/configuration/verify",
                HttpMethod.POST, new HttpEntity<>(headers), JsonNode.class);
        assertThat(verification.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(verification.getBody().path("success").asBoolean()).isTrue();
        assertThat(verification.getBody().path("model").asText()).isEqualTo("fixture-model");
        assertThat(verification.getBody().toString()).doesNotContain("provider-test-secret");

        RecordedRequest providerRequest = PROVIDER.takeRequest();
        assertThat(providerRequest.getPath()).isEqualTo("/v1/chat/completions");
        assertThat(providerRequest.getHeader("Authorization")).isEqualTo("Bearer provider-test-secret");
        JsonNode request = objectMapper.readTree(providerRequest.getBody().readUtf8());
        assertThat(request.path("model").asText()).isEqualTo("fixture-model");
        assertThat(request.path("temperature").asDouble()).isEqualTo(0.15);
        assertThat(request.path("messages").path(0).path("content").asText())
                .isEqualTo("Reply with the single word OK.");
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + port;
    }

    private static MockWebServer startProvider() {
        MockWebServer server = new MockWebServer();
        try {
            server.start();
            return server;
        } catch (IOException ex) {
            throw new ExceptionInInitializerError(ex);
        }
    }
}
