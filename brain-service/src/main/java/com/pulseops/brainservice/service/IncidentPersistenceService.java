package com.pulseops.brainservice.service;

import com.pulseops.brainservice.dto.DiagnosisResponse;
import com.pulseops.brainservice.entity.DiagnosisReportEntity;
import com.pulseops.brainservice.entity.IncidentEntity;
import com.pulseops.brainservice.entity.IncidentEventEntity;
import com.pulseops.brainservice.entity.RemediationAuditEntity;
import com.pulseops.brainservice.repository.IncidentEventRepository;
import com.pulseops.brainservice.repository.IncidentRepository;
import com.pulseops.brainservice.repository.RegisteredServiceRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;

@Service
public class IncidentPersistenceService {

    private static final Logger log = LoggerFactory.getLogger(IncidentPersistenceService.class);
    private static final Set<String> ACTIVE_INCIDENT_STATUSES = Set.of(
            "OPEN", "INVESTIGATING", "ACKNOWLEDGED", "AWAITING_APPROVAL",
            "REMEDIATION_PENDING", "APPROVING", "REMEDIATING", "ESCALATED");
    private final IncidentRepository incidentRepository;
    private final RegisteredServiceRepository registeredServiceRepository;
    private final IncidentEventRepository incidentEventRepository;

    @org.springframework.beans.factory.annotation.Autowired
    public IncidentPersistenceService(
            IncidentRepository incidentRepository,
            RegisteredServiceRepository registeredServiceRepository,
            IncidentEventRepository incidentEventRepository) {
        this.incidentRepository = incidentRepository;
        this.registeredServiceRepository = registeredServiceRepository;
        this.incidentEventRepository = incidentEventRepository;
    }

    public IncidentPersistenceService(
            IncidentRepository incidentRepository,
            RegisteredServiceRepository registeredServiceRepository) {
        this(incidentRepository, registeredServiceRepository, null);
    }

    @Transactional(readOnly = true)
    public List<IncidentEntity> findActiveIncidents() {
        return incidentRepository.findByStatusInIgnoreCase(ACTIVE_INCIDENT_STATUSES);
    }

    @Transactional(readOnly = true)
    public boolean hasActiveIncident(String serviceName) {
        return incidentRepository.findByServiceName(serviceName).stream()
                .anyMatch(incident -> isActiveStatus(incident.getStatus()));
    }

    @Transactional(readOnly = true)
    public boolean hasActiveIncident(String serviceName, String triggerType) {
        String normalizedTrigger = triggerType == null || triggerType.isBlank()
                ? "HEALTH" : triggerType.trim().toUpperCase(java.util.Locale.ROOT);
        return incidentRepository.findByServiceName(serviceName).stream()
                .filter(incident -> isActiveStatus(incident.getStatus()))
                .anyMatch(incident -> {
                    String incidentTrigger = incident.getTriggerType() == null
                            || incident.getTriggerType().isBlank()
                            ? "HEALTH"
                            : incident.getTriggerType().trim().toUpperCase(java.util.Locale.ROOT);
                    return normalizedTrigger.equals(incidentTrigger);
                });
    }

    @Transactional
    public void markIncidentTriggerType(String incidentId, String triggerType) {
        incidentRepository.findForUpdateByIncidentId(incidentId).ifPresent(incident -> {
            incident.setTriggerType(triggerType);
            incidentRepository.save(incident);
        });
    }

    @Transactional(readOnly = true)
    public boolean shouldPreserveOnHealthRecovery(String serviceName) {
        return incidentRepository.findByServiceName(serviceName).stream()
                .filter(incident -> isActiveStatus(incident.getStatus()))
                .filter(incident -> incident.getTriggerType() == null
                        || "HEALTH".equalsIgnoreCase(incident.getTriggerType()))
                .anyMatch(incident -> (incident.getPatchedSnippet() != null
                                && !incident.getPatchedSnippet().isBlank())
                        || Set.of("AWAITING_APPROVAL", "REMEDIATION_PENDING",
                                "APPROVING", "REMEDIATING")
                                .contains(normalizedStatus(incident.getStatus())));
    }

    @Transactional
    public boolean markIncidentInvestigating(String incidentId) {
        return incidentRepository.findForUpdateByIncidentId(incidentId)
                .filter(incident -> "OPEN".equalsIgnoreCase(incident.getStatus()))
                .map(incident -> {
                    incident.setStatus("INVESTIGATING");
                    incidentRepository.save(incident);
                    addEvent(incident, "INVESTIGATING", "SYSTEM",
                            "Investigation started", Instant.now());
                    return true;
                })
                .orElse(false);
    }

