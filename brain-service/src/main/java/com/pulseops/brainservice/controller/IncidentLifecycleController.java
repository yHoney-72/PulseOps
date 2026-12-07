package com.pulseops.brainservice.controller;

import com.pulseops.brainservice.dto.IncidentApiError;
import com.pulseops.brainservice.dto.IncidentDetailView;
import com.pulseops.brainservice.dto.IncidentDiagnosisView;
import com.pulseops.brainservice.dto.IncidentEventView;
import com.pulseops.brainservice.dto.IncidentRequest;
import com.pulseops.brainservice.dto.IncidentSummaryView;
import com.pulseops.brainservice.dto.RemediationDecision;
import com.pulseops.brainservice.engine.ActionPolicyEngine;
import com.pulseops.brainservice.engine.IncidentRegistry;
import com.pulseops.brainservice.entity.DiagnosisReportEntity;
import com.pulseops.brainservice.entity.IncidentEntity;
import com.pulseops.brainservice.entity.RegisteredServiceEntity;
import com.pulseops.brainservice.exception.AiProviderException;
import com.pulseops.brainservice.repository.IncidentEventRepository;
import com.pulseops.brainservice.repository.IncidentRepository;
import com.pulseops.brainservice.repository.RegisteredServiceRepository;
import com.pulseops.brainservice.service.DiagnosisService;
import com.pulseops.brainservice.service.IncidentPersistenceService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/incident-lifecycle/incidents")
public class IncidentLifecycleController {

    private static final Set<String> KNOWN_STATUSES = Set.of(
            "OPEN", "INVESTIGATING", "ACKNOWLEDGED", "AWAITING_APPROVAL",
            "REMEDIATION_PENDING", "APPROVING", "REMEDIATING", "ESCALATED",
            "DRY_RUN", "APPROVAL_EXECUTION_FAILED", "REJECTED", "RESOLVED");

    private final IncidentRepository incidentRepository;
    private final IncidentEventRepository incidentEventRepository;
    private final IncidentPersistenceService persistenceService;
    private final DiagnosisService diagnosisService;

    @Autowired(required = false)
    private IncidentRegistry incidentRegistry;

    @Autowired(required = false)
    private ActionPolicyEngine actionPolicyEngine;

    @Autowired(required = false)
    private RegisteredServiceRepository registeredServiceRepository;

    @Value("${pulseops.security.operator-api-key:}")
    private String apiKey = "";

    @Autowired
    public IncidentLifecycleController(
            IncidentRepository incidentRepository,
            IncidentEventRepository incidentEventRepository,
            IncidentPersistenceService persistenceService,
            DiagnosisService diagnosisService) {
        this.incidentRepository = incidentRepository;
        this.incidentEventRepository = incidentEventRepository;
        this.persistenceService = persistenceService;
        this.diagnosisService = diagnosisService;
    }

    @GetMapping
    public ResponseEntity<?> list(
            @RequestHeader(name = "X-PulseOps-Operator-Key", required = false) String requestApiKey,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String serviceName,
            @RequestParam(required = false) String instanceId) {
        if (!isAuthorized(requestApiKey)) {
            return unauthorized();
        }
        String normalizedStatus = status == null || status.isBlank()
                ? null : status.toUpperCase(Locale.ROOT);
        if (normalizedStatus != null && !KNOWN_STATUSES.contains(normalizedStatus)) {
            return ResponseEntity.badRequest().body(new IncidentApiError(
                    "INVALID_STATUS", "The requested incident status is not supported."));
        }
        return ResponseEntity.ok(incidentRepository.findLifecycleIncidents(
                        normalizedStatus, normalizeServiceName(serviceName), blankToNull(instanceId))
                .stream().map(this::summary).toList());
    }

