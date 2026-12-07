package com.pulseops.brainservice.engine;

import com.pulseops.brainservice.entity.IncidentEntity;
import com.pulseops.brainservice.service.IncidentPersistenceService;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

@Component
public class IncidentRegistry {

    private static final Logger log = LoggerFactory.getLogger(IncidentRegistry.class);
    public static final String TRIGGER_HEALTH = "HEALTH";
    public static final String TRIGGER_EXCEPTION = "EXCEPTION";

    public enum Severity {
        LOW,
        MEDIUM,
        HIGH,
        CRITICAL
    }

    private record IncidentKey(String serviceName, String triggerType) {}

    private final Map<IncidentKey, ActiveIncident> activeIncidents = new ConcurrentHashMap<>();

    @Autowired(required = false)
    private IncidentPersistenceService persistenceService;

    @Autowired
    public IncidentRegistry() {}

    IncidentRegistry(IncidentPersistenceService persistenceService) {
        this.persistenceService = persistenceService;
    }

    @PostConstruct
    public synchronized void rehydrateActiveIncidents() {
        if (persistenceService == null) {
            return;
        }
        List<IncidentEntity> active = persistenceService.findActiveIncidents();
        if (active == null || active.isEmpty()) {
            return;
        }
        for (IncidentEntity entity : active) {
            if (entity.getServiceName() == null || entity.getIncidentId() == null) {
                continue;
            }
            IncidentKey key = incidentKey(entity.getServiceName(), entity.getTriggerType());
            activeIncidents.putIfAbsent(key, new ActiveIncident(
                    entity.getIncidentId(),
                    entity.getServiceName(),
                    entity.getSeverity() != null ? entity.getSeverity() : Severity.HIGH.name(),
                    entity.getDetectionReason() != null && !entity.getDetectionReason().isBlank()
                            ? entity.getDetectionReason()
                            : "Active incident restored from persistence",
                    entity.getTriggeredAt() != null ? entity.getTriggeredAt() : Instant.now()));
        }
    }

    public record ActiveIncident(
            String incidentId,
            String serviceName,
            String severity,
            String description,
            Instant detectedAt
    ) {}

    public boolean isIncidentActive(String serviceName) {
        return activeIncidents.keySet().stream()
                .anyMatch(key -> Objects.equals(key.serviceName(), serviceName));
    }

    public boolean isIncidentActive(String serviceName, String triggerType) {
        return activeIncidents.containsKey(incidentKey(serviceName, triggerType));
    }

    public synchronized String registerIncident(
            String serviceName, Severity severity, String description) {
        return registerIncident(serviceName, severity, description, null,
                description, "Monitoring detected an incident.");
    }

    public synchronized String registerIncident(
            String serviceName, Severity severity, String description,
            String instanceId, String detectionReason, String evidenceSummary) {
        return registerIncident(
                serviceName, severity, description, instanceId,
                detectionReason, evidenceSummary, inferTriggerType(description));
    }

    public synchronized String registerIncident(
            String serviceName, Severity severity, String description,
            String instanceId, String detectionReason, String evidenceSummary,
            String triggerType) {
        IncidentKey key = incidentKey(serviceName, triggerType);
        ActiveIncident existing = activeIncidents.get(key);
        if (existing != null) {
            return existing.incidentId();
        }
        String incidentId = "INC-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        ActiveIncident incident = new ActiveIncident(
                incidentId,
                serviceName,
                severity.name(),
                description,
                Instant.now()
        );
        activeIncidents.put(key, incident);

        if (persistenceService != null) {
            persistenceService.recordIncidentCreated(
                    incidentId, serviceName, severity.name(), instanceId,
                    detectionReason, evidenceSummary);
        }