    @Transactional
    public void recordIncidentCreated(String incidentId, String serviceName, String severity) {
        recordIncidentCreated(incidentId, serviceName, severity, null,
                "A monitoring signal crossed its incident detection threshold.",
                "No additional health evidence was supplied.");
    }

    @Transactional
    public void recordIncidentCreated(
            String incidentId, String serviceName, String severity, String instanceId,
            String detectionReason, String evidenceSummary) {
        IncidentEntity entity = new IncidentEntity(
                incidentId,
                serviceName,
                severity,
                "OPEN",
                Instant.now()
        );
        entity.setInstanceId(instanceId);
        entity.setDetectionReason(detectionReason);
        entity.setEvidenceSummary(evidenceSummary);
        incidentRepository.save(entity);
        addEvent(entity, "OPEN", "SYSTEM", "Incident detected", entity.getTriggeredAt());
        log.info("💾 [Persistence] Incident '{}' saved to PostgreSQL with status OPEN", incidentId);
    }

    @Transactional
    public boolean recordDiagnosis(String incidentId, DiagnosisResponse diagnosis) {
        return incidentRepository.findForUpdateByIncidentId(incidentId)
                .filter(incident -> !"RESOLVED".equalsIgnoreCase(incident.getStatus()))
                .map(incident -> {
            boolean firstDiagnosis = incident.getDiagnosis() == null;
            String recommendations = diagnosis.getRecommendedNextSteps() != null
                    ? String.join(" | ", diagnosis.getRecommendedNextSteps())
                    : "";

            DiagnosisReportEntity report = new DiagnosisReportEntity(
                    incident,
                    diagnosis.getRootCause(),
                    diagnosis.getConfidence(),
                    diagnosis.getEvidence(),
                    recommendations
            );
            incident.setDiagnosis(report);
            incident.setDiagnosisPending(false);
            if ("OPEN".equalsIgnoreCase(incident.getStatus())) {
                incident.setStatus("INVESTIGATING");
            }
            if (diagnosis.isHasCodeFix()) {
                incident.setTargetFilePath(diagnosis.getTargetFilePath());
                incident.setOriginalSnippet(diagnosis.getOriginalSnippet());
                incident.setPatchedSnippet(diagnosis.getPatchedSnippet());
                incident.setProposedPatch(diagnosis.getPatchedSnippet());
                incident.setTestVerificationStatus("PENDING");
            }
            incidentRepository.save(incident);
            if (firstDiagnosis) {
                addEvent(incident, "DIAGNOSIS", "AI",
                        "AI-generated diagnosis hypothesis recorded", Instant.now());
            }
            log.info("💾 [Persistence] Gemini Diagnosis Report persisted for Incident '{}'", incidentId);
            return true;
        }).orElse(false);
    }

    @Transactional
    public boolean beginDiagnosis(String incidentId) {
        return incidentRepository.findForUpdateByIncidentId(incidentId)
                .filter(incident -> incident.getDiagnosis() == null
                        && !incident.isDiagnosisPending()
                        && !"RESOLVED".equalsIgnoreCase(incident.getStatus()))
                .map(incident -> {
                    incident.setDiagnosisPending(true);
                    incidentRepository.save(incident);
                    addEvent(incident, "DIAGNOSIS_STARTED", "SYSTEM",
                            "AI diagnosis request started", Instant.now());
                    return true;
                })
                .orElse(false);
    }

    @Transactional
    public void failDiagnosis(String incidentId) {
        incidentRepository.findForUpdateByIncidentId(incidentId).ifPresent(incident -> {
            if (incident.isDiagnosisPending()) {
                incident.setDiagnosisPending(false);
                incidentRepository.save(incident);
                addEvent(incident, "DIAGNOSIS_FAILED", "AI",
                        "AI diagnosis failed; provider details were omitted", Instant.now());
            }
        });
    }

    @Transactional
    public boolean acknowledgeIncident(String incidentId) {
        return incidentRepository.findForUpdateByIncidentId(incidentId)
                .filter(incident -> Set.of("OPEN", "INVESTIGATING")
                        .contains(normalizedStatus(incident.getStatus())))
                .map(incident -> {
                    Instant now = Instant.now();
                    incident.setStatus("ACKNOWLEDGED");
                    incident.setAcknowledgedAt(now);
                    incidentRepository.save(incident);
                    addEvent(incident, "ACKNOWLEDGED", "SHARED_KEY_CLIENT",
                            "Incident acknowledged through lifecycle API", now);
                    return true;
                })
                .orElse(false);
    }

