package com.pulseops.brainservice.engine;

import com.pulseops.brainservice.dto.DiagnosisResponse;
import com.pulseops.brainservice.dto.EvidenceBundle;
import com.pulseops.brainservice.dto.IncidentRequest;
import com.pulseops.brainservice.service.DiagnosisService;
import com.pulseops.brainservice.service.IncidentPersistenceService;
import com.pulseops.brainservice.service.McpOperationsService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import java.util.Map;

@Service
public class AutonomousDiagnosisEngine {

    private static final Logger log = LoggerFactory.getLogger(AutonomousDiagnosisEngine.class);

    private final DiagnosisService diagnosisService;
    private final McpOperationsService mcpOperationsService;
    private final ObjectMapper objectMapper;

    @Autowired(required = false)
    private IncidentPersistenceService persistenceService;

    public AutonomousDiagnosisEngine(DiagnosisService diagnosisService,
                                     McpOperationsService mcpOperationsService,
                                     ObjectMapper objectMapper) {
        this.diagnosisService = diagnosisService;
        this.mcpOperationsService = mcpOperationsService;
        this.objectMapper = objectMapper;
    }

    public DiagnosisResponse analyzeIncident(EvidenceBundle bundle) {
        if (persistenceService != null
                && !persistenceService.beginDiagnosis(bundle.incidentId())) {
            return null;
        }
        log.info("🧠 [AutonomousDiagnosis] Sending evidence for Incident {} ({}) to configured AI provider...",
                bundle.incidentId(), bundle.serviceName());

        IncidentRequest request = new IncidentRequest();
        request.setServiceName(bundle.serviceName());
        request.setErrorMessage("Service is DOWN or unresponsive. Health: " + bundle.healthStatus()
                + " | Metrics: " + bundle.metrics());
        request.setLogs(bundle.recentLogs());
        request.setExceptionFrame(bundle.latestException());
        if (bundle.latestException() != null
                && bundle.latestException().get("className") != null
                && bundle.latestException().get("lineNumber") != null) {
            String className = String.valueOf(bundle.latestException().get("className"));
            int lineNumber;
            try {
                lineNumber = Integer.parseInt(String.valueOf(bundle.latestException().get("lineNumber")));
            } catch (NumberFormatException exception) {
                lineNumber = 1;
            }
            try {
                String sourceResult = mcpOperationsService.readSource(
                        bundle.serviceName(), className, lineNumber);
                Map<?, ?> source = objectMapper.readValue(sourceResult, Map.class);
                if (Boolean.TRUE.equals(source.get("success"))) {
                    request.setSourceFilePath(String.valueOf(source.get("filePath")));
                    request.setSourceSnippet(String.valueOf(source.get("snippet")));
                }
            } catch (Exception ignored) {
                log.debug("Source evidence unavailable for incident {}", bundle.incidentId());
            }
        }

        try {
            DiagnosisResponse response = diagnosisService.diagnose(request);

            log.info("AI diagnosis completed for incident {} using configured provider",
                    bundle.incidentId());

            if (persistenceService != null
                    && !persistenceService.recordDiagnosis(bundle.incidentId(), response)) {
                persistenceService.failDiagnosis(bundle.incidentId());
                return null;
            }

            return response;
        } catch (Exception e) {
            if (persistenceService != null) {
                persistenceService.failDiagnosis(bundle.incidentId());
            }
            log.error("❌ [AutonomousDiagnosis] AI diagnosis failed for incident {} ({})",
                    bundle.incidentId(), e.getClass().getSimpleName());
            return null;
        }
    }
}