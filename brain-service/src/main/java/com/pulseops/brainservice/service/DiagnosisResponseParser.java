package com.pulseops.brainservice.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulseops.brainservice.dto.DiagnosisResponse;
import com.pulseops.brainservice.exception.AiProviderException;
import org.springframework.stereotype.Component;

@Component
public class DiagnosisResponseParser {
    private final ObjectMapper objectMapper;

    public DiagnosisResponseParser(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public DiagnosisResponse parse(String content) {
        try {
            String json = content == null ? "" : content.trim();
            if (json.startsWith("```")) {
                json = json.replaceFirst("^```(?:json)?\\s*", "").replaceFirst("\\s*```$", "");
            }
            DiagnosisResponse response = objectMapper.readValue(json, DiagnosisResponse.class);
            if (response.getRootCause() == null || response.getEvidence() == null
                    || response.getRecommendedNextSteps() == null
                    || response.getConfidence() < 0 || response.getConfidence() > 1) {
                throw new JsonProcessingException("missing or invalid diagnosis fields") {};
            }
            return response;
        } catch (JsonProcessingException | RuntimeException ex) {
            if (ex instanceof AiProviderException providerException) {
                throw providerException;
            }
            throw new AiProviderException(AiProviderException.Kind.INVALID_RESPONSE,
                    "The model returned an invalid diagnosis response", ex);
        }
    }
}
