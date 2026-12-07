package com.pulseops.brainservice.engine;

import com.pulseops.brainservice.service.IncidentPersistenceService;
import com.pulseops.brainservice.service.McpOperationsService;
import com.pulseops.brainservice.entity.RegisteredServiceEntity;
import com.pulseops.brainservice.repository.RegisteredServiceRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

@Service
public class RecoveryVerificationService {

    private static final Logger log = LoggerFactory.getLogger(RecoveryVerificationService.class);

    private final McpOperationsService mcpOperationsService;
    private final IncidentRegistry incidentRegistry;
    private final RegisteredServiceRepository registeredServiceRepository;
    private final HttpClient httpClient;

    @Autowired(required = false)
    private IncidentPersistenceService persistenceService;

    @Value("${pulseops.recovery.cooldown-ms:3000}")
    private long cooldownMs;

    @Value("${pulseops.recovery.max-attempts:6}")
    private int maxAttempts;

    @Value("${pulseops.security.api-key:}")
    private String apiKey = "";

    public RecoveryVerificationService(McpOperationsService mcpOperationsService,
                                       IncidentRegistry incidentRegistry,
                                       RegisteredServiceRepository registeredServiceRepository) {
        this.mcpOperationsService = mcpOperationsService;
        this.incidentRegistry = incidentRegistry;
        this.registeredServiceRepository = registeredServiceRepository;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build();
    }

    public boolean verifyAndClose(String serviceName, String incidentId, boolean isDryRun) {
        log.info("🩺 [RecoveryVerifier] Initiating health verification for '{}' (Incident: {})...", serviceName, incidentId);

        if (isDryRun) {
            log.warn("🧪 [RecoveryVerifier] [DRY-RUN] Simulating post-remediation verification. Target remains down in real infrastructure.");
            log.info("ℹ️ [RecoveryVerifier] Simulation complete. Active incident kept open for actual target recovery.");
            return true;
        }

        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                log.info("⏳ [RecoveryVerifier] Attempt {}/{}: Waiting {}ms cooldown for '{}' to stabilize...",
                        attempt, maxAttempts, cooldownMs, serviceName);
                TimeUnit.MILLISECONDS.sleep(cooldownMs);

                String healthStatus = mcpOperationsService.checkServiceHealth(serviceName);
                if (!isHealthy(healthStatus)) {
                    String registeredHealthStatus = checkRegisteredServiceHealth(serviceName);
                    if (isHealthy(registeredHealthStatus)) {
                        healthStatus = registeredHealthStatus;
                    }
                }

                if (isHealthy(healthStatus)) {
                    log.info("💚 [RecoveryVerifier] RECOVERY VERIFIED: '{}' is now fully UP and healthy!", serviceName);

                    if (persistenceService != null && incidentId != null) {
                        persistenceService.recordIncidentResolved(
                                incidentId, "Verified UP after autonomous restart");
                    }

                    incidentRegistry.resolveIncidentById(serviceName, incidentId);
                    log.info("🎉 [RecoveryVerifier] INCIDENT CLOSED SUCCESSFULLY: ID={}", incidentId);
                    return true;
                } else {
                    log.warn("⚠️ [RecoveryVerifier] Attempt {}/{}: Service '{}' still reported status: {}",
                            attempt, maxAttempts, serviceName, healthStatus);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                log.error("❌ [RecoveryVerifier] Verification interrupted for '{}'", serviceName);
                return false;
            } catch (Exception e) {
                log.warn("⚠️ [RecoveryVerifier] Attempt {}/{}: Probe failed - {}", attempt, maxAttempts, e.getMessage());
            }
        }

        log.error("🚨 [RecoveryVerifier] ESCALATION REQUIRED: Remediation could not recover '{}' after {} attempts. Incident '{}' remains UNRESOLVED.",
                serviceName, maxAttempts, incidentId);
        if (persistenceService != null && incidentId != null) {
            persistenceService.recordIncidentEscalated(incidentId);
        }

        return false;
    }

    private boolean isHealthy(String healthStatus) {
        return healthStatus != null
                && ("UP".equalsIgnoreCase(healthStatus.trim())
                || healthStatus.matches("(?s).*\"status\"\\s*:\\s*\"UP\".*"));
    }

    private String checkRegisteredServiceHealth(String serviceName) {
        RegisteredServiceEntity service = registeredServiceRepository.findById(serviceName).orElse(null);
        if (service == null || service.getHealthUrl() == null || service.getHealthUrl().isBlank()) {
            return "Registered health endpoint is not configured";
        }
        try {
            URI healthUri = URI.create(service.getHealthUrl());
            HttpRequest.Builder requestBuilder = HttpRequest.newBuilder(healthUri)
                    .timeout(Duration.ofSeconds(3))
                    .GET();
            if (apiKey != null && !apiKey.isBlank()) {
                requestBuilder.header("X-PulseOps-Key", apiKey);
            }
            HttpResponse<String> response = httpClient.send(
                    requestBuilder.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                return response.body();
            }
            return "DOWN: direct health endpoint returned HTTP " + response.statusCode();
        } catch (Exception exception) {
            log.debug("Direct registered health check failed for '{}': {}",
                    serviceName, exception.getMessage());
            return "DOWN: direct health check failed: " + exception.getMessage();
        }
    }
}