    @Transactional
    public boolean resolveLifecycleIncident(String incidentId) {
        return incidentRepository.findForUpdateByIncidentId(incidentId)
                .filter(incident -> Set.of("OPEN", "INVESTIGATING", "ACKNOWLEDGED", "ESCALATED")
                        .contains(normalizedStatus(incident.getStatus())))
                .map(incident -> {
                    resolve(incident, Instant.now(), "Resolved by operator through lifecycle API");
                    incidentRepository.save(incident);
                    addEvent(incident, "RESOLVED", "SHARED_KEY_CLIENT",
                            "Incident resolved through lifecycle API", incident.getResolvedAt());
                    return true;
                })
                .orElse(false);
    }

    @Transactional
    public void recordRemediation(String incidentId, String actionType, boolean dryRun, String mcpOutput, boolean isSuccess) {
        incidentRepository.findByIncidentId(incidentId).ifPresent(incident -> {
            RemediationAuditEntity remediation = incident.getRemediation();
            if (remediation == null) {
                remediation = new RemediationAuditEntity();
                remediation.setIncident(incident);
                incident.setRemediation(remediation);
            }
            remediation.setActionType(actionType);
            remediation.setDryRun(dryRun);
            remediation.setExecutedAt(java.time.LocalDateTime.now());
            remediation.setMcpToolOutput(mcpOutput);
            remediation.setIsSuccessful(isSuccess);
            incidentRepository.save(incident);
            log.info("💾 [Persistence] Remediation Audit record persisted for Incident '{}'", incidentId);
        });
    }

    @Transactional
    public void recordIncidentResolved(String incidentId) {
        recordIncidentResolved(incidentId, null);
    }

    @Transactional
    public void recordIncidentResolved(String incidentId, String resolutionMessage) {
        incidentRepository.findForUpdateByIncidentId(incidentId).ifPresent(incident -> {
            if ("RESOLVED".equalsIgnoreCase(incident.getStatus())) {
                return;
            }
            Instant resolvedAt = Instant.now();
            resolve(incident, resolvedAt, resolutionMessage);
            if (resolutionMessage != null && !resolutionMessage.isBlank()) {
                incident.setResolutionNote(resolutionMessage);
            }
            incidentRepository.save(incident);
            addEvent(incident, "RESOLVED", "SYSTEM",
                    resolutionMessage == null || resolutionMessage.isBlank()
                            ? "Incident resolved" : "Incident resolved after recovery verification",
                    resolvedAt);
        });
    }

    @Transactional
    public void recordIncidentEscalated(String incidentId) {
        recordIncidentEscalated(incidentId, null);
    }

    @Transactional
    public void recordIncidentEscalated(String incidentId, String reason) {
        incidentRepository.findForUpdateByIncidentId(incidentId).ifPresent(incident -> {
            incident.setStatus("ESCALATED");
            if (reason != null && !reason.isBlank()) {
                incident.setResolutionNote(reason);
            }
            incidentRepository.save(incident);
            addEvent(incident, "ESCALATED", "SYSTEM",
                    "Incident escalated for operator attention", Instant.now());
            log.warn("💾 [Persistence] Incident '{}' marked as ESCALATED in PostgreSQL", incidentId);
        });
    }

    @Transactional
    public boolean markInvestigationAwaitingApproval(String incidentId, String reason) {
        return markInvestigationAwaitingApproval(incidentId, "RESTART_SERVICE", reason);
    }

    @Transactional
    public boolean markInvestigationAwaitingApproval(String incidentId, String actionType, String reason) {
        String normalizedAction = actionType == null || actionType.isBlank()
                ? "RESTART_SERVICE" : actionType.trim().toUpperCase(java.util.Locale.ROOT);
        return incidentRepository.findForUpdateByIncidentId(incidentId)
                .filter(incident -> isPendingInvestigation(incident.getStatus())
                        || "ACKNOWLEDGED".equalsIgnoreCase(incident.getStatus()))
                .map(incident -> {
                    incident.setStatus("AWAITING_APPROVAL");
                    incident.setAwaitingApproval(true);
                    incident.setPendingAction(normalizedAction);
                    incident.setResolutionNote(reason);
                    incidentRepository.save(incident);
                    addEvent(incident, "AWAITING_APPROVAL", "SYSTEM",
                            "Incident moved to Co-Pilot approval queue (" + normalizedAction + ")",
                            Instant.now());
                    return true;
                })
                .orElse(false);
    }

    @Transactional
    public void recordLifecycleEvent(
            String incidentId, String eventType, String actorType, String description) {
        if (incidentId == null || incidentId.isBlank()) {
            return;
        }
        incidentRepository.findByIncidentId(incidentId).ifPresent(incident ->
                addEvent(incident, eventType, actorType, description, Instant.now()));
    }

