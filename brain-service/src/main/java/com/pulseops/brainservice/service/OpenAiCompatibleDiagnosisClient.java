package com.pulseops.brainservice.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.pulseops.brainservice.config.AiProperties;
import com.pulseops.brainservice.dto.DiagnosisResponse;
import com.pulseops.brainservice.dto.IncidentRequest;
import com.pulseops.brainservice.exception.AiProviderException;
import org.springframework.http.HttpStatusCode;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

public class OpenAiCompatibleDiagnosisClient implements DiagnosisAiClient {
    private final RestClient restClient;
    private final AiProperties properties;
    private final PromptBuilder promptBuilder;
    private final ObjectMapper objectMapper;
    private final DiagnosisResponseParser parser;

    public OpenAiCompatibleDiagnosisClient(RestClient restClient, AiProperties properties,
                                          PromptBuilder promptBuilder, ObjectMapper objectMapper,
                                          DiagnosisResponseParser parser) {
        this.restClient = restClient;
        this.properties = properties;
        this.promptBuilder = promptBuilder;
        this.objectMapper = objectMapper;
        this.parser = parser;
    }

    @Override
    public DiagnosisResponse diagnose(IncidentRequest request) {
        try {
            return parser.parse(requestCompletion(promptBuilder.build(request)));
        } catch (AiProviderException ex) {
            throw ex;
        } catch (Exception ex) {
            throw providerFailure(ex);
        }
    }

    @Override
    public void verifyConnection() {
        try {
            String content = requestCompletion("Reply with the single word OK.");
            if (content.isBlank()) {
                throw new AiProviderException(AiProviderException.Kind.INVALID_RESPONSE,
                        "The provider returned no verification content");
            }
        } catch (AiProviderException ex) {
            throw ex;
        } catch (Exception ex) {
            throw providerFailure(ex);
        }
    }

    private String requestCompletion(String prompt) {
        try {
            String body = restClient.post()
                    .uri(chatCompletionsUri())
                    .header("Authorization", "Bearer " + properties.getApiKey())
                    .body(java.util.Map.of(
                            "model", properties.getModel(),
                            "messages", java.util.List.of(java.util.Map.of(
                                    "role", "user", "content", prompt)),
                            "temperature", properties.getTemperature()))
                    .retrieve()
                    .onStatus(HttpStatusCode::isError, (httpRequest, response) -> {
                        throw new AiProviderException(kindFor(response.getStatusCode().value()),
                                "OpenAI-compatible provider request failed");
                    })
                    .body(String.class);
            if (body == null || body.isBlank()) {
                throw new AiProviderException(AiProviderException.Kind.INVALID_RESPONSE,
                        "The provider returned an empty response");
            }
            JsonNode root = objectMapper.readTree(body);
            JsonNode content = root.path("choices").path(0).path("message").path("content");
            if (!content.isTextual()) {
                throw new AiProviderException(AiProviderException.Kind.INVALID_RESPONSE,
                        "The provider returned no text content");
            }
            return content.asText();
        } catch (AiProviderException ex) {
            throw ex;
        } catch (JsonProcessingException ex) {
            throw new AiProviderException(AiProviderException.Kind.INVALID_RESPONSE,
                    "The provider returned an invalid response");
        } catch (Exception ex) {
            throw providerFailure(ex);
        }
    }

    private AiProviderException providerFailure(Exception ex) {
        if (ex instanceof RestClientResponseException responseException) {
            return new AiProviderException(kindFor(responseException.getStatusCode().value()),
                    "OpenAI-compatible provider request failed");
        }
        AiProviderException.Kind kind = hasTimeout(ex)
                ? AiProviderException.Kind.TIMEOUT : AiProviderException.Kind.CONNECTION;
        return new AiProviderException(kind, "OpenAI-compatible provider request failed");
    }

    private String chatCompletionsUri() {
        String base = properties.getBaseUrl().replaceAll("/+$", "");
        return base.endsWith("/chat/completions") ? base : base + "/chat/completions";
    }

    private AiProviderException.Kind kindFor(int status) {
        if (status == 401 || status == 403) return AiProviderException.Kind.AUTHENTICATION;
        if (status == 429) return AiProviderException.Kind.RATE_LIMIT;
        if (status >= 500) return AiProviderException.Kind.CONNECTION;
        return AiProviderException.Kind.INVALID_RESPONSE;
    }

    private boolean hasTimeout(Throwable throwable) {
        for (Throwable current = throwable; current != null; current = current.getCause()) {
            if (current.getMessage() != null && current.getMessage().toLowerCase().contains("timed out")) {
                return true;
            }
        }
        return false;
    }
}