        log.warn("🚨 [IncidentRegistry] NEW INCIDENT REGISTERED: ID={}, Service={}, Trigger={}, Severity={}",
                incidentId, serviceName, key.triggerType(), severity);
        return incidentId;
    }

    public Optional<ActiveIncident> getActiveIncident(String serviceName) {
        return getActiveIncident(serviceName, TRIGGER_HEALTH)
                .or(() -> getActiveIncident(serviceName, TRIGGER_EXCEPTION))
                .or(() -> activeIncidents.entrySet().stream()
                        .filter(entry -> Objects.equals(entry.getKey().serviceName(), serviceName))
                        .map(Map.Entry::getValue)
                        .findFirst());
    }

    public Optional<ActiveIncident> getActiveIncident(String serviceName, String triggerType) {
        return Optional.ofNullable(activeIncidents.get(incidentKey(serviceName, triggerType)));
    }

    public void markIncidentInvestigating(String incidentId) {
        if (persistenceService != null) {
            persistenceService.markIncidentInvestigating(incidentId);
        }
    }

    public void resolveIncident(String serviceName) {
        activeIncidents.keySet().stream()
                .filter(key -> Objects.equals(key.serviceName(), serviceName))
                .toList()
                .forEach(key -> {
                    ActiveIncident removed = activeIncidents.remove(key);
                    if (removed != null) {
                        log.info("✅ [IncidentRegistry] INCIDENT RESOLVED & CLEARED: ID={}, Service={}, Trigger={}",
                                removed.incidentId(), serviceName, key.triggerType());
                    }
                });
    }

    public void resolveIncident(String serviceName, String triggerType) {
        IncidentKey key = incidentKey(serviceName, triggerType);
        ActiveIncident removed = activeIncidents.remove(key);
        if (removed != null) {
            log.info("✅ [IncidentRegistry] INCIDENT RESOLVED & CLEARED: ID={}, Service={}, Trigger={}",
                    removed.incidentId(), serviceName, key.triggerType());
        }
    }

    public void resolveIncidentById(String incidentId) {
        if (incidentId == null || incidentId.isBlank()) {
            return;
        }
        activeIncidents.entrySet().stream()
                .filter(entry -> Objects.equals(entry.getValue().incidentId(), incidentId))
                .map(Map.Entry::getKey)
                .toList()
                .forEach(key -> {
                    ActiveIncident removed = activeIncidents.remove(key);
                    if (removed != null) {
                        log.info("✅ [IncidentRegistry] INCIDENT RESOLVED & CLEARED: ID={}, Service={}, Trigger={}",
                                removed.incidentId(), key.serviceName(), key.triggerType());
                    }
                });
    }

    public void resolveIncidentById(String serviceName, String incidentId) {
        if (incidentId == null) {
            resolveIncident(serviceName);
            return;
        }
        activeIncidents.entrySet().stream()
                .filter(entry -> Objects.equals(entry.getKey().serviceName(), serviceName)
                        && Objects.equals(entry.getValue().incidentId(), incidentId))
                .map(Map.Entry::getKey)
                .toList()
                .forEach(key -> {
                    ActiveIncident removed = activeIncidents.remove(key);
                    if (removed != null) {
                        log.info("✅ [IncidentRegistry] INCIDENT RESOLVED & CLEARED: ID={}, Service={}, Trigger={}",
                                removed.incidentId(), serviceName, key.triggerType());
                    }
                });
    }

    public Map<String, ActiveIncident> getAllActiveIncidents() {
        return activeIncidents.entrySet().stream()
                .collect(Collectors.toUnmodifiableMap(
                        entry -> entry.getKey().serviceName(),
                        Map.Entry::getValue,
                        (first, second) -> first));
    }

    private IncidentKey incidentKey(String serviceName, String triggerType) {
        return new IncidentKey(serviceName, normalizeTriggerType(triggerType));
    }

    private String normalizeTriggerType(String triggerType) {
        if (triggerType == null || triggerType.isBlank()) {
            return TRIGGER_HEALTH;
        }
        return triggerType.trim().toUpperCase(Locale.ROOT);
    }

    private String inferTriggerType(String description) {
        if (description != null && description.startsWith("Uncaught exception detected:")) {
            return TRIGGER_EXCEPTION;
        }
        return TRIGGER_HEALTH;
    }
}