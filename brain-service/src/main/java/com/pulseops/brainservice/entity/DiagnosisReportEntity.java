package com.pulseops.brainservice.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "diagnosis_reports")
public class DiagnosisReportEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne
    @JoinColumn(name = "incident_ref_id", nullable = false)
    @JsonIgnore
    private IncidentEntity incident;

    @Column(name = "root_cause", columnDefinition = "TEXT")
    private String rootCause;

    private Double confidence;

    @Column(name = "evidence_summary", columnDefinition = "TEXT")
    private String evidenceSummary;

    @Column(columnDefinition = "TEXT")
    private String recommendations;

    @Column(name = "diagnosed_at")
    private Instant diagnosedAt;

    @Column(name = "source", length = 30)
    private String source = "AI_GENERATED";

    public DiagnosisReportEntity() {}

    public DiagnosisReportEntity(IncidentEntity incident, String rootCause, Double confidence, String evidenceSummary, String recommendations) {
        this.incident = incident;
        this.rootCause = rootCause;
        this.confidence = confidence;
        this.evidenceSummary = evidenceSummary;
        this.recommendations = recommendations;
        this.diagnosedAt = Instant.now();
    }

    public Long getId() { return id; }
    public IncidentEntity getIncident() { return incident; }
    public void setIncident(IncidentEntity incident) { this.incident = incident; }
    public String getRootCause() { return rootCause; }
    public void setRootCause(String rootCause) { this.rootCause = rootCause; }
    public Double getConfidence() { return confidence; }
    public void setConfidence(Double confidence) { this.confidence = confidence; }
    public String getEvidenceSummary() { return evidenceSummary; }
    public void setEvidenceSummary(String evidenceSummary) { this.evidenceSummary = evidenceSummary; }
    public String getRecommendations() { return recommendations; }
    public void setRecommendations(String recommendations) { this.recommendations = recommendations; }
    public Instant getDiagnosedAt() { return diagnosedAt; }
    public void setDiagnosedAt(Instant diagnosedAt) { this.diagnosedAt = diagnosedAt; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
}