    @GetMapping("/{incidentId}")
    public ResponseEntity<?> get(
            @PathVariable String incidentId,
            @RequestHeader(name = "X-PulseOps-Operator-Key", required = false) String requestApiKey) {
        if (!isAuthorized(requestApiKey)) {
            return unauthorized();
        }
        return incidentRepository.findByIncidentId(incidentId)
                .<ResponseEntity<?>>map(incident -> ResponseEntity.ok(detail(incident)))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @PostMapping("/{incidentId}/acknowledge")
    public ResponseEntity<?> acknowledge(
            @PathVariable String incidentId,
            @RequestHeader(name = "X-PulseOps-Operator-Key", required = false) String requestApiKey) {
        if (!isAuthorized(requestApiKey)) {
            return unauthorized();
        }
        if (!incidentRepository.existsByIncidentId(incidentId)) {
            return ResponseEntity.notFound().build();
        }
        if (!persistenceService.acknowledgeIncident(incidentId)) {
            return conflict("INVALID_TRANSITION",
                    "Only OPEN or INVESTIGATING incidents can be acknowledged.");
        }
        return get(incidentId, requestApiKey);
    }

    @PostMapping("/{incidentId}/resolve")
    public ResponseEntity<?> resolve(
            @PathVariable String incidentId,
            @RequestHeader(name = "X-PulseOps-Operator-Key", required = false) String requestApiKey) {
        if (!isAuthorized(requestApiKey)) {
            return unauthorized();
        }
        if (!incidentRepository.existsByIncidentId(incidentId)) {
            return ResponseEntity.notFound().build();
        }
        if (!persistenceService.resolveLifecycleIncident(incidentId)) {
            return conflict("INVALID_TRANSITION",
                    "This incident state cannot be resolved through the lifecycle API.");
        }
        if (incidentRegistry != null) {
            incidentRegistry.resolveIncidentById(incidentId);
        }
        return get(incidentId, requestApiKey);
    }

    @PostMapping("/{incidentId}/diagnose")
    public ResponseEntity<?> diagnose(
            @PathVariable String incidentId,
            @RequestHeader(name = "X-PulseOps-Operator-Key", required = false) String requestApiKey) {
        if (!isAuthorized(requestApiKey)) {
            return unauthorized();
        }
        IncidentEntity incident = incidentRepository.findByIncidentId(incidentId).orElse(null);
        if (incident == null) {
            return ResponseEntity.notFound().build();
        }
        if (incident.getDiagnosis() != null || incident.isDiagnosisPending()
                || "RESOLVED".equalsIgnoreCase(incident.getStatus())) {
            return conflict("DIAGNOSIS_EXISTS",
                    "This incident cannot accept another diagnosis request.");
        }
        if (!persistenceService.beginDiagnosis(incidentId)) {
            return conflict("DIAGNOSIS_IN_PROGRESS",
                    "A diagnosis request is already in progress for this incident.");
        }

        IncidentRequest request = new IncidentRequest();
        request.setServiceName(incident.getServiceName());
        request.setErrorMessage(String.join(" ",
                blankToDefault(incident.getDetectionReason(), "Monitoring detected an incident."),
                blankToDefault(incident.getEvidenceSummary(), "")));
        boolean diagnosisPersisted = false;
        try {
            var diagnosis = diagnosisService.diagnose(request);
            if (diagnosis == null) {
                return providerFailure(AiProviderException.Kind.INVALID_RESPONSE);
            }
            if (!persistenceService.recordDiagnosis(incidentId, diagnosis)) {
                return conflict("INVALID_TRANSITION",
                        "The incident changed state before diagnosis could be saved.");
            }
            diagnosisPersisted = true;
            maybeQueueForApproval(incidentId, incident.getServiceName(), diagnosis);
            return incidentRepository.findByIncidentId(incidentId)
                    .<ResponseEntity<?>>map(updated -> ResponseEntity.ok(detail(updated)))
                    .orElseGet(() -> ResponseEntity.notFound().build());
        } catch (AiProviderException exception) {
            return providerFailure(exception.getKind());
        } catch (RuntimeException exception) {
            throw exception;
        } finally {
            if (!diagnosisPersisted) {
                persistenceService.failDiagnosis(incidentId);
            }
        }
    }

    private void maybeQueueForApproval(
            String incidentId, String serviceName, com.pulseops.brainservice.dto.DiagnosisResponse diagnosis) {
        if (actionPolicyEngine == null || registeredServiceRepository == null || diagnosis == null) {
            return;
        }
        RegisteredServiceEntity service = registeredServiceRepository.findById(serviceName).orElse(null);
        if (service == null || !service.isAutoHealEnabled() || !service.isApprovalRequired()) {
            return;
        }
        RemediationDecision decision = actionPolicyEngine.evaluate(serviceName, diagnosis);
        if (decision != null
                && decision.actionType() != RemediationDecision.ActionType.NO_ACTION
                && decision.actionType() != RemediationDecision.ActionType.NOTIFY_OPS
                && !decision.approved()) {
            persistenceService.markInvestigationAwaitingApproval(
                    incidentId, decision.actionType().name(), decision.reason());
        }
    }

    private IncidentDetailView detail(IncidentEntity incident) {
        List<IncidentEventView> history = incidentEventRepository
                .findByIncidentIncidentIdOrderByOccurredAtAsc(incident.getIncidentId())
                .stream()
                .map(event -> new IncidentEventView(
                        event.getEventType(), event.getActorType(),
                        event.getDescription(), event.getOccurredAt()))
                .toList();
        return new IncidentDetailView(summary(incident), history);
    }

    private IncidentSummaryView summary(IncidentEntity incident) {
        DiagnosisReportEntity report = incident.getDiagnosis();
        IncidentDiagnosisView diagnosis = report == null ? null : new IncidentDiagnosisView(
                report.getSource() == null || "AI_GENERATED".equalsIgnoreCase(report.getSource()),
                report.getRootCause(),
                report.getConfidence(),
                report.getEvidenceSummary(),
                report.getRecommendations() == null || report.getRecommendations().isBlank()
                        ? List.of()
                        : Arrays.stream(report.getRecommendations().split("\\s+\\|\\s+"))
                                .collect(Collectors.toList()),
                report.getDiagnosedAt());
        return new IncidentSummaryView(
                incident.getIncidentId(), incident.getServiceName(), incident.getInstanceId(),
                incident.getTriggerType(), incident.getSeverity(), incident.getStatus(),
                incident.getTriggeredAt(), incident.getAcknowledgedAt(), incident.getResolvedAt(),
                incident.getDetectionReason(), incident.getEvidenceSummary(),
                incident.getResolutionNote(), diagnosis);
    }

    private ResponseEntity<IncidentApiError> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(new IncidentApiError("UNAUTHORIZED", "A valid PulseOps shared key is required."));
    }

