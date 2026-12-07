package com.pulseops.brainservice.entity;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "incidents")
public class IncidentEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "incident_id", unique = true, nullable = false)
    private String incidentId;

    @Column(name = "service_name", nullable = false)
    private String serviceName;

    @Column(nullable = false)
    private String severity;

    @Column(nullable = false)
    private String status;

    @Column(name = "triggered_at", nullable = false)
    private Instant triggeredAt;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @Column(name = "mttr_seconds")
    private Long mttrSeconds;

    @Column(name = "proposed_patch", columnDefinition = "TEXT")
    private String proposedPatch;

    @Column(name = "target_file_path", columnDefinition = "TEXT")
    private String targetFilePath;

    @Column(name = "original_snippet", columnDefinition = "TEXT")
    private String originalSnippet;

    @Column(name = "patched_snippet", columnDefinition = "TEXT")
    private String patchedSnippet;

    @Column(name = "test_verification_status", nullable = false)
    private String testVerificationStatus = "PENDING";

    @Column(name = "github_pr_url", columnDefinition = "TEXT")
    private String githubPrUrl;

    @Column(name = "awaiting_approval", nullable = false)
    private boolean awaitingApproval = false;

    @Column(name = "root_cause_service")
    private String rootCauseService;

    @Column(name = "trigger_type")
    private String triggerType;

    @Column(name = "instance_id")
    private String instanceId;

    @Column(name = "detection_reason", columnDefinition = "TEXT")
    private String detectionReason;

    @Column(name = "evidence_summary", columnDefinition = "TEXT")
    private String evidenceSummary;

    @Column(name = "acknowledged_at")
    private Instant acknowledgedAt;

    @Column(name = "diagnosis_pending", columnDefinition = "boolean default false")
    private Boolean diagnosisPending = false;

    @Column(name = "cascading_affected_services", columnDefinition = "TEXT")
    private String cascadingAffectedServices;

    @Column(name = "suppressed_as_cascade", nullable = false)
    private boolean suppressedAsCascade = false;

    @Column(name = "pending_action")
    private String pendingAction;

    @Column(name = "resolution_note", columnDefinition = "TEXT")
    private String resolutionNote;

    @OneToOne(mappedBy = "incident", cascade = CascadeType.ALL, fetch = FetchType.LAZY)
    private DiagnosisReportEntity diagnosis;

    @OneToOne(mappedBy = "incident", cascade = CascadeType.ALL, fetch = FetchType.LAZY)
    private RemediationAuditEntity remediation;

    public IncidentEntity() {}

    public IncidentEntity(String incidentId, String serviceName, String severity, String status, Instant triggeredAt) {
        this.incidentId = incidentId;
        this.serviceName = serviceName;
        this.severity = severity;
        this.status = status;
        this.triggeredAt = triggeredAt;
    }
    public Long getId() { return id; }
    public String getIncidentId() { return incidentId; }
    public void setIncidentId(String incidentId) { this.incidentId = incidentId; }
    public String getServiceName() { return serviceName; }
    public void setServiceName(String serviceName) { this.serviceName = serviceName; }
    public String getSeverity() { return severity; }
    public void setSeverity(String severity) { this.severity = severity; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Instant getTriggeredAt() { return triggeredAt; }
    public void setTriggeredAt(Instant triggeredAt) { this.triggeredAt = triggeredAt; }
    @JsonProperty("detectedAt")
    public Instant getDetectedAt() { return triggeredAt; }
    public Instant getResolvedAt() { return resolvedAt; }
    public void setResolvedAt(Instant resolvedAt) { this.resolvedAt = resolvedAt; }
    public Long getMttrSeconds() { return mttrSeconds; }
    public void setMttrSeconds(Long mttrSeconds) { this.mttrSeconds = mttrSeconds; }
    public DiagnosisReportEntity getDiagnosis() { return diagnosis; }
    public void setDiagnosis(DiagnosisReportEntity diagnosis) { this.diagnosis = diagnosis; }
    public RemediationAuditEntity getRemediation() { return remediation; }
    public void setRemediation(RemediationAuditEntity remediation) { this.remediation = remediation; }
    public String getProposedPatch() { return proposedPatch; }
    public void setProposedPatch(String proposedPatch) { this.proposedPatch = proposedPatch; }
    public String getTargetFilePath() { return targetFilePath; }
    public void setTargetFilePath(String targetFilePath) { this.targetFilePath = targetFilePath; }
    public String getOriginalSnippet() { return originalSnippet; }
    public void setOriginalSnippet(String originalSnippet) { this.originalSnippet = originalSnippet; }
    public String getPatchedSnippet() { return patchedSnippet; }
    public void setPatchedSnippet(String patchedSnippet) { this.patchedSnippet = patchedSnippet; }
    public String getTestVerificationStatus() { return testVerificationStatus; }
    public void setTestVerificationStatus(String testVerificationStatus) { this.testVerificationStatus = testVerificationStatus; }
    public String getGithubPrUrl() { return githubPrUrl; }
    public void setGithubPrUrl(String githubPrUrl) { this.githubPrUrl = githubPrUrl; }
    public boolean isAwaitingApproval() { return awaitingApproval; }
    public void setAwaitingApproval(boolean awaitingApproval) { this.awaitingApproval = awaitingApproval; }
    public String getRootCauseService() { return rootCauseService; }
    public void setRootCauseService(String rootCauseService) { this.rootCauseService = rootCauseService; }
    public String getTriggerType() { return triggerType; }
    public void setTriggerType(String triggerType) { this.triggerType = triggerType; }
    public String getInstanceId() { return instanceId; }
    public void setInstanceId(String instanceId) { this.instanceId = instanceId; }
    public String getDetectionReason() { return detectionReason; }
    public void setDetectionReason(String detectionReason) { this.detectionReason = detectionReason; }
    public String getEvidenceSummary() { return evidenceSummary; }
    public void setEvidenceSummary(String evidenceSummary) { this.evidenceSummary = evidenceSummary; }
    public Instant getAcknowledgedAt() { return acknowledgedAt; }
    public void setAcknowledgedAt(Instant acknowledgedAt) { this.acknowledgedAt = acknowledgedAt; }
    public boolean isDiagnosisPending() { return Boolean.TRUE.equals(diagnosisPending); }
    public void setDiagnosisPending(boolean diagnosisPending) { this.diagnosisPending = diagnosisPending; }
    public String getCascadingAffectedServices() { return cascadingAffectedServices; }
    public void setCascadingAffectedServices(String cascadingAffectedServices) { this.cascadingAffectedServices = cascadingAffectedServices; }
    public boolean isSuppressedAsCascade() { return suppressedAsCascade; }
    public void setSuppressedAsCascade(boolean suppressedAsCascade) { this.suppressedAsCascade = suppressedAsCascade; }
    public String getPendingAction() { return pendingAction; }
    public void setPendingAction(String pendingAction) { this.pendingAction = pendingAction; }
    public String getResolutionNote() { return resolutionNote; }
    public void setResolutionNote(String resolutionNote) { this.resolutionNote = resolutionNote; }
}