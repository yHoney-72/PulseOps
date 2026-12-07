package com.pulseops.brainservice.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.genai.Client;
import com.pulseops.brainservice.dto.IncidentRequest;
import com.pulseops.brainservice.service.DiagnosisResponseParser;
import com.pulseops.brainservice.service.GoogleGeminiDiagnosisClient;
import com.pulseops.brainservice.service.PromptBuilder;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GoogleGenAiTimeoutTest {

    private static final String DIAGNOSIS_JSON = """
            {"rootCause":"Database unavailable","evidence":"Connection refused",
             "confidence":0.9,"recommendedNextSteps":["Check database health"]}
            """;

    @Test
    void delayedResponseFallsBackAfterConfiguredReadTimeout() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse()
                    .setHeadersDelay(10, TimeUnit.SECONDS)
                    .setBody(geminiResponse(DIAGNOSIS_JSON)));
            server.enqueue(new MockResponse().setBody(geminiResponse(DIAGNOSIS_JSON)));
            server.start();

            AiProperties properties = properties(server, Duration.ofSeconds(5));
            GoogleGeminiDiagnosisClient client = client(properties);

            long start = System.nanoTime();
            var response = assertTimeout(Duration.ofSeconds(8), () -> client.diagnose(request()));
            long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

            assertEquals("Database unavailable", response.getRootCause());
            assertTrue(elapsedMillis >= 4_000 && elapsedMillis < 8_000,
                    "read timeout should advance to the next model near 5 seconds: "
                            + elapsedMillis + " ms");
            assertTrue(server.takeRequest().getPath().contains("gemini-3.8-flash"));
            assertTrue(server.takeRequest().getPath().contains("gemini-3.5-flash-lite"));
        }
    }

    @Test
    void responseWithinConfiguredTimeoutSucceeds() throws IOException {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse().setBody(geminiResponse(DIAGNOSIS_JSON)));
            server.start();

            AiProperties properties = properties(server, Duration.ofSeconds(5));
            GoogleGeminiDiagnosisClient client = client(properties);

            var response = assertTimeout(Duration.ofSeconds(5),
                    () -> client.diagnose(request()));

            assertEquals("Database unavailable", response.getRootCause());
            assertEquals(0.9, response.getConfidence(), 0.001);
        }
    }

    @Test
    void verificationUsesConfiguredGeminiModelWithoutFallback() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse().setBody(geminiResponse("OK")));
            server.start();

            GoogleGeminiDiagnosisClient client = client(properties(server, Duration.ofSeconds(5)));
            client.verifyConnection();

            var request = server.takeRequest();
            assertTrue(request.getPath().contains("/models/gemini-3.8-flash:generateContent"));
            assertEquals(1, server.getRequestCount());
        }
    }

    @Test
    void verificationTimeoutFailsWithoutTryingFallbackModels() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse()
                    .setHeadersDelay(2, TimeUnit.SECONDS)
                    .setBody(geminiResponse("OK")));
            server.start();
            AiProperties properties = properties(server, Duration.ofMillis(100));
            GoogleGeminiDiagnosisClient client = client(properties);

            var exception = org.junit.jupiter.api.Assertions.assertThrows(
                    com.pulseops.brainservice.exception.AiProviderException.class,
                    client::verifyConnection);

            assertEquals(com.pulseops.brainservice.exception.AiProviderException.Kind.TIMEOUT,
                    exception.getKind());
            assertEquals(1, server.getRequestCount());
        }
    }

    @Test
    void retriesPrimaryAndFallsBackAcrossBusyModels() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(busyResponse(503, "UNAVAILABLE"));
            server.enqueue(busyResponse(503, "UNAVAILABLE"));
            server.enqueue(busyResponse(404, "NOT_FOUND"));
            server.enqueue(new MockResponse().setBody(geminiResponse(DIAGNOSIS_JSON)));
            server.start();

            GoogleGeminiDiagnosisClient client = client(properties(server, Duration.ofSeconds(5)));
            var response = assertTimeout(Duration.ofSeconds(10), () -> client.diagnose(request()));

            assertEquals("Database unavailable", response.getRootCause());
            String primaryPath = server.takeRequest().getPath();
            String retryPath = server.takeRequest().getPath();
            String litePath = server.takeRequest().getPath();
            String flashPath = server.takeRequest().getPath();
            assertTrue(primaryPath.contains("gemini-3.8-flash"));
            assertEquals(primaryPath, retryPath);
            assertTrue(litePath.contains("gemini-3.5-flash-lite"));
            assertTrue(flashPath.contains("gemini-3.5-flash"));
        }
    }

    private GoogleGeminiDiagnosisClient client(AiProperties properties) {
        Client googleClient = new GoogleGenAiConfig().googleGenAiClient(properties, "test-api-key");
        return new GoogleGeminiDiagnosisClient(googleClient, properties,
                new PromptBuilder(), new DiagnosisResponseParser(new ObjectMapper()));
    }

    private AiProperties properties(MockWebServer server, Duration responseTimeout) {
        AiProperties properties = new AiProperties();
        properties.setBaseUrl(server.url("/").toString());
        properties.setConnectTimeout(Duration.ofSeconds(2));
        properties.setResponseTimeout(responseTimeout);
        properties.setModel("gemini-3.8-flash");
        return properties;
    }

    private IncidentRequest request() {
        IncidentRequest request = new IncidentRequest();
        request.setServiceName("payments");
        request.setErrorMessage("database unavailable");
        return request;
    }

    private String geminiResponse(String text) {
        return """
                {"candidates":[{"content":{"parts":[{"text":%s}]}}]}
                """.formatted(toJsonString(text));
    }

    private MockResponse busyResponse(int statusCode, String status) {
        return new MockResponse()
                .setResponseCode(statusCode)
                .setBody("""
                        {"error":{"code":%d,"message":"temporary busy","status":"%s"}}
                        """.formatted(statusCode, status));
    }

    private String toJsonString(String value) {
        try {
            return new ObjectMapper().writeValueAsString(value);
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