    private ResponseEntity<IncidentApiError> conflict(String code, String message) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new IncidentApiError(code, message));
    }

    private ResponseEntity<IncidentApiError> providerFailure(AiProviderException.Kind kind) {
        String message = switch (kind) {
            case AUTHENTICATION -> "The configured AI provider rejected its credentials.";
            case RATE_LIMIT -> "The configured AI provider rate limit was reached.";
            case CONNECTION -> "The configured AI provider could not be reached.";
            case TIMEOUT -> "The configured AI provider request timed out.";
            case INVALID_RESPONSE -> "The configured AI provider returned an unsupported response.";
            case UNSUPPORTED -> "The configured AI provider is not supported.";
            case DISABLED -> "AI diagnosis is disabled in Brain Service configuration.";
        };
        HttpStatus status = kind == AiProviderException.Kind.DISABLED
                ? HttpStatus.CONFLICT : HttpStatus.BAD_GATEWAY;
        return ResponseEntity.status(status)
                .body(new IncidentApiError(kind.name(), message));
    }

    private boolean isAuthorized(String requestApiKey) {
        return apiKey != null && !apiKey.isBlank()
                && MessageDigest.isEqual(
                        apiKey.getBytes(StandardCharsets.UTF_8),
                        (requestApiKey == null ? "" : requestApiKey)
                                .getBytes(StandardCharsets.UTF_8));
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private String normalizeServiceName(String serviceName) {
        String normalized = blankToNull(serviceName);
        return normalized == null ? null : normalized.toLowerCase(Locale.ROOT);
    }

    private String blankToDefault(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }
}
