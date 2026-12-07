package com.pulseops.brainservice.controller;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulseops.brainservice.dto.ObservabilitySnapshot;
import com.pulseops.brainservice.repository.RegisteredServiceInstanceRepository;
import com.pulseops.brainservice.repository.RegisteredServiceRepository;
import com.pulseops.brainservice.service.ObservabilitySnapshotStore;
import com.pulseops.brainservice.service.ObservabilityHistoryService;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/observability")
public class ObservabilityController {

    private static final Logger log = LoggerFactory.getLogger(ObservabilityController.class);
    private static final int MAX_PAYLOAD_BYTES = 64 * 1024;
    private static final int MAX_METRICS = 128;
    private static final java.util.Set<String> ALLOWED_READ_ROLES =
            java.util.Set.of("ROLE_VIEWER", "ROLE_OPERATOR", "ROLE_ADMIN");
    private static final Pattern SAFE_SERVICE_NAME = Pattern.compile("[^\\p{Cntrl}]{1,100}");
    private static final Pattern SAFE_INSTANCE_ID = Pattern.compile("[A-Za-z0-9._:-]{1,128}");
    private static final Pattern SAFE_METRIC_NAME =
            Pattern.compile("[A-Za-z][A-Za-z0-9_.-]{0,119}");

    private final ObjectMapper objectMapper;
    private final RegisteredServiceRepository serviceRepository;
    private final RegisteredServiceInstanceRepository instanceRepository;
    private final ObservabilitySnapshotStore snapshotStore;
    private final ObservabilityHistoryService historyService;

    @Value("${pulseops.security.api-key:}")
    private String apiKey = "";

    @Value("${pulseops.security.operator-api-key:}")
    private String operatorApiKey = "";

    @Value("${pulseops.security.actuator-token:}")
    private String actuatorToken = "";

    @Value("${pulseops.registry.instance-timeout-ms:30000}")
    private long instanceTimeoutMs = 30_000;

    public ObservabilityController(
            ObjectMapper objectMapper,
            RegisteredServiceRepository serviceRepository,
            RegisteredServiceInstanceRepository instanceRepository,
            ObservabilitySnapshotStore snapshotStore,
            ObservabilityHistoryService historyService) {
        this.objectMapper = objectMapper;
        this.serviceRepository = serviceRepository;
        this.instanceRepository = instanceRepository;
        this.snapshotStore = snapshotStore;
        this.historyService = historyService;
    }

