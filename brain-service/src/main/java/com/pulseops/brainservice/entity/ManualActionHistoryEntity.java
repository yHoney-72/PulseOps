package com.pulseops.brainservice.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "manual_action_history")
public class ManualActionHistoryEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "target", nullable = false, length = 255)
    private String target;

    @Column(name = "actor", nullable = false, length = 255)
    private String actor;

    @Column(name = "action_type", nullable = false, length = 80)
    private String actionType;

    @Column(name = "successful", nullable = false)
    private boolean successful;

    @Column(name = "http_status", nullable = false)
    private int httpStatus;

    @Column(name = "outcome_json", nullable = false, columnDefinition = "TEXT")
    private String outcomeJson;

    @Column(name = "request_json", nullable = false, columnDefinition = "TEXT")
    private String requestJson;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    protected ManualActionHistoryEntity() {}

    public ManualActionHistoryEntity(
            String target,
            String actor,
            String actionType,
            boolean successful,
            int httpStatus,
            String requestJson,
            String outcomeJson,
            Instant occurredAt) {
        this.target = target;
        this.actor = actor;
        this.actionType = actionType;
        this.successful = successful;
        this.httpStatus = httpStatus;
        this.requestJson = requestJson;
        this.outcomeJson = outcomeJson;
        this.occurredAt = occurredAt;
    }

    public String getTarget() { return target; }
    public String getActor() { return actor; }
    public String getActionType() { return actionType; }
    public boolean isSuccessful() { return successful; }
    public int getHttpStatus() { return httpStatus; }
    public String getOutcomeJson() { return outcomeJson; }
    public String getRequestJson() { return requestJson; }
    public Instant getOccurredAt() { return occurredAt; }
}
