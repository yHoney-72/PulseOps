package com.pulseops.brainservice.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulseops.brainservice.config.AiProperties;
import com.pulseops.brainservice.dto.IncidentRequest;
import com.pulseops.brainservice.exception.AiProviderException;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.jupiter.api.Test;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class OpenAiCompatibleDiagnosisClientTest {
    @Test
    void usesCustomBaseUrlAndBearerAuthentication() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse().setBody("""
                    {"choices":[{"message":{"content":"{\\"rootCause\\":\\"pool exhausted\\",\\"evidence\\":\\"log evidence\\",\\"confidence\\":0.8,\\"recommendedNextSteps\\":[\\"inspect pool\\"]}"}}]}
                    """).addHeader("Content-Type", "application/json"));
            server.start();

            AiProperties properties = properties(server.url("/private/v1").toString());
            var client = client(properties);
            var response = client.diagnose(request());
            var recorded = server.takeRequest();

            assertEquals("pool exhausted", response.getRootCause());
            assertEquals("/private/v1/chat/completions", recorded.getPath());
            assertEquals("Bearer local-key", recorded.getHeader("Authorization"));
        }
    }

    @Test
    void mapsAuthenticationAndMalformedResponses() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse().setResponseCode(401));
            server.enqueue(new MockResponse().setBody("{\"choices\":[]}"));
            server.start();
            var client = client(properties(server.url("/v1").toString()));

            AiProviderException auth = assertThrows(AiProviderException.class,
                    () -> client.diagnose(request()));
            assertEquals(AiProviderException.Kind.AUTHENTICATION, auth.getKind());

            AiProviderException malformed = assertThrows(AiProviderException.class,
                    () -> client.diagnose(request()));
            assertEquals(AiProviderException.Kind.INVALID_RESPONSE, malformed.getKind());
        }
    }

    @Test
    void mapsResponseTimeout() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse().setHeadersDelay(1, TimeUnit.SECONDS).setBody("{}"));
            server.start();
            AiProperties properties = properties(server.url("/v1").toString());
            var factory = new SimpleClientHttpRequestFactory();
            factory.setConnectTimeout(Duration.ofSeconds(1));
            factory.setReadTimeout(Duration.ofMillis(100));
            var client = new OpenAiCompatibleDiagnosisClient(RestClient.builder()
                    .requestFactory(factory).build(), properties, new PromptBuilder(), new ObjectMapper(),
                    new DiagnosisResponseParser(new ObjectMapper()));

            var exception = assertThrows(AiProviderException.class,
                    () -> client.diagnose(request()));

            assertEquals(AiProviderException.Kind.TIMEOUT, exception.getKind());
        }
    }

    @Test
    void verifiesConfiguredModelWithMinimalRequestAndConfiguredTemperature() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse().setBody("""
                    {"choices":[{"message":{"content":"OK"}}]}
                    """).addHeader("Content-Type", "application/json"));
            server.start();
            AiProperties properties = properties(server.url("/v1").toString());
            properties.setTemperature(0.35);

            client(properties).verifyConnection();

            var request = server.takeRequest();
            var body = new ObjectMapper().readTree(request.getBody().readUtf8());
            assertEquals("/v1/chat/completions", request.getPath());
            assertEquals("local-model", body.path("model").asText());
            assertEquals(0.35, body.path("temperature").asDouble(), 0.001);
            assertEquals("Reply with the single word OK.",
                    body.path("messages").path(0).path("content").asText());
            assertEquals("Bearer local-key", request.getHeader("Authorization"));
        }
    }

    @Test
    void verificationReturnsSanitizedAuthenticationFailure() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse().setResponseCode(401)
                    .setBody("provider echoed secret local-key"));
            server.start();

            AiProviderException exception = assertThrows(AiProviderException.class,
                    () -> client(properties(server.url("/v1").toString())).verifyConnection());

            assertEquals(AiProviderException.Kind.AUTHENTICATION, exception.getKind());
            assertFalse(exception.getMessage().contains("local-key"));
            assertEquals(1, server.getRequestCount());
        }
    }

    @Test
    void mapsVerificationTimeoutWithoutExposingProviderDetails() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse().setHeadersDelay(1, TimeUnit.SECONDS).setBody("{}"));
            server.start();
            AiProperties properties = properties(server.url("/v1").toString());
            var factory = new SimpleClientHttpRequestFactory();
            factory.setConnectTimeout(Duration.ofSeconds(1));
            factory.setReadTimeout(Duration.ofMillis(100));
            var client = new OpenAiCompatibleDiagnosisClient(RestClient.builder()
                    .requestFactory(factory).build(), properties, new PromptBuilder(),
                    new ObjectMapper(), new DiagnosisResponseParser(new ObjectMapper()));

            AiProviderException exception = assertThrows(AiProviderException.class,
                    client::verifyConnection);

            assertEquals(AiProviderException.Kind.TIMEOUT, exception.getKind());
            assertFalse(exception.getMessage().contains("local-key"));
        }
    }

    private OpenAiCompatibleDiagnosisClient client(AiProperties properties) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(Duration.ofSeconds(2));
        return new OpenAiCompatibleDiagnosisClient(RestClient.builder()
                .requestFactory(factory).build(), properties, new PromptBuilder(), new ObjectMapper(),
                new DiagnosisResponseParser(new ObjectMapper()));
    }

    private AiProperties properties(String baseUrl) {
        AiProperties properties = new AiProperties();
        properties.setProvider("openai-compatible");
        properties.setBaseUrl(baseUrl);
        properties.setApiKey("local-key");
        properties.setModel("local-model");
        return properties;
    }

    private IncidentRequest request() {
        IncidentRequest request = new IncidentRequest();
        request.setServiceName("orders");
        request.setErrorMessage("request failed");
        return request;
    }
}
