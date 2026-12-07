package com.pulseops.brainservice.engine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulseops.brainservice.entity.MonitoringFailureStateEntity;
import com.pulseops.brainservice.repository.MonitoringFailureStateRepository;
import com.pulseops.brainservice.repository.RegisteredServiceInstanceRepository;
import com.pulseops.brainservice.service.IncidentPersistenceService;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

@Component
public class IncidentDetector {

    private static final Logger log = LoggerFactory.getLogger(IncidentDetector.class);
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final Set<String> HEALTHY_STATUSES = Set.of("UP", "OK", "HEALTHY");
    private static final Set<String> UNHEALTHY_STATUSES = Set.of(
            "DOWN", "OUT_OF_SERVICE", "ERROR", "UNHEALTHY", "CRITICAL", "FAIL", "FAILED");
    private static final Pattern BENIGN_ERROR_PHRASES = Pattern.compile(
            "\\bNO\\s+ERROR\\b|\\bERROR\\s*[:=]\\s*(?:0|FALSE|NONE|NULL|OK)\\b");
    private static final Pattern UNHEALTHY_TOKEN_PATTERN = Pattern.compile(
            "(?:\\b(?:DOWN|OUT_OF_SERVICE|ERROR|HIGH_MEMORY_PRESSURE|UNHEALTHY)\\b|\\bCONNECTION\\s+REFUSED\\b)");

    private final IncidentRegistry incidentRegistry;
    private IncidentPersistenceService persistenceService;
    private RegisteredServiceInstanceRepository instanceRepository;
    private MonitoringFailureStateRepository failureStateRepository;
    private final Map<String, Map<FailureKey, FailureState>> consecutiveMonitoringFailures =
            new HashMap<>();

    private record FailureKey(String instanceId, String signal) {}
    private record FailureState(int count, Instant lastObservedAt) {}

    @Value("${pulseops.incident.health-failure-threshold:2}")
    private int healthFailureThreshold = 2;

    @Value("${pulseops.incident.failure-expiry-ms:60000}")
    private long failureExpiryMs = 60_000L;

    private Set<String> criticalServices = Set.of();

    private Clock clock = Clock.systemUTC();

    public IncidentDetector(IncidentRegistry incidentRegistry) {
        this.incidentRegistry = incidentRegistry;
    }

    public IncidentDetector(IncidentRegistry incidentRegistry,
                            IncidentPersistenceService persistenceService) {
        this.incidentRegistry = incidentRegistry;
        this.persistenceService = persistenceService;
    }

    @Autowired
    public IncidentDetector(
            IncidentRegistry incidentRegistry,
            IncidentPersistenceService persistenceService,
            @Autowired(required = false) RegisteredServiceInstanceRepository instanceRepository,
            @Autowired(required = false) MonitoringFailureStateRepository failureStateRepository) {
        this.incidentRegistry = incidentRegistry;
        this.persistenceService = persistenceService;
        this.instanceRepository = instanceRepository;
        this.failureStateRepository = failureStateRepository;
    }

    @PostConstruct
    public synchronized void rehydrateFailureStates() {
        if (failureStateRepository == null) {
            return;
        }
        List<MonitoringFailureStateEntity> persisted = failureStateRepository.findAll();
        if (persisted == null || persisted.isEmpty()) {
            return;
        }
        List<String> staleKeys = new ArrayList<>();
        for (MonitoringFailureStateEntity entity : persisted) {
            if (entity.getServiceName() == null || entity.getSignal() == null) {
                continue;
            }
            FailureKey key = new FailureKey(entity.getInstanceId(), entity.getSignal());
            FailureState state = new FailureState(
                    entity.getFailureCount(),
                    entity.getLastObservedAt() != null ? entity.getLastObservedAt() : Instant.now(clock));
            if (isFailureStale(entity.getServiceName(), key, state)) {
                staleKeys.add(entity.getStateKey());
                continue;
            }
            consecutiveMonitoringFailures
                    .computeIfAbsent(entity.getServiceName(), ignored -> new HashMap<>())
                    .put(key, state);
        }
        if (!staleKeys.isEmpty()) {
            failureStateRepository.deleteAllByStateKeyIn(staleKeys);
        }
    }

    void setClockForTest(Clock clock) {
        this.clock = Objects.requireNonNull(clock);
    }

    void setFailureExpiryMs(long failureExpiryMs) {
        this.failureExpiryMs = failureExpiryMs;
    }

