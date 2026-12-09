package com.pulseops.brainservice.engine;

import com.pulseops.brainservice.entity.IncidentEntity;
import com.pulseops.brainservice.entity.RegisteredServiceEntity;
import com.pulseops.brainservice.repository.IncidentRepository;
import com.pulseops.brainservice.repository.RegisteredServiceRepository;
import com.pulseops.brainservice.service.IncidentPersistenceService;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "pulseops.polling.enabled", havingValue = "true", matchIfMissing = true)
public class IncidentInvestigationWatchdog {

    private static final Logger log = LoggerFactory.getLogger(IncidentInvestigationWatchdog.class);

    private final IncidentRepository incidentRepository;
    private final RegisteredServiceRepository registeredServiceRepository;
    private final IncidentPersistenceService persistenceService;
    private final IncidentRegistry incidentRegistry;

    @Value("${pulseops.incident.watchdog.timeout-ms:90000}")
    private long timeoutMs;

    @Value("${pulseops.incident.watchdog.open-timeout-ms:15000}")
    private long openTimeoutMs;

    public IncidentInvestigationWatchdog(
            IncidentRepository incidentRepository,
            RegisteredServiceRepository registeredServiceRepository,
            IncidentPersistenceService persistenceService,
            IncidentRegistry incidentRegistry) {
        this.incidentRepository = incidentRepository;
        this.registeredServiceRepository = registeredServiceRepository;
        this.persistenceService = persistenceService;
        this.incidentRegistry = incidentRegistry;
    }

    @Scheduled(fixedDelayString = "${pulseops.incident.watchdog.interval-ms:5000}")
    @SchedulerLock(
            name = "IncidentInvestigationWatchdog_resolveStalledInvestigations",
            lockAtMostFor = "PT30S",
            lockAtLeastFor = "PT2S")
    public void resolveStalledInvestigations() {
        Instant investigatingCutoff = Instant.now().minusMillis(timeoutMs);
        Instant openCutoff = Instant.now().minusMillis(openTimeoutMs);
        java.util.Map<String, IncidentEntity> staleIncidents = new java.util.LinkedHashMap<>();
        for (String status : java.util.List.of("OPEN", "INVESTIGATING")) {
            for (IncidentEntity incident : incidentRepository.findByStatusIgnoreCase(status)) {
                Instant cutoff = "OPEN".equals(status) ? openCutoff : investigatingCutoff;
                if (incident.getTriggeredAt() != null && !incident.getTriggeredAt().isAfter(cutoff)) {
                    staleIncidents.put(incident.getIncidentId(), incident);
                }
            }
        }
        for (IncidentEntity incident : staleIncidents.values()) {
            try {
                resolveStalledIncident(incident);
            } catch (Exception exception) {
                String reason = "Investigation watchdog failed: " + exception.getMessage();
                log.error("Watchdog could not resolve stalled incident {}: {}",
                        incident.getIncidentId(), exception.getMessage(), exception);
                persistenceService.markStalledIncidentEscalated(incident.getIncidentId(), reason);
            }
        }
    }

    private void resolveStalledIncident(IncidentEntity staleIncident) {
        IncidentEntity incident = incidentRepository.findByIncidentId(staleIncident.getIncidentId())
                .orElse(null);
        if (incident == null
                || (!"OPEN".equalsIgnoreCase(incident.getStatus())
                && !"INVESTIGATING".equalsIgnoreCase(incident.getStatus()))
                || "ESCALATED".equalsIgnoreCase(incident.getStatus())
                || "RESOLVED".equalsIgnoreCase(incident.getStatus())
                || "APPROVING".equalsIgnoreCase(incident.getStatus())
                || "REMEDIATING".equalsIgnoreCase(incident.getStatus())
                || incident.getRemediation() != null) {
            return;
        }

        if (incident.isSuppressedAsCascade()) {
            persistenceService.markStalledIncidentEscalated(
                    incident.getIncidentId(),
                    "Incident was suppressed as a cascading failure; automated restart was skipped");
            return;
        }

        RegisteredServiceEntity service = registeredServiceRepository.findById(incident.getServiceName())
                .orElse(null);
        if (service != null && "UP".equalsIgnoreCase(service.getStatus())) {
            if (incident.getTriggerType() == null
                    || "HEALTH".equalsIgnoreCase(incident.getTriggerType())) {
                persistenceService.recordIncidentResolved(
                        incident.getIncidentId(), "Investigation timed out; service is already UP");
                incidentRegistry.resolveIncident(
                        incident.getServiceName(), IncidentRegistry.TRIGGER_HEALTH);
            } else {
                persistenceService.markStalledIncidentEscalated(
                        incident.getIncidentId(),
                        "Health recovered, but the non-health incident requires operator review");
            }
            return;
        }

        if (service == null || !"DOWN".equalsIgnoreCase(service.getStatus())) {
            persistenceService.markStalledIncidentEscalated(
                    incident.getIncidentId(),
                    service == null
                            ? "Investigation timed out; registered service was not found"
                            : "Investigation timed out; service status is unknown, so no restart was attempted");
            return;
        }

        persistenceService.markStalledIncidentEscalated(
                incident.getIncidentId(),
                "Investigation timed out while service was DOWN; no automatic remediation is performed");
    }
}
