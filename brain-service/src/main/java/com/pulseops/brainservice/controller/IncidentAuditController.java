package com.pulseops.brainservice.controller;

import com.pulseops.brainservice.entity.IncidentEntity;
import com.pulseops.brainservice.repository.IncidentEventRepository;
import com.pulseops.brainservice.repository.IncidentRepository;
import com.pulseops.brainservice.engine.IncidentRegistry;
import com.pulseops.brainservice.engine.RemediationExecutorService;
import com.pulseops.brainservice.engine.RecoveryVerificationService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/incidents")
public class IncidentAuditController {

    private final IncidentRepository incidentRepository;
    private final IncidentEventRepository incidentEventRepository;
    private final RemediationExecutorService remediationExecutorService;
    private final RecoveryVerificationService recoveryVerificationService;

    @Autowired(required = false)
    private IncidentRegistry incidentRegistry;

    @Autowired
    public IncidentAuditController(IncidentRepository incidentRepository,
                                   IncidentEventRepository incidentEventRepository,
                                   RemediationExecutorService remediationExecutorService,
                                   RecoveryVerificationService recoveryVerificationService) {
        this.incidentRepository = incidentRepository;
        this.incidentEventRepository = incidentEventRepository;
        this.remediationExecutorService = remediationExecutorService;
        this.recoveryVerificationService = recoveryVerificationService;
    }

    @GetMapping
    public ResponseEntity<List<IncidentEntity>> getAllIncidents() {
        return ResponseEntity.ok(incidentRepository.findAllByOrderByTriggeredAtDesc());
    }

    @DeleteMapping("/resolved")
    @Transactional
    public ResponseEntity<Void> clearResolvedIncidents() {
        incidentEventRepository.deleteEventsForResolvedIncidents();
        List<IncidentEntity> resolved = incidentRepository.findByStatusIgnoreCase("RESOLVED");
        incidentRepository.deleteAll(resolved);
        if (incidentRegistry != null) {
            resolved.forEach(incident -> incidentRegistry.resolveIncidentById(incident.getIncidentId()));
        }
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/active")
    public ResponseEntity<List<IncidentEntity>> getActiveIncidents() {
        return ResponseEntity.ok(incidentRepository.findByStatus("OPEN"));
    }

    @GetMapping("/{incidentId}")
    public ResponseEntity<IncidentEntity> getIncidentById(@PathVariable String incidentId) {
        return incidentRepository.findByIncidentId(incidentId)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/{incidentId}/approve")
    public ResponseEntity<IncidentEntity> approve(@PathVariable String incidentId) {
        IncidentEntity incident = incidentRepository.findByIncidentId(incidentId).orElse(null);
        if (incident == null) {
            return ResponseEntity.notFound().build();
        }
        if (List.of("APPROVING", "REMEDIATING", "ESCALATED", "RESOLVED", "DRY_RUN")
                .contains(incident.getStatus() == null ? "" : incident.getStatus().toUpperCase(java.util.Locale.ROOT))) {
            return ResponseEntity.ok(incident);
        }
        if (!incident.isAwaitingApproval()) {
            return ResponseEntity.status(409).build();
        }
        boolean executed = remediationExecutorService.approveIncident(incidentId);
        if (!executed) {
            IncidentEntity updated = incidentRepository.findByIncidentId(incidentId).orElse(incident);
            String updatedStatus = updated.getStatus() == null
                    ? "" : updated.getStatus().toUpperCase(java.util.Locale.ROOT);
            if ("APPROVAL_EXECUTION_FAILED".equals(updatedStatus) || "OPEN".equals(updatedStatus)) {
                return ResponseEntity.status(409).build();
            }
            return reopenFailedApproval(updated,
                    "Approved remediation failed or post-restart verification did not succeed");
        }
        return incidentRepository.findByIncidentId(incidentId)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    private ResponseEntity<IncidentEntity> reopenFailedApproval(
            IncidentEntity incident, String failureReason) {
        IncidentEntity current = incidentRepository.findByIncidentId(incident.getIncidentId())
                .orElse(incident);
        if (!"RESOLVED".equalsIgnoreCase(current.getStatus())) {
            current.setStatus("OPEN");
            current.setAwaitingApproval(false);
            current.setResolutionNote(failureReason);
            incidentRepository.save(current);
        }
        return ResponseEntity.status(409).build();
    }

    @PostMapping("/{incidentId}/reject")
    public ResponseEntity<IncidentEntity> reject(@PathVariable String incidentId) {
        if (incidentRepository.findByIncidentId(incidentId).isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        if (!incidentRepository.findByIncidentId(incidentId).get().isAwaitingApproval()) {
            return ResponseEntity.status(409).build();
        }
        boolean rejected = remediationExecutorService.rejectIncident(incidentId);
        if (!rejected) {
            return ResponseEntity.notFound().build();
        }
        return incidentRepository.findByIncidentId(incidentId)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }
}