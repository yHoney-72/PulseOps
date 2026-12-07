package com.pulseops.brainservice.service;

import com.pulseops.brainservice.dto.DiagnosisResponse;
import com.pulseops.brainservice.dto.IncidentRequest;
import org.springframework.stereotype.Service;

@Service
public class DiagnosisService {
    private final DiagnosisAiClient aiClient;

    public DiagnosisService(DiagnosisAiClient aiClient) {
        this.aiClient = aiClient;
    }

    public DiagnosisResponse diagnose(IncidentRequest request){
        return aiClient.diagnose(request);
    }
}
