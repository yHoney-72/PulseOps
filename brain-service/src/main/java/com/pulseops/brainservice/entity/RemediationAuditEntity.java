package com.pulseops.brainservice.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "remediation_audits")
public class RemediationAuditEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne
    @JoinColumn(name = "incident_ref_id", nullable = false)
    @JsonIgnore
    private IncidentEntity incident;

    @Column(name = "action_type", nullable = false)
    private String actionType;

    @Column(name = "dry_run")
    private Boolean dryRun;

    @Column(name = "mcp_tool_output", columnDefinition = "TEXT")
    private String mcpToolOutput;

    @Column(name = "is_successful")
    private Boolean isSuccessful;

    @Column(name = "executed_at")
    private LocalDateTime executedAt;

    public RemediationAuditEntity() {}

    public RemediationAuditEntity(IncidentEntity incident, String actionType, Boolean dryRun, String mcpToolOutput, Boolean isSuccessful) {
        this.incident = incident;
        this.actionType = actionType;
        this.dryRun = dryRun;
        this.mcpToolOutput = mcpToolOutput;
        this.isSuccessful = isSuccessful;
        this.executedAt = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public IncidentEntity getIncident() { return incident; }
    public void setIncident(IncidentEntity incident) { this.incident = incident; }
    public String getActionType() { return actionType; }
    public void setActionType(String actionType) { this.actionType = actionType; }
    public Boolean getDryRun() { return dryRun; }
    public void setDryRun(Boolean dryRun) { this.dryRun = dryRun; }
    public String getMcpToolOutput() { return mcpToolOutput; }
    @JsonProperty("output")
    public String getOutput() { return mcpToolOutput; }
    public void setMcpToolOutput(String mcpToolOutput) { this.mcpToolOutput = mcpToolOutput; }
    public Boolean getIsSuccessful() { return isSuccessful; }
    public void setIsSuccessful(Boolean isSuccessful) { this.isSuccessful = isSuccessful; }
    public LocalDateTime getExecutedAt() { return executedAt; }
    public void setExecutedAt(LocalDateTime executedAt) { this.executedAt = executedAt; }
}