package com.pulseops.brainservice.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "incident_events")
public class IncidentEventEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "incident_ref_id", nullable = false)
    private IncidentEntity incident;

    @Column(name = "event_type", nullable = false, length = 40)
    private String eventType;

    @Column(name = "actor_type", nullable = false, length = 20)
    private String actorType;

    @Column(name = "description", nullable = false, length = 500)
    private String description;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    public IncidentEventEntity() {}

    public IncidentEventEntity(
            IncidentEntity incident, String eventType, String actorType,
            String description, Instant occurredAt) {
        this.incident = incident;
        this.eventType = eventType;
        this.actorType = actorType;
        this.description = description;
        this.occurredAt = occurredAt;
    }

    public Long getId() { return id; }
    public IncidentEntity getIncident() { return incident; }
    public String getEventType() { return eventType; }
    public String getActorType() { return actorType; }
    public String getDescription() { return description; }
    public Instant getOccurredAt() { return occurredAt; }
}