    @Value("${pulseops.incident.critical-services:}")
    public void setCriticalServices(String criticalServicesConfig) {
        if (criticalServicesConfig == null || criticalServicesConfig.isBlank()) {
            this.criticalServices = Set.of();
            return;
        }
        this.criticalServices = java.util.Arrays.stream(criticalServicesConfig.split(","))
                .map(String::trim)
                .filter(name -> !name.isBlank())
                .map(name -> name.toLowerCase(Locale.ROOT))
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    private IncidentRegistry.Severity resolveSeverity(String serviceName) {
        if (serviceName != null
                && criticalServices.contains(serviceName.trim().toLowerCase(Locale.ROOT))) {
            return IncidentRegistry.Severity.CRITICAL;
        }
        return IncidentRegistry.Severity.HIGH;
    }

    public static boolean isUnhealthyOutput(String healthOutput) {
        if (healthOutput == null || healthOutput.isBlank()) {
            return true;
        }
        String trimmed = healthOutput.trim();
        if (trimmed.startsWith("{")) {
            Boolean jsonResult = evaluateJsonHealth(trimmed);
            if (jsonResult != null) {
                return jsonResult;
            }
        }
        String normalized = trimmed.toUpperCase(Locale.ROOT);
        String sanitized = BENIGN_ERROR_PHRASES.matcher(normalized).replaceAll(" ");
        return UNHEALTHY_TOKEN_PATTERN.matcher(sanitized).find();
    }

    private static Boolean evaluateJsonHealth(String json) {
        try {
            JsonNode root = OBJECT_MAPPER.readTree(json);
            if (!root.isObject()) {
                return null;
            }
            for (String statusField : List.of("status", "health", "state")) {
                JsonNode statusNode = root.get(statusField);
                if (statusNode != null && statusNode.isTextual()) {
                    String status = statusNode.asText("").trim().toUpperCase(Locale.ROOT);
                    if (HEALTHY_STATUSES.contains(status)) {
                        return false;
                    }
                    if (UNHEALTHY_STATUSES.contains(status)) {
                        return true;
                    }
                }
            }
            JsonNode errorNode = root.get("error");
            if (errorNode != null && !errorNode.isNull()) {
                if (errorNode.isBoolean() && errorNode.asBoolean()) {
                    return true;
                }
                if (errorNode.isTextual()) {
                    String errorText = errorNode.asText("").trim().toUpperCase(Locale.ROOT);
                    if (!errorText.isBlank()
                            && !Set.of("0", "FALSE", "NONE", "NULL", "OK").contains(errorText)) {
                        return true;
                    }
                }
            }
            JsonNode components = root.get("components");
            if (components != null && components.isObject()) {
                Iterator<JsonNode> children = components.elements();
                while (children.hasNext()) {
                    JsonNode component = children.next();
                    JsonNode compStatus = component.get("status");
                    if (compStatus != null && compStatus.isTextual()) {
                        String status = compStatus.asText("").trim().toUpperCase(Locale.ROOT);
                        if (UNHEALTHY_STATUSES.contains(status)) {
                            return true;
                        }
                    }
                }
            }
            return false;
        } catch (Exception ignored) {
            return null;
        }
    }

    public synchronized boolean evaluateHealth(String serviceName, String healthOutput) {
        return evaluateHealth(serviceName, null, healthOutput, 1);
    }

    public synchronized boolean evaluateHealth(
            String serviceName, String instanceId, String healthOutput) {
        return evaluateHealth(serviceName, instanceId, healthOutput,
                Math.max(1, healthFailureThreshold));
    }

    private boolean evaluateHealth(
            String serviceName, String instanceId, String healthOutput, int failureThreshold) {
        boolean isUnhealthy = isUnhealthyOutput(healthOutput);

        if (!isUnhealthy) {
            clearFailure(serviceName, instanceId);
            if (hasOutstandingFailures(serviceName)) {
                return false;
            }
            boolean hasLocalHealthIncident = incidentRegistry.isIncidentActive(
                    serviceName, IncidentRegistry.TRIGGER_HEALTH);
            boolean hasPersistedHealthIncident = persistenceService != null
                    && persistenceService.hasActiveIncident(
                            serviceName, IncidentRegistry.TRIGGER_HEALTH);
            boolean preserveIncident = persistenceService != null
                    && persistenceService.shouldPreserveOnHealthRecovery(serviceName);
            if (!preserveIncident && hasLocalHealthIncident) {
                log.info("💚 [IncidentDetector] Service '{}' is now UP. Auto-clearing active health incident.", serviceName);
                incidentRegistry.resolveIncident(serviceName, IncidentRegistry.TRIGGER_HEALTH);
            }
            if (!preserveIncident
                    && (hasLocalHealthIncident || hasPersistedHealthIncident)
                    && persistenceService != null) {
                persistenceService.recordRecoveredService(serviceName);
            }
            return false;
        }

        String signal = evidenceSignal(healthOutput);
        Map<FailureKey, FailureState> instanceFailures = consecutiveMonitoringFailures
                .computeIfAbsent(serviceName, ignored -> new HashMap<>());
        FailureKey failureKey = new FailureKey(instanceId, signal);
        Instant now = Instant.now(clock);
        FailureState previous = instanceFailures.get(failureKey);
        int failures = (previous == null ? 0 : previous.count()) + 1;
        instanceFailures.put(failureKey, new FailureState(failures, now));
        persistFailureState(serviceName, failureKey, failures, now);

        if (failures < failureThreshold) {
            log.debug("Health failure {}/{} for service '{}' instance '{}'",
                    failures, failureThreshold, serviceName, instanceId);
            return false;
        }

        if (incidentRegistry.isIncidentActive(serviceName, IncidentRegistry.TRIGGER_HEALTH)
                || (persistenceService != null
                && persistenceService.hasActiveIncident(
                        serviceName, IncidentRegistry.TRIGGER_HEALTH))) {
            log.debug("ℹ️ [IncidentDetector] Service '{}' is UNHEALTHY but an active health incident already exists. Skipping duplicate.", serviceName);
            return false;
        }
        IncidentRegistry.Severity severity = resolveSeverity(serviceName);

        String detectionReason = detectionReason(healthOutput);
        String evidenceSummary = "Monitoring signal: " + signal
                + "; consecutive failed observations: " + failures
                + "; latest observation at " + now + ".";
        String description = instanceId == null
                ? "Health check failure detected via MCP: " + healthOutput
                : "Health check failure detected for registered instance";
        String incidentId = incidentRegistry.registerIncident(
                serviceName, severity, description, instanceId,
                detectionReason, evidenceSummary);
        if (persistenceService != null) {
            persistenceService.markIncidentTriggerType(incidentId, IncidentRegistry.TRIGGER_HEALTH);
        }
        return true;
    }

    private String detectionReason(String healthOutput) {
        String normalizedOutput = healthOutput == null
                ? "" : healthOutput.toUpperCase(Locale.ROOT);
        if (normalizedOutput.contains("REGISTERED INSTANCE HEARTBEAT EXPIRED")) {
            return "The registered instance heartbeat expired.";
        }
        if (normalizedOutput.contains("HIGH_MEMORY_PRESSURE")) {
            return "The instance exceeded the configured 80% heap-utilization threshold.";
        }
        if (normalizedOutput.contains("CONNECTION")
                || normalizedOutput.startsWith("DOWN:")) {
            return "The registered health endpoint could not be reached.";
        }
        if (healthOutput == null) {
            return "The registered health endpoint returned no usable health state.";
        }
        return "The registered health endpoint reported an unhealthy state.";
    }

    private String evidenceSignal(String healthOutput) {
        String normalizedOutput = healthOutput == null
                ? "" : healthOutput.toUpperCase(Locale.ROOT);
        if (normalizedOutput.contains("REGISTERED INSTANCE HEARTBEAT EXPIRED")) {
            return "registered instance heartbeat expiry";
        }
        if (normalizedOutput.contains("HIGH_MEMORY_PRESSURE")) {
            return "runtime heap utilization above 80%";
        }
        if (normalizedOutput.contains("CONNECTION")
                || normalizedOutput.startsWith("DOWN:")) {
            return "health endpoint unreachable";
        }
        return "health endpoint reported an unhealthy state";
    }

    public synchronized boolean evaluateException(String serviceName, String exceptionDescription) {
        return evaluateException(serviceName, null, exceptionDescription);
    }

    public synchronized boolean evaluateException(
            String serviceName, String instanceId, String exceptionDescription) {
        if (incidentRegistry.isIncidentActive(serviceName, IncidentRegistry.TRIGGER_EXCEPTION)
                || (persistenceService != null
                && persistenceService.hasActiveIncident(
                        serviceName, IncidentRegistry.TRIGGER_EXCEPTION))) {
            log.debug("Service '{}' already has an active exception incident; skipping duplicate exception incident",
                    serviceName);
            return false;
        }
        String exceptionType = exceptionDescription == null
                ? "Exception"
                : exceptionDescription.split("\\s+at\\s+", 2)[0]
                        .replaceAll("[^A-Za-z0-9_.$]", "");
        if (exceptionType.isBlank()) {
            exceptionType = "Exception";
        }
        String safeDescription = "Uncaught exception detected: " + exceptionType;
        String incidentId = incidentRegistry.registerIncident(
                serviceName,
                IncidentRegistry.Severity.HIGH,
                safeDescription,
                instanceId,
                "The registered service reported an uncaught exception.",
                "An uncaught exception was observed at " + Instant.now(clock)
                        + "; exception type: " + exceptionType + ".");
        if (persistenceService != null) {
            persistenceService.markIncidentTriggerType(incidentId, IncidentRegistry.TRIGGER_EXCEPTION);
        }
        return true;
    }

    private void clearFailure(String serviceName, String instanceId) {
        Map<FailureKey, FailureState> instanceFailures =
                consecutiveMonitoringFailures.get(serviceName);
        if (instanceFailures == null) {
            return;
        }
        List<FailureKey> removedKeys = new ArrayList<>();
        for (FailureKey key : instanceFailures.keySet()) {
            if (Objects.equals(key.instanceId(), instanceId)) {
                removedKeys.add(key);
            }
        }
        for (FailureKey key : removedKeys) {
            instanceFailures.remove(key);
        }
        if (instanceFailures.isEmpty()) {
            consecutiveMonitoringFailures.remove(serviceName);
        }
        deletePersistedFailureStates(serviceName, removedKeys);
    }

    private boolean hasOutstandingFailures(String serviceName) {
        pruneStaleFailures(serviceName);
        Map<FailureKey, FailureState> failures = consecutiveMonitoringFailures.get(serviceName);
        return failures != null && !failures.isEmpty();
    }

    private void pruneStaleFailures(String serviceName) {
        Map<FailureKey, FailureState> failures = consecutiveMonitoringFailures.get(serviceName);
        if (failures == null || failures.isEmpty()) {
            return;
        }
        List<FailureKey> staleKeys = new ArrayList<>();
        for (Map.Entry<FailureKey, FailureState> entry : failures.entrySet()) {
            if (isFailureStale(serviceName, entry.getKey(), entry.getValue())) {
                staleKeys.add(entry.getKey());
            }
        }
        for (FailureKey key : staleKeys) {
            failures.remove(key);
        }
        if (failures.isEmpty()) {
            consecutiveMonitoringFailures.remove(serviceName);
        }
        deletePersistedFailureStates(serviceName, staleKeys);
    }

    private boolean isFailureStale(String serviceName, FailureKey key, FailureState state) {
        Instant cutoff = Instant.now(clock).minusMillis(Math.max(1L, failureExpiryMs));
        if (state.lastObservedAt().isBefore(cutoff)) {
            return true;
        }
        if (key.instanceId() != null && instanceRepository != null) {
            var knownInstance = instanceRepository.findById(key.instanceId());
            if (knownInstance.isPresent()) {
                return "STOPPED".equalsIgnoreCase(knownInstance.get().getStatus());
            }
            var serviceInstances = instanceRepository
                    .findAllByServiceNameOrderByLastHeartbeatAtDesc(serviceName);
            if (serviceInstances != null && !serviceInstances.isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private void persistFailureState(
            String serviceName, FailureKey key, int count, Instant observedAt) {
        if (failureStateRepository == null) {
            return;
        }
        String stateKey = failureStateKey(serviceName, key.instanceId(), key.signal());
        failureStateRepository.save(new MonitoringFailureStateEntity(
                stateKey, serviceName, key.instanceId(), key.signal(), count, observedAt));
    }

    private void deletePersistedFailureStates(String serviceName, List<FailureKey> keys) {
        if (failureStateRepository == null || keys.isEmpty()) {
            return;
        }
        List<String> stateKeys = keys.stream()
                .map(key -> failureStateKey(serviceName, key.instanceId(), key.signal()))
                .toList();
        failureStateRepository.deleteAllByStateKeyIn(stateKeys);
    }

    private static String failureStateKey(String serviceName, String instanceId, String signal) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            String raw = serviceName + "\0" + (instanceId == null ? "" : instanceId) + "\0" + signal;
            return HexFormat.of().formatHex(digest.digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }

    public synchronized void clearInstanceFailures(String serviceName, String instanceId) {
        clearFailure(serviceName, instanceId);
    }
}