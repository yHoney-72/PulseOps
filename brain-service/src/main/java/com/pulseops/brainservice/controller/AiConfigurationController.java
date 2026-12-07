package com.pulseops.brainservice.controller;

import com.pulseops.brainservice.config.AiProperties;
import com.pulseops.brainservice.dto.AiConfigurationUpdate;
import com.pulseops.brainservice.dto.AiConfigurationView;
import com.pulseops.brainservice.dto.AiVerificationResponse;
import com.pulseops.brainservice.exception.AiProviderException;
import com.pulseops.brainservice.service.DiagnosisAiClient;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/ai/configuration")
public class AiConfigurationController {

    private final AiProperties properties;
    private final DiagnosisAiClient diagnosisAiClient;
    private final com.pulseops.brainservice.service.AiRuntimeSettingsService settingsService;

    @Value("${pulseops.security.operator-api-key:}")
    private String apiKey = "";

    public AiConfigurationController(
            AiProperties properties,
            DiagnosisAiClient diagnosisAiClient,
            com.pulseops.brainservice.service.AiRuntimeSettingsService settingsService) {
        this.properties = properties;
        this.diagnosisAiClient = diagnosisAiClient;
        this.settingsService = settingsService;
    }

    @GetMapping
    public ResponseEntity<AiConfigurationView> configuration(
            @RequestHeader(name = "X-PulseOps-Operator-Key", required = false) String requestApiKey,
            Authentication authentication) {
        if (!isAuthorized(requestApiKey, authentication, "ROLE_VIEWER",
                "ROLE_OPERATOR", "ROLE_ADMIN")) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        return ResponseEntity.ok(new AiConfigurationView(
                properties.isEnabled(),
                properties.getProvider(),
                properties.getModel(),
                properties.getApiKey() != null && !properties.getApiKey().isBlank(),
                properties.getBaseUrl() != null && !properties.getBaseUrl().isBlank(),
                properties.getTemperature(),
                properties.getConnectTimeout().toMillis(),
                properties.getResponseTimeout().toMillis()));
    }

    @PostMapping("/verify")
    public ResponseEntity<AiVerificationResponse> verify(
            @RequestHeader(name = "X-PulseOps-Operator-Key", required = false) String requestApiKey,
            Authentication authentication) {
        if (!isAuthorized(requestApiKey, authentication, "ROLE_OPERATOR", "ROLE_ADMIN")) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        try {
            diagnosisAiClient.verifyConnection();
            return ResponseEntity.ok(new AiVerificationResponse(
                    true, properties.getProvider(), properties.getModel(), Instant.now(), null,
                    "Provider verification succeeded."));
        } catch (AiProviderException exception) {
            HttpStatus status = exception.getKind() == AiProviderException.Kind.DISABLED
                    ? HttpStatus.CONFLICT : HttpStatus.BAD_GATEWAY;
            return ResponseEntity.status(status).body(new AiVerificationResponse(
                    false, properties.getProvider(), properties.getModel(), Instant.now(),
                    exception.getKind().name(), safeMessage(exception.getKind())));
        }
    }

    @PutMapping
    public ResponseEntity<?> update(
            @RequestHeader(name = "X-PulseOps-Operator-Key", required = false) String requestApiKey,
            Authentication authentication,
            @jakarta.validation.Valid @RequestBody AiConfigurationUpdate update) {
        if (!isAuthorized(requestApiKey, authentication, "ROLE_ADMIN")) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        try {
            settingsService.update(update);
            return ResponseEntity.ok(view());
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(java.util.Map.of(
                    "error", "INVALID_AI_CONFIGURATION",
                    "message", exception.getMessage()));
        }
    }

    private AiConfigurationView view() {
        return new AiConfigurationView(
                properties.isEnabled(),
                properties.getProvider(),
                properties.getModel(),
                properties.getApiKey() != null && !properties.getApiKey().isBlank(),
                properties.getBaseUrl() != null && !properties.getBaseUrl().isBlank(),
                properties.getTemperature(),
                properties.getConnectTimeout().toMillis(),
                properties.getResponseTimeout().toMillis());
    }

    private String safeMessage(AiProviderException.Kind kind) {
        return switch (kind) {
            case AUTHENTICATION -> "The provider rejected the configured credentials.";
            case RATE_LIMIT -> "The provider rate limit was reached.";
            case CONNECTION -> "The provider could not be reached.";
            case TIMEOUT -> "The provider request timed out.";
            case INVALID_RESPONSE -> "The provider returned an unsupported response.";
            case UNSUPPORTED -> "The configured provider is not supported.";
            case DISABLED -> "AI is disabled in Brain Service configuration.";
        };
    }

    private boolean isAuthorized(
            String requestApiKey, Authentication authentication, String... requiredRoles) {
        if (apiKey != null && !apiKey.isBlank()
                && MessageDigest.isEqual(
                        apiKey.getBytes(StandardCharsets.UTF_8),
                        (requestApiKey == null ? "" : requestApiKey)
                                .getBytes(StandardCharsets.UTF_8))) {
            return true;
        }
        return authentication != null && authentication.isAuthenticated()
                && authentication.getAuthorities().stream()
                        .anyMatch(authority -> java.util.Arrays.asList(requiredRoles)
                                .contains(authority.getAuthority()));
    }
}