    @Transactional
    public boolean markInvestigationRemediationPending(String incidentId, String reason) {
        return incidentRepository.findForUpdateByIncidentId(incidentId)
                .filter(incident -> isPendingInvestigation(incident.getStatus()))
                .map(incident -> {
                    incident.setStatus("REMEDIATION_PENDING");
                    incident.setAwaitingApproval(false);
                    incident.setPendingAction("RESTART_SERVICE");
                    incident.setResolutionNote(reason);
                    incidentRepository.save(incident);
                    addEvent(incident, "REMEDIATION_PENDING", "SYSTEM",
                            "Incident entered the existing remediation workflow", Instant.now());
                    return true;
                })
                .orElse(false);
    }

    @Transactional
    public boolean markStalledIncidentEscalated(String incidentId, String reason) {
        return incidentRepository.findForUpdateByIncidentId(incidentId)
                .filter(incident -> "INVESTIGATING".equalsIgnoreCase(incident.getStatus())
                        || "OPEN".equalsIgnoreCase(incident.getStatus())
                        || "REMEDIATION_PENDING".equalsIgnoreCase(incident.getStatus()))
                .map(incident -> {
                    incident.setStatus("ESCALATED");
                    incident.setAwaitingApproval(false);
                    incident.setResolutionNote(reason);
                    incidentRepository.save(incident);
                    addEvent(incident, "ESCALATED", "SYSTEM",
                            "Investigation stalled; operator attention required", Instant.now());
                    return true;
                })
                .orElse(false);
    }

    @Transactional
    public void recordRecoveredService(String serviceName) {
        Instant recoveredAt = Instant.now();
        for (IncidentEntity incident : incidentRepository.findForUpdateByServiceName(serviceName)) {
            if (!"RESOLVED".equalsIgnoreCase(incident.getStatus())
                    && (incident.getTriggerType() == null
                    || "HEALTH".equalsIgnoreCase(incident.getTriggerType()))
                    && (incident.getPatchedSnippet() == null
                    || incident.getPatchedSnippet().isBlank())
                    && !Set.of("AWAITING_APPROVAL", "REMEDIATION_PENDING",
                            "APPROVING", "REMEDIATING")
                            .contains(normalizedStatus(incident.getStatus()))) {
                incident.setStatus("RESOLVED");
                incident.setResolvedAt(recoveredAt);
                incident.setAwaitingApproval(false);
                incident.setResolutionNote("Service recovered to UP");
                if (incident.getTriggeredAt() != null) {
                    incident.setMttrSeconds(
                            Duration.between(incident.getTriggeredAt(), recoveredAt).getSeconds());
                }
                incidentRepository.save(incident);
                addEvent(incident, "RESOLVED", "SYSTEM",
                        "Health checks reported service recovery", recoveredAt);
                log.info("💾 [Persistence] Incident '{}' auto-resolved: Service recovered to UP",
                        incident.getIncidentId());
            }

        }
    }

    private boolean isPendingInvestigation(String status) {
        return "OPEN".equalsIgnoreCase(status)
                || "INVESTIGATING".equalsIgnoreCase(status);
    }

    private boolean isActiveStatus(String status) {
        return status != null && Set.of(
                "OPEN", "INVESTIGATING", "ACKNOWLEDGED", "AWAITING_APPROVAL", "REMEDIATION_PENDING",
                "APPROVING", "REMEDIATING", "ESCALATED")
                .contains(status.toUpperCase(java.util.Locale.ROOT));
    }

    private String normalizedStatus(String status) {
        return status == null ? "" : status.toUpperCase(java.util.Locale.ROOT);
    }

    private void resolve(IncidentEntity incident, Instant resolvedAt, String resolutionMessage) {
        incident.setResolvedAt(resolvedAt);
        incident.setStatus("RESOLVED");
        incident.setAwaitingApproval(false);
        if (resolutionMessage != null && !resolutionMessage.isBlank()) {
            incident.setResolutionNote(resolutionMessage);
        }
        if (incident.getTriggeredAt() != null) {
            long mttrSeconds = Duration.between(incident.getTriggeredAt(), resolvedAt).getSeconds();
            incident.setMttrSeconds(mttrSeconds);
            log.info("💾 [Persistence] Incident '{}' marked RESOLVED. Calculated MTTR: {} seconds",
                    incident.getIncidentId(), mttrSeconds);
        }
    }

    private void addEvent(
            IncidentEntity incident, String eventType, String actorType,
            String description, Instant occurredAt) {
        if (incidentEventRepository != null && incident.getId() != null) {
            incidentEventRepository.save(new IncidentEventEntity(
                    incident, eventType, actorType, description, occurredAt));
        }
    }
}