    @PostMapping("/snapshots")
    public ResponseEntity<?> receiveSnapshot(
            HttpServletRequest request,
            @RequestHeader(name = "X-PulseOps-Key", required = false) String requestApiKey)
            throws IOException {
        if (!isAuthorized(requestApiKey)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        byte[] body = request.getInputStream().readNBytes(MAX_PAYLOAD_BYTES + 1);
        if (body.length > MAX_PAYLOAD_BYTES) {
            return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).build();
        }
        ObservabilitySnapshot snapshot;
        try {
            snapshot = objectMapper.readValue(body, ObservabilitySnapshot.class);
        } catch (JsonProcessingException exception) {
            return ResponseEntity.badRequest().build();
        }
        String validationFailure = validationFailure(snapshot);
        if (validationFailure != null) {
            log.debug("Rejected observability snapshot: reason={}", validationFailure);
            return ResponseEntity.badRequest().build();
        }
        String registrationFailure = registrationFailure(snapshot);
        if (registrationFailure != null) {
            log.debug("Rejected observability snapshot: reason={}", registrationFailure);
            return ResponseEntity.badRequest().build();
        }
        if (!snapshotStore.canAccept(snapshot)) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        }
        try {
            historyService.record(snapshot);
        } catch (RuntimeException exception) {
            log.warn("Failed to persist observability snapshot history for {}: {}",
                    snapshot.instanceId(), exception.getMessage());
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        }
        if (!snapshotStore.put(snapshot)) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        }
        return ResponseEntity.accepted().build();
    }

    @PostMapping("/alerts")
    public ResponseEntity<Void> receiveAlertWebhook(
            HttpServletRequest request,
            @RequestHeader(name = "Authorization", required = false) String authorizationHeader,
            @RequestHeader(name = "X-PulseOps-Key", required = false) String requestApiKey)
            throws IOException {
        if (!isAlertWebhookAuthorized(authorizationHeader, requestApiKey)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        byte[] body = request.getInputStream().readNBytes(MAX_PAYLOAD_BYTES + 1);
        if (body.length > MAX_PAYLOAD_BYTES) {
            return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).build();
        }
        JsonNode payload;
        try {
            payload = objectMapper.readTree(body);
        } catch (JsonProcessingException exception) {
            return ResponseEntity.badRequest().build();
        }
        if (payload == null || !payload.isObject()) {
            return ResponseEntity.badRequest().build();
        }
        String status = payload.path("status").asText("unknown");
        JsonNode alerts = payload.path("alerts");
        int count = alerts.isArray() ? alerts.size() : 0;
        log.info("Received Alertmanager notification: status={}, alertCount={}", status, count);
        return ResponseEntity.accepted().build();
    }

    @GetMapping("/snapshots/{instanceId}")
    public ResponseEntity<ObservabilitySnapshot> latestSnapshot(
            @PathVariable String instanceId,
            @RequestHeader(name = "X-PulseOps-Operator-Key", required = false) String requestApiKey,
            Authentication authentication) {
        if (!isOperatorAuthorized(requestApiKey, authentication)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        return snapshotStore.get(instanceId)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @GetMapping("/history")
    public ResponseEntity<List<com.pulseops.brainservice.dto.ObservabilityHistoryView>> history(
            @RequestHeader(name = "X-PulseOps-Operator-Key", required = false) String requestApiKey,
            Authentication authentication,
            @RequestParam(required = false) String serviceName,
            @RequestParam(required = false) String instanceId,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "100") int limit) {
        if (!isOperatorAuthorized(requestApiKey, authentication)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        if (page < 0 || limit < 1 || limit > 1000) {
            return ResponseEntity.badRequest().build();
        }
        if (from != null && to != null && from.isAfter(to)) {
            return ResponseEntity.badRequest().build();
        }
        Instant now = Instant.now();
        Instant cutoff = now.minus(Duration.ofDays(7));
        Instant fromTime = from == null || from.isBefore(cutoff) ? cutoff : from;
        Instant toTime = to == null || to.isAfter(now) ? now : to;
        if (fromTime.isAfter(toTime)) {
            return ResponseEntity.ok(List.of());
        }
        return ResponseEntity.ok(historyService.search(
                blankToNull(serviceName), blankToNull(instanceId), fromTime, toTime, page, limit));
    }

    private String validationFailure(ObservabilitySnapshot snapshot) {
        if (snapshot == null) {
            return "missing-snapshot";
        }
        if (snapshot.schemaVersion() != 1) {
            return "unsupported-schema";
        }
        if (snapshot.serviceName() == null
                || !SAFE_SERVICE_NAME.matcher(snapshot.serviceName()).matches()) {
            return "invalid-service-name";
        }
        if (snapshot.instanceId() == null
                || !SAFE_INSTANCE_ID.matcher(snapshot.instanceId()).matches()) {
            return "invalid-instance-id";
        }
        if (snapshot.collectedAt() == null
                || snapshot.collectedAt().isBefore(Instant.now().minus(Duration.ofHours(24)))
                || snapshot.collectedAt().isAfter(Instant.now().plus(Duration.ofMinutes(5)))) {
            return "invalid-collected-at";
        }
        if (snapshot.metrics() == null || snapshot.metrics().isEmpty()
                || snapshot.metrics().size() > MAX_METRICS) {
            return "invalid-metrics-count";
        }
        for (Map.Entry<String, Double> metric : snapshot.metrics().entrySet()) {
            Double value = metric.getValue();
            if (metric.getKey() == null
                    || !SAFE_METRIC_NAME.matcher(metric.getKey()).matches()) {
                return "invalid-metric-name";
            }
            if (value == null
                    || !Double.isFinite(value)
                    || (value < 0 && Double.compare(value, -1.0) != 0)
                    || value > 1.0e15) {
                return "invalid-metric-value";
            }
        }
        return null;
    }

    private String registrationFailure(ObservabilitySnapshot snapshot) {
        var instance = instanceRepository.findById(snapshot.instanceId()).orElse(null);
        if (instance == null) {
            return "instance-not-registered";
        }
        if (!snapshot.serviceName().equals(instance.getServiceName())) {
            return "service-mismatch";
        }
        if (!"UP".equalsIgnoreCase(instance.getStatus())) {
            return "instance-not-up";
        }
        if (instance.getLastHeartbeatAt() == null
                || !instance.getLastHeartbeatAt()
                        .isAfter(Instant.now().minusMillis(instanceTimeoutMs))) {
            return "heartbeat-stale";
        }
        if (!serviceRepository.existsById(snapshot.serviceName())) {
            return "service-not-registered";
        }
        return null;
    }

    private boolean isAuthorized(String requestApiKey) {
        return apiKey != null && !apiKey.isBlank()
                && MessageDigest.isEqual(
                        apiKey.getBytes(StandardCharsets.UTF_8),
                        (requestApiKey == null ? "" : requestApiKey)
                                .getBytes(StandardCharsets.UTF_8));
    }

    private boolean isAlertWebhookAuthorized(String authorizationHeader, String requestApiKey) {
        if (isAuthorized(requestApiKey)) {
            return true;
        }
        if (authorizationHeader == null) {
            return false;
        }
        String trimmed = authorizationHeader.trim();
        if (trimmed.length() < 7
                || !trimmed.substring(0, 7).toLowerCase(Locale.ROOT).equals("bearer ")) {
            return false;
        }
        String bearerToken = trimmed.substring(7).trim();
        if (actuatorToken != null && !actuatorToken.isBlank()
                && MessageDigest.isEqual(
                        actuatorToken.getBytes(StandardCharsets.UTF_8),
                        bearerToken.getBytes(StandardCharsets.UTF_8))) {
            return true;
        }
        return apiKey != null && !apiKey.isBlank()
                && MessageDigest.isEqual(
                        apiKey.getBytes(StandardCharsets.UTF_8),
                        bearerToken.getBytes(StandardCharsets.UTF_8));
    }

    private boolean isOperatorAuthorized(String requestApiKey, Authentication authentication) {
        if (operatorApiKey != null && !operatorApiKey.isBlank()
                && MessageDigest.isEqual(
                        operatorApiKey.getBytes(StandardCharsets.UTF_8),
                        (requestApiKey == null ? "" : requestApiKey)
                                .getBytes(StandardCharsets.UTF_8))) {
            return true;
        }
        return authentication != null && authentication.isAuthenticated()
                && authentication.getAuthorities().stream()
                        .anyMatch(authority -> ALLOWED_READ_ROLES.contains(authority.getAuthority()));
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
