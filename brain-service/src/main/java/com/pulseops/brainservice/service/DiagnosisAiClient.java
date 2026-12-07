package com.pulseops.brainservice.service;

import com.pulseops.brainservice.dto.DiagnosisResponse;
import com.pulseops.brainservice.dto.IncidentRequest;
import com.pulseops.brainservice.exception.AiProviderException;

public interface DiagnosisAiClient {
    DiagnosisResponse diagnose(IncidentRequest request);

    default void verifyConnection() {
        throw new AiProviderException(AiProviderException.Kind.DISABLED,
                "AI diagnosis is disabled");
    }